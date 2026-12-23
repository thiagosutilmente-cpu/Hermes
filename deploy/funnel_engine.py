# ==============================================================================
# RADAR COORDINATOR - MEDIÇÃO PRÓPRIA DE FUNIL (SQLite, sem terceiros, sem PII)
# ==============================================================================
# Eventos: page_view, apk_download_click, checkout_open, pix_generated, whatsapp_help_click
# - Sem cookie de terceiros, sem IP, sem dados pessoais: só um id aleatório de sessão do navegador.
# - UNIQUE(event, session_id, day, plan): clique repetido no mesmo dia não infla o número.
# - Números do funil = SESSÕES ÚNICAS por evento (não cliques brutos).
# ==============================================================================

import re
import sqlite3
from typing import Any, Dict

EVENTS = ("page_view", "apk_download_click", "checkout_open", "pix_generated", "whatsapp_help_click")
_SID_RE = re.compile(r"^[A-Za-z0-9_-]{8,40}$")
_TAG_RE = re.compile(r"[^A-Za-z0-9_-]")
LABELS = {
    "page_view": "visitas", "apk_download_click": "cliques no APK", "checkout_open": "abriram checkout",
    "pix_generated": "PIX gerados", "whatsapp_help_click": "pediram ajuda no WhatsApp",
}


def init_tables(conn: sqlite3.Connection) -> None:
    conn.execute(
        """CREATE TABLE IF NOT EXISTS funnel_events (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            event TEXT NOT NULL,
            session_id TEXT NOT NULL,
            day TEXT NOT NULL,
            plan TEXT NOT NULL DEFAULT '',
            source TEXT NOT NULL DEFAULT '',
            created_at TEXT DEFAULT CURRENT_TIMESTAMP,
            UNIQUE(event, session_id, day, plan))"""
    )
    conn.execute("CREATE INDEX IF NOT EXISTS idx_funnel_created ON funnel_events (created_at, event)")
    conn.commit()


def record(conn: sqlite3.Connection, event: str, session_id: str, plan: str = "", source: str = "") -> bool:
    """True se gravou um evento novo. Valida tudo; nunca levanta por entrada ruim."""
    if event not in EVENTS or not _SID_RE.match(session_id or ""):
        return False
    plan = _TAG_RE.sub("", str(plan or ""))[:20].upper()
    source = _TAG_RE.sub("", str(source or ""))[:30].lower()
    cur = conn.execute(
        "INSERT OR IGNORE INTO funnel_events (event, session_id, day, plan, source) VALUES (?,?,date('now'),?,?)",
        (event, session_id, plan, source),
    )
    conn.commit()
    return cur.rowcount == 1


def summary(conn: sqlite3.Connection, hours: int = 24) -> Dict[str, Any]:
    rows = dict(conn.execute(
        "SELECT event, COUNT(DISTINCT session_id) FROM funnel_events "
        "WHERE datetime(created_at) > datetime('now', ?) GROUP BY event", (f"-{int(hours)} hours",)).fetchall())
    out: Dict[str, Any] = {e: int(rows.get(e, 0)) for e in EVENTS}
    pv = out["page_view"]
    pct = lambda a, b: round(100.0 * a / b, 1) if b else 0.0
    out["rate_apk_per_visit"] = pct(out["apk_download_click"], pv)
    out["rate_checkout_per_visit"] = pct(out["checkout_open"], pv)
    out["rate_pix_per_checkout"] = pct(out["pix_generated"], out["checkout_open"])
    return out


def format_lines(s: Dict[str, Any], hours: int = 24) -> str:
    return (
        f"Funil {hours}h (sessões únicas): {s['page_view']} visitas → {s['apk_download_click']} cliques no APK "
        f"({s['rate_apk_per_visit']}%) | {s['checkout_open']} abriram checkout → {s['pix_generated']} PIX gerados "
        f"({s['rate_pix_per_checkout']}%) | {s['whatsapp_help_click']} pediram ajuda no WhatsApp"
    )
