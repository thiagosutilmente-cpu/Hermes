#!/usr/bin/env python3
# ==============================================================================
# PREÇO DINÂMICO SEGURO - fonte única de preço (landing, /api/create-pix, WhatsApp, retenção)
# ==============================================================================
# Lê deploy/pricing_config.json (cache por mtime). QUALQUER valor fora do piso/teto rígido
# abaixo é ignorado e volta ao preço oficial. Oferta relâmpago: expira sozinha e dura no máximo 72h.
# Desconto de recuperação: só para quem recebeu a msg de 2h do PIX abandonado, <= 15%, e nunca
# abaixo do piso do plano. O Asaas é quem cobra o valor gerado; o webhook não depende deste módulo.
# ==============================================================================
import json
import logging
import os
import sqlite3
import threading
from datetime import datetime, timedelta, timezone
from typing import Any, Dict, Optional

logger = logging.getLogger("pricing")

# PISO/TETO RÍGIDOS (nunca abaixo/acima disso, mesmo que o arquivo diga o contrário)
BOUNDS: Dict[str, tuple] = {
    "PRO_WEEKLY": (14.90, 35.00),
    "PRO_MONTHLY": (49.90, 129.90),
    "PRO_ANNUAL": (349.00, 790.00),
}
DEFAULTS: Dict[str, float] = {"PRO_WEEKLY": 25.00, "PRO_MONTHLY": 99.90, "PRO_ANNUAL": 497.00}
DAYS: Dict[str, int] = {"PRO_WEEKLY": 7, "PRO_MONTHLY": 30, "PRO_ANNUAL": 365}
LABELS: Dict[str, str] = {"PRO_WEEKLY": "Semanal", "PRO_MONTHLY": "Mensal PRO", "PRO_ANNUAL": "Anual VIP"}
MAX_PROMO_HOURS = 72
MAX_RECOVERY_PCT = 15
CONFIG_PATH = os.getenv("PRICING_CONFIG", os.path.join(os.path.dirname(os.path.abspath(__file__)), "pricing_config.json"))

_lock = threading.Lock()
_cache: Dict[str, Any] = {"mtime": None, "cfg": None}


def brl(v: float) -> str:
    return "R$ " + f"{float(v):,.2f}".replace(",", "X").replace(".", ",").replace("X", ".")


def _in_bounds(plan: str, v: Any) -> Optional[float]:
    try:
        f = round(float(v), 2)
    except (TypeError, ValueError):
        return None
    lo, hi = BOUNDS[plan]
    return f if lo <= f <= hi else None


def _parse_dt(raw: Any) -> Optional[datetime]:
    try:
        s = str(raw).replace("Z", "+00:00")
        d = datetime.fromisoformat(s)
        return d if d.tzinfo else d.replace(tzinfo=timezone.utc)
    except Exception:
        return None


def sanitize(raw: Dict[str, Any], now: Optional[datetime] = None) -> Dict[str, Any]:
    """Aplica piso/teto e regras de promo/recuperação. Nunca levanta exceção."""
    now = now or datetime.now(timezone.utc)
    plans: Dict[str, float] = {}
    rp = (raw or {}).get("plans") or {}
    for k in BOUNDS:
        v = _in_bounds(k, (rp.get(k) or {}).get("price") if isinstance(rp.get(k), dict) else None)
        plans[k] = v if v is not None else DEFAULTS[k]
    promo: Dict[str, Any] = {"active": False}
    p = (raw or {}).get("promo") or {}
    try:
        if p.get("active") and p.get("plan") in BOUNDS:
            exp = _parse_dt(p.get("expires_at"))
            price = _in_bounds(p["plan"], p.get("price"))
            if exp and price is not None and now < exp <= now + timedelta(hours=MAX_PROMO_HOURS) and price < plans[p["plan"]]:
                promo = {"active": True, "plan": p["plan"], "price": price, "label": str(p.get("label") or "Oferta relâmpago")[:40],
                         "expires_at": exp.strftime("%Y-%m-%dT%H:%M:%SZ")}
    except Exception:
        promo = {"active": False}
    r = (raw or {}).get("recovery") or {}
    try:
        pct = max(0, min(MAX_RECOVERY_PCT, int(r.get("discount_pct", 0))))
        hrs = max(1, min(24, int(r.get("valid_hours", 12))))
    except (TypeError, ValueError):
        pct, hrs = 0, 12
    recovery = {"enabled": bool(r.get("enabled")) and pct > 0, "discount_pct": pct, "valid_hours": hrs}
    return {"plans": plans, "promo": promo, "recovery": recovery}


