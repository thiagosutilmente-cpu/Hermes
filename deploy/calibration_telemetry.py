# -*- coding: utf-8 -*-
"""
RADAR COORDINATOR - TELEMETRIA DE CALIBRACAO DOS TESTES DE RUA (telemetria-calibracao-testes-v1)

Eventos operacionais anonimizados, SO de contas marcadas como testadoras E que aceitaram o aviso no app.
Identificacao: apenas o codigo da conta (customer_id) do testador. NUNCA dado pessoal de cliente final:
sem nome, sem endereco completo, sem telefone. Localizacao no maximo bairro + coordenadas arredondadas (2 casas ~1 km).
Esquema fechado (campos desconhecidos sao rejeitados) e texto livre limitado a letras/espacos + filtro de PII.
So registra: nao altera regra de mesclagem nem leitura.
"""
import re
import sqlite3
import time
from typing import Any, Dict, List, Optional

import app_telemetry

EVENTS = ("offer_detected", "card_shown", "decision", "merge_accepted", "screen_ignored")
DECISIONS = ("aceitou", "recusou", "ignorou", "leitura_errada")
VERDICTS = ("MESCLAR", "ACEITAR", "RECUSAR")
MAX_BATCH = 50
RETENTION_DAYS = 90
_ALLOWED = {"ev", "ts_ms", "source_app", "value_brl", "km", "minutes", "verdict", "is_merge",
            "decision", "marker", "bairro", "lat", "lng", "app_version"}
_SRC_RE = re.compile(r"^[a-z0-9][a-z0-9._\- ]{0,29}$")
_TEXT_RE = re.compile(r"^[A-Za-zÀ-ÿ][A-Za-zÀ-ÿ \-]{0,39}$")  # so letras: sem digitos => sem telefone/numero de casa
_VER_RE = re.compile(r"^[0-9A-Za-z][0-9A-Za-z.\-+_]{0,23}$")


class InvalidEvent(ValueError):
    pass


def _num(d: Dict[str, Any], k: str, lo: float, hi: float) -> Optional[float]:
    v = d.get(k)
    if v is None:
        return None
    if isinstance(v, bool) or not isinstance(v, (int, float)) or not (lo <= v <= hi):
        raise InvalidEvent(f"{k} fora da faixa")
    return float(v)


def _text(d: Dict[str, Any], k: str, rx) -> Optional[str]:
    v = d.get(k)
    if v is None or v == "":
        return None
    if not isinstance(v, str) or not rx.match(v.strip()) or app_telemetry.has_pii(v):
        raise InvalidEvent(f"{k} invalido")
    return v.strip()


def sanitize(d: Any) -> Dict[str, Any]:
    """Valida 1 evento e devolve a linha limpa. Qualquer campo extra/PII derruba o evento (ValueError)."""
    if not isinstance(d, dict):
        raise InvalidEvent("evento invalido")
    extra = set(d) - _ALLOWED
    if extra:
        raise InvalidEvent("campos nao permitidos: " + ",".join(sorted(extra)))
    if d.get("ev") not in EVENTS:
        raise InvalidEvent("ev invalido")
    ts = d.get("ts_ms")
    if isinstance(ts, bool) or not isinstance(ts, int) or ts < 1_700_000_000_000 or ts > 4_000_000_000_000:
        raise InvalidEvent("ts_ms invalido")
    src = _text(d, "source_app", _SRC_RE)
    if not src:
        raise InvalidEvent("source_app obrigatorio")
    verdict = d.get("verdict")
    if verdict is not None and verdict not in VERDICTS:
        raise InvalidEvent("verdict invalido")
    decision = d.get("decision")
    if decision is not None and decision not in DECISIONS:
        raise InvalidEvent("decision invalida")
    is_merge = d.get("is_merge")
    if is_merge is not None and not isinstance(is_merge, bool):
        raise InvalidEvent("is_merge invalido")
    lat, lng = _num(d, "lat", -34.0, 6.0), _num(d, "lng", -75.0, -28.0)  # so Brasil
    return {
        "ev": d["ev"], "ts_ms": ts, "source_app": src,
        "value_brl": _num(d, "value_brl", 0, 5000), "km": _num(d, "km", 0, 500),
        "minutes": _num(d, "minutes", 0, 1000), "verdict": verdict,
        "is_merge": None if is_merge is None else int(is_merge), "decision": decision,
        "marker": _text(d, "marker", _TEXT_RE), "bairro": _text(d, "bairro", _TEXT_RE),
        "lat": None if lat is None else round(lat, 2), "lng": None if lng is None else round(lng, 2),
        "app_version": _text(d, "app_version", _VER_RE),
    }


