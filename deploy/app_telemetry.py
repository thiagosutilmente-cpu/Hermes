#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
RADAR COORDINATOR - TELEMETRIA DE BUGS DO APP ANDROID (LGPD-safe)

POST /api/app/telemetry: o app reporta só falhas técnicas (crash, ocr_miss, overlay_error, accessibility_drop).
Sem identificador de pessoa/aparelho: nada de IP, telefone, e-mail, CPF, device id, token. Só versão, SDK, modelo
(texto curto), tipo do evento, app de origem (ifood/uber/99/app), assinatura (<=120) e trecho técnico (<=300).
Campos desconhecidos são rejeitados e qualquer PII detectada na assinatura/trecho derruba o envio (nada é gravado).
Rate-limit leve em memória por IP (o IP NUNCA é gravado) + teto global por hora.

Montagem no backend (1 linha):  app.include_router(app_telemetry.router)
Resumo para o data_pack das 08h30: summary_block(db_path).
"""
import os
import re
import sqlite3
import threading
import time
from collections import defaultdict
from typing import Dict, List, Optional

from fastapi import APIRouter, HTTPException, Request
from pydantic import BaseModel, ConfigDict, Field, field_validator

DB_PATH = os.environ.get("APP_TELEMETRY_DB", "jarvis_core.db")
EVENT_TYPES = ("crash", "ocr_miss", "overlay_error", "accessibility_drop")
SOURCE_APPS = ("ifood", "uber", "99", "app")
PER_IP_MAX, PER_IP_WINDOW_S = 20, 60          # 20 envios/min por IP
GLOBAL_MAX_PER_HOUR = 3000                    # teto global: protege o disco contra inundação
RETENTION_DAYS = 30

_VERSION_RE = re.compile(r"^[0-9A-Za-z][0-9A-Za-z.\-+_]{0,23}$")
_MODEL_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9 ._\-+]{0,39}$")
# PII/segredos: e-mail, telefone/CPF/CNPJ (>=9 dígitos corridos ou formatados), URL, JWT/token longo, chave de API, caminho de usuário
_PII_RES = [
    re.compile(r"[\w.+-]+@[\w-]+\.[\w.-]+"),
    re.compile(r"(?:\d[\s().\-]*){9,}"),
    re.compile(r"https?://|www\.", re.I),
    re.compile(r"eyJ[A-Za-z0-9_\-]{10,}"),
    re.compile(r"\b[A-Za-z0-9_\-]{32,}\b"),
    re.compile(r"(?i)\b(?:bearer|token|apikey|api_key|senha|password|passwd|secret|cpf|cnpj)\b\s*[:=]"),
    re.compile(r"(?i)\bbearer\s+\S"),
    re.compile(r"(?i)/(?:home|users|storage/emulated|sdcard)/[^\s]+"),
]


def has_pii(text: str) -> bool:
    return any(p.search(text) for p in _PII_RES)


class TelemetryEvent(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)
    app_version: str = Field(min_length=1, max_length=24)
    android_sdk: int = Field(ge=21, le=40)
    device_model: str = Field(min_length=1, max_length=40)
    event_type: str
    source_app: str
    signature: str = Field(min_length=1, max_length=120)
    snippet: str = Field(default="", max_length=300)

    @field_validator("app_version")
    @classmethod
    def _v(cls, v: str) -> str:
        if not _VERSION_RE.match(v):
            raise ValueError("app_version inválida")
        return v

    @field_validator("device_model")
    @classmethod
    def _m(cls, v: str) -> str:
        if not _MODEL_RE.match(v) or has_pii(v):
            raise ValueError("device_model inválido")
        return v

    @field_validator("event_type")
    @classmethod
    def _e(cls, v: str) -> str:
        if v not in EVENT_TYPES:
            raise ValueError("event_type inválido")
        return v

    @field_validator("source_app")
    @classmethod
    def _s(cls, v: str) -> str:
        if v not in SOURCE_APPS:
            raise ValueError("source_app inválido")
        return v

    @field_validator("signature", "snippet")
    @classmethod
    def _t(cls, v: str) -> str:
        if has_pii(v):
            raise ValueError("conteúdo com possível dado pessoal/segredo: rejeitado")
        return v


# ------------------------------------------------------------------ storage
def _conn(db_path: Optional[str] = None) -> sqlite3.Connection:
    c = sqlite3.connect(db_path or DB_PATH, timeout=30.0, isolation_level=None)
    c.execute("PRAGMA journal_mode = WAL;")
    c.execute("PRAGMA busy_timeout = 30000;")
    c.execute("""CREATE TABLE IF NOT EXISTS app_telemetry (
        id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, app_version TEXT NOT NULL, android_sdk INTEGER NOT NULL,
        device_model TEXT NOT NULL, event_type TEXT NOT NULL, source_app TEXT NOT NULL, signature TEXT NOT NULL, snippet TEXT DEFAULT '')""")
    c.execute("CREATE INDEX IF NOT EXISTS idx_app_telemetry_ts ON app_telemetry(ts)")
    return c


def store(ev: TelemetryEvent, db_path: Optional[str] = None, now: Optional[int] = None) -> None:
    now = int(now or time.time())
    c = _conn(db_path)
    try:
        c.execute("BEGIN IMMEDIATE")
        c.execute("INSERT INTO app_telemetry(ts,app_version,android_sdk,device_model,event_type,source_app,signature,snippet) VALUES(?,?,?,?,?,?,?,?)",
                  (now, ev.app_version, ev.android_sdk, ev.device_model, ev.event_type, ev.source_app, ev.signature, ev.snippet))
        c.execute("DELETE FROM app_telemetry WHERE ts < ?", (now - RETENTION_DAYS * 86400,))
        c.execute("COMMIT")
    except Exception:
        c.execute("ROLLBACK")
        raise
    finally:
        c.close()


# ------------------------------------------------------------------ rate limit (em memória; IP nunca é gravado)
_LOCK = threading.Lock()
_HITS: Dict[str, List[float]] = defaultdict(list)
_GLOBAL: List[float] = []


def rate_ok(key: str, now: Optional[float] = None) -> bool:
    now = now if now is not None else time.time()
    with _LOCK:
        g = [t for t in _GLOBAL if t > now - 3600]
        h = [t for t in _HITS.get(key, []) if t > now - PER_IP_WINDOW_S]
        if len(g) >= GLOBAL_MAX_PER_HOUR or len(h) >= PER_IP_MAX:
            _GLOBAL[:] = g
            _HITS[key] = h
            return False
        g.append(now)
        h.append(now)
        _GLOBAL[:] = g
        _HITS[key] = h
        if len(_HITS) > 5000:  # evita crescimento ilimitado do dicionário
            for k in [k for k, v in _HITS.items() if not v or v[-1] < now - PER_IP_WINDOW_S]:
                _HITS.pop(k, None)
        return True


def _client_key(request: Request) -> str:
    peer = request.client.host if request.client else "unknown"
    if peer in ("127.0.0.1", "::1", "localhost"):  # atrás do nginx
        fwd = (request.headers.get("X-Real-IP") or "").strip()
        if fwd:
            return fwd[:64]
    return peer


router = APIRouter()


@router.post("/api/app/telemetry")
def post_telemetry(ev: TelemetryEvent, request: Request):
    if not rate_ok(_client_key(request)):
        raise HTTPException(status_code=429, detail="Muitas requisições.")
    store(ev)
    return {"ok": True}


# ------------------------------------------------------------------ resumo para o CTO (data_pack)
def summary_block(db_path: Optional[str] = None, now: Optional[int] = None) -> str:
    now = int(now or time.time())
    head = "## Telemetria do app Android (falhas técnicas anônimas, 24h / 7d)"
    path = db_path or DB_PATH
    if not os.path.exists(path):
        return f"{head}\n- Sem banco de telemetria ainda."
    try:
        c = sqlite3.connect(f"file:{path}?mode=ro", uri=True, timeout=10.0)
    except sqlite3.Error:
        return f"{head}\n- Indisponível."
    try:
        try:
            tot = {}
            for label, secs in (("24h", 86400), ("7d", 7 * 86400)):
                tot[label] = c.execute("SELECT COUNT(*) FROM app_telemetry WHERE ts >= ?", (now - secs,)).fetchone()[0]
        except sqlite3.OperationalError:
            return f"{head}\n- Nenhum evento recebido ainda (tabela vazia)."
        if not tot["7d"]:
            return f"{head}\n- Nenhum evento nos últimos 7 dias (app sem reportar ou sem falhas)."
        L = [head, f"- Eventos: {tot['24h']} nas últimas 24h | {tot['7d']} em 7 dias"]
        for label, secs in (("24h", 86400), ("7d", 7 * 86400)):
            rows = c.execute("SELECT source_app, event_type, COUNT(*) FROM app_telemetry WHERE ts >= ? GROUP BY 1,2 ORDER BY 3 DESC LIMIT 8", (now - secs,)).fetchall()
            if rows:
                L.append(f"- Por app/tipo ({label}): " + "; ".join(f"{s}/{e}={n}" for s, e, n in rows))
        sig = c.execute("""SELECT source_app, event_type, signature, COUNT(*) n, GROUP_CONCAT(DISTINCT app_version), MAX(snippet)
                           FROM app_telemetry WHERE ts >= ? GROUP BY 1,2,3 ORDER BY n DESC LIMIT 6""", (now - 7 * 86400,)).fetchall()
        L.append("- Top assinaturas (7d): " + " | ".join(f"[{s}/{e}] “{g[:80]}” x{n} (v{v})" for s, e, g, n, v, _ in sig))
        sn = [(s, e, sp) for s, e, _, _, _, sp in sig if sp][:3]
        for s, e, sp in sn:
            L.append(f"  - trecho [{s}/{e}]: {sp[:160]}")
        ver = c.execute("SELECT app_version, COUNT(*) FROM app_telemetry WHERE ts >= ? GROUP BY 1 ORDER BY 2 DESC LIMIT 4", (now - 7 * 86400,)).fetchall()
        mod = c.execute("SELECT device_model, COUNT(*) FROM app_telemetry WHERE ts >= ? GROUP BY 1 ORDER BY 2 DESC LIMIT 4", (now - 7 * 86400,)).fetchall()
        L.append("- Versões (7d): " + ", ".join(f"{v}={n}" for v, n in ver) + " | Aparelhos: " + ", ".join(f"{m}={n}" for m, n in mod))
        ocr = [r for r in c.execute("SELECT source_app, COUNT(*) FROM app_telemetry WHERE ts >= ? AND event_type='ocr_miss' GROUP BY 1", (now - 86400,))]
        spikes = [f"{s} ({n} falhas de OCR/24h)" for s, n in ocr if n >= 10]
        if spikes:
            L.append("- ALERTA: pico de falhas de OCR em " + ", ".join(spikes) + ": provável mudança de layout do app de origem. "
                     "Diagnostique, e avise o dono no WhatsApp com a solução sugerida (proposta pesquisa_ferramenta ou ajuste de regex no que for permitido).")
        return "\n".join(L)
    finally:
        c.close()


if __name__ == "__main__":
    print(summary_block())