def load(now: Optional[datetime] = None) -> Dict[str, Any]:
    """Config saneada. Promo é reavaliada a cada chamada (expira sozinha); o JSON só é relido se mudou."""
    raw: Dict[str, Any] = {}
    try:
        m = os.path.getmtime(CONFIG_PATH)
        with _lock:
            if _cache["mtime"] != m:
                with open(CONFIG_PATH, encoding="utf-8") as f:
                    _cache.update(mtime=m, cfg=json.load(f))
            raw = _cache["cfg"] or {}
    except Exception as exc:
        logger.warning(f"pricing_config ilegível ({type(exc).__name__}); usando preços oficiais")
    return sanitize(raw, now)


def current_price(plan_key: str, now: Optional[datetime] = None) -> float:
    """Preço público vigente (base ou oferta relâmpago ativa)."""
    cfg = load(now)
    base = cfg["plans"].get(plan_key, DEFAULTS.get(plan_key, 0.0))
    pr = cfg["promo"]
    if pr.get("active") and pr["plan"] == plan_key:
        return pr["price"]
    return base


def _tail10(raw: str) -> str:
    return "".join(c for c in str(raw or "") if c.isdigit())[-10:]


def recovery_eligible(conn: sqlite3.Connection, phone: str, now: Optional[datetime] = None, valid_hours: int = 12) -> bool:
    """True se o telefone recebeu a msg de 2h (passo 2, SENT) do PIX abandonado dentro da janela da oferta."""
    t = _tail10(phone)
    if len(t) < 10:
        return False
    now = now or datetime.now(timezone.utc)
    try:
        rows = conn.execute("SELECT phone, updated_at FROM retention_events WHERE kind='PIX_RECOVERY' AND step=2 AND status='SENT' "
                            "AND datetime(updated_at) > datetime(?)", ((now - timedelta(hours=valid_hours)).strftime("%Y-%m-%d %H:%M:%S"),)).fetchall()
    except sqlite3.Error:
        return False
    return any(_tail10(r[0]) == t for r in rows)


def effective_price(plan_key: str, phone: str = "", conn: Optional[sqlite3.Connection] = None,
                    now: Optional[datetime] = None) -> float:
    """Valor a cobrar no Asaas. Nunca fora de [piso, teto] do plano."""
    price = current_price(plan_key, now)
    cfg = load(now)
    rec = cfg["recovery"]
    if rec["enabled"] and conn is not None and phone and recovery_eligible(conn, phone, now, rec["valid_hours"]):
        price = min(price, round(price * (1 - rec["discount_pct"] / 100.0), 2))
    lo, hi = BOUNDS.get(plan_key, (0.0, 1e9))
    return round(max(lo, min(hi, price)), 2)


def recovery_offer(plan_key: str, now: Optional[datetime] = None) -> Optional[Dict[str, Any]]:
    cfg = load(now)
    rec = cfg["recovery"]
    if not rec["enabled"] or plan_key not in BOUNDS:
        return None
    price = current_price(plan_key, now)
    lo, _ = BOUNDS[plan_key]
    final = round(max(lo, price * (1 - rec["discount_pct"] / 100.0)), 2)
    if final >= price:
        return None
    return {"price": final, "from": price, "pct": rec["discount_pct"], "hours": rec["valid_hours"]}


def daily(plan_key: str, now: Optional[datetime] = None) -> float:
    return round(current_price(plan_key, now) / DAYS[plan_key], 2)


def public(now: Optional[datetime] = None) -> Dict[str, Any]:
    """Payload da landing (/api/pricing): preço vigente, preço-base riscado se houver promo."""
    cfg = load(now)
    out: Dict[str, Any] = {"plans": {}, "promo": cfg["promo"]}
    for k in BOUNDS:
        cur = current_price(k, now)
        out["plans"][k] = {"price": cur, "base": cfg["plans"][k], "label": brl(cur), "daily": daily(k, now),
                           "daily_label": brl(daily(k, now)), "monthly_equiv": int(cur / 12 * 100) / 100 if k == "PRO_ANNUAL" else None,
                           "on_promo": cur < cfg["plans"][k]}
    return out