def init_tables(conn: sqlite3.Connection) -> None:
    conn.execute("""CREATE TABLE IF NOT EXISTS calibration_testers (
        customer_id TEXT PRIMARY KEY, marked_at INTEGER NOT NULL, consent_at INTEGER)""")
    conn.execute("""CREATE TABLE IF NOT EXISTS calibration_events (
        id INTEGER PRIMARY KEY AUTOINCREMENT, received_at INTEGER NOT NULL, account_code TEXT NOT NULL,
        ev TEXT NOT NULL, ts_ms INTEGER NOT NULL, source_app TEXT NOT NULL, value_brl REAL, km REAL, minutes REAL,
        verdict TEXT, is_merge INTEGER, decision TEXT, marker TEXT, bairro TEXT, lat REAL, lng REAL, app_version TEXT)""")
    conn.execute("CREATE INDEX IF NOT EXISTS idx_calib_ev_ts ON calibration_events (ts_ms)")
    conn.execute("CREATE INDEX IF NOT EXISTS idx_calib_ev_acc ON calibration_events (account_code)")


def set_tester(conn, customer_id: str, tester: bool) -> None:
    if tester:
        conn.execute("INSERT OR IGNORE INTO calibration_testers (customer_id, marked_at) VALUES (?,?)",
                     (customer_id, int(time.time())))
    else:  # desmarcar revoga tambem o consentimento
        conn.execute("DELETE FROM calibration_testers WHERE customer_id=?", (customer_id,))
    conn.commit()


def status(conn, customer_id: str) -> Dict[str, bool]:
    r = conn.execute("SELECT consent_at FROM calibration_testers WHERE customer_id=?", (customer_id,)).fetchone()
    return {"tester": r is not None, "consented": bool(r and r[0])}


def set_consent(conn, customer_id: str, accepted: bool) -> Optional[Dict[str, bool]]:
    if conn.execute("SELECT 1 FROM calibration_testers WHERE customer_id=?", (customer_id,)).fetchone() is None:
        return None
    conn.execute("UPDATE calibration_testers SET consent_at=? WHERE customer_id=?",
                 (int(time.time()) if accepted else None, customer_id))
    conn.commit()
    return status(conn, customer_id)


def ingest(conn, customer_id: str, events: Any) -> Dict[str, int]:
    """Exige tester + consentimento (checado por quem chama via status()). Lote atomico: 1 invalido rejeita tudo."""
    if not isinstance(events, list) or not events or len(events) > MAX_BATCH:
        raise InvalidEvent(f"lote deve ter 1..{MAX_BATCH} eventos")
    rows = [sanitize(e) for e in events]
    now = int(time.time())
    conn.executemany(
        """INSERT INTO calibration_events (received_at,account_code,ev,ts_ms,source_app,value_brl,km,minutes,verdict,
           is_merge,decision,marker,bairro,lat,lng,app_version) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
        [(now, customer_id, r["ev"], r["ts_ms"], r["source_app"], r["value_brl"], r["km"], r["minutes"], r["verdict"],
          r["is_merge"], r["decision"], r["marker"], r["bairro"], r["lat"], r["lng"], r["app_version"]) for r in rows])
    conn.execute("DELETE FROM calibration_events WHERE received_at < ?", (now - RETENTION_DAYS * 86400,))
    conn.commit()
    return {"accepted": len(rows)}


def query(conn, ev: str = "", account: str = "", since_ms: int = 0, limit: int = 200) -> Dict[str, Any]:
    limit = max(1, min(int(limit), 1000))
    where, args = ["ts_ms >= ?"], [int(since_ms)]
    if ev:
        where.append("ev=?"); args.append(ev)
    if account:
        where.append("account_code=?"); args.append(account)
    w = " AND ".join(where)
    cur = conn.execute(f"SELECT account_code,ev,ts_ms,source_app,value_brl,km,minutes,verdict,is_merge,decision,marker,"
                       f"bairro,lat,lng,app_version FROM calibration_events WHERE {w} ORDER BY ts_ms DESC LIMIT ?",
                       args + [limit])
    cols = [c[0] for c in cur.description]
    items = [dict(zip(cols, r)) for r in cur.fetchall()]
    summary = [{"ev": a, "decision": b, "verdict": c, "n": n} for a, b, c, n in conn.execute(
        f"SELECT ev, decision, verdict, COUNT(*) FROM calibration_events WHERE {w} GROUP BY 1,2,3 ORDER BY 4 DESC", args)]
    return {"items": items, "summary": summary}
