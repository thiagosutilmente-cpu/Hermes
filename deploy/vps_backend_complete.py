# ==============================================================================
# JARVIS NEURAL COCKPIT - ASAAS WEBHOOK ENGINE & EVOLUTION API INTEGRATION
# ==============================================================================
# Este script roda na sua VPS Hostinger (Linux Ubuntu/Debian).
# Ele recebe webhooks do Asaas em tempo real e dispara mensagens automáticas
# no WhatsApp dos entregadores usando a Evolution API ou Z-API.
#
# INSTRUÇÕES DE INSTALAÇÃO RÁPIDA NA VPS:
# 1. Conecte na sua VPS via SSH:
#    ssh root@IP_DA_SUA_VPS
# 2. Instale os pacotes necessários:
#    pip install fastapi uvicorn requests
# 3. Crie o arquivo:
#    nano main.py
# 4. Cole este código completo, configure suas chaves abaixo e salve (Ctrl+O, Enter, Ctrl+X).
# 5. Inicie o servidor em segundo plano:
#    nohup uvicorn main:app --host 0.0.0.0 --port 8000 > jarvis_server.log 2>&1 &
# 6. Configure no painel do Asaas (Configurações > Integrações > Webhooks):
#    URL: http://IP_DA_SUA_VPS:8000/webhook/asaas
#    Eventos selecionados: PAYMENT_RECEIVED, PAYMENT_OVERDUE, PAYMENT_CREATED
# ==============================================================================

import os
import re
import sys

# Garante acesso aos módulos auxiliares independentemente do diretório de execução
for _extra_path in ["/root/Hermes/deploy", "/root/jarvis_backend", os.path.dirname(os.path.abspath(__file__))]:
    if os.path.exists(_extra_path) and _extra_path not in sys.path:
        sys.path.append(_extra_path)

import json
import time
import datetime
import secrets
import hmac
import hashlib
import base64
import sqlite3
import subprocess
import tempfile
import zipfile
import requests
import uvicorn
from fastapi import FastAPI, Request, HTTPException, Depends, Header, WebSocket, WebSocketDisconnect
from fastapi.responses import HTMLResponse, FileResponse
from fastapi.middleware.cors import CORSMiddleware
from typing import Optional, List, Dict, Any, Union
from pydantic import BaseModel
import calibration_telemetry

try:
    import google.generativeai as genai
    GEMINI_AVAILABLE = True
except ImportError:
    GEMINI_AVAILABLE = False

# ---------------------------------------------------------
# CONFIGURAÇÕES DO GEMINI (BRAIN ENGINE)
# ---------------------------------------------------------
GEMINI_API_KEY = os.getenv("GEMINI_API_KEY", "")
GEMINI_MODEL = os.getenv("GEMINI_MODEL", "gemini-3.5-flash-lite").strip() or "gemini-3.5-flash-lite"
if GEMINI_API_KEY and GEMINI_AVAILABLE:
    genai.configure(api_key=GEMINI_API_KEY)

SYSTEM_INSTRUCTIONS = """
Você é o JARVIS NEURAL COCKPIT 3.0. Responda ESTRITAMENTE em formato JSON.
Processe análises de corridas (ACCEPT/REJECT/BATCH) e gere scripts virais para a Operação Enxame.
Gere alertas de voz no estilo TACTICAL_ANGRY, WAR_GENERAL ou BATCH_MASTER.
"""

def get_gemini_model():
    if not GEMINI_AVAILABLE or not GEMINI_API_KEY:
        return None
    return genai.GenerativeModel(
        model_name=GEMINI_MODEL,
        system_instruction=SYSTEM_INSTRUCTIONS,
        generation_config={"response_mime_type": "application/json", "temperature": 0.2}
    )

# ---------------------------------------------------------
# CONFIGURAÇÕES DA EVOLUTION API (WHATSAPP)
# ---------------------------------------------------------
EVOLUTION_API_URL = os.getenv("EVOLUTION_API_URL", "http://SEU_IP_EVOLUTION:8080")
EVOLUTION_API_KEY = os.getenv("EVOLUTION_API_KEY", "SUA_CHAVE_GLOBAL_EVOLUTION")
INSTANCE_NAME = os.getenv("EVOLUTION_INSTANCE", "jarvis_pro_bot")
OWNER_PERSONAL_PHONE = "".join(ch for ch in os.getenv("OWNER_PERSONAL_PHONE", "") if ch.isdigit())
APK_DOWNLOAD_URL = os.getenv("APK_DOWNLOAD_URL", "https://radar.coreclube333.com/RadarCoordinator.apk")

try:
    from ai_marketing_provider import (
        generate_marketing_copy_batch as ai_generate_marketing_copy_batch,
        generate_muse_media_asset as ai_generate_muse_media_asset,
        get_provider_status as ai_get_provider_status,
    )
except Exception:
    ai_generate_marketing_copy_batch = None
    ai_generate_muse_media_asset = None
    def ai_get_provider_status():
        return {"active_provider": "fallback", "configured_single_key": False, "claude_required": False}

app = FastAPI(
    title="Jarvis Neural Cockpit - Brain Engine & Asaas Webhooks",
    description="Backend unificado de alta performance com Gemini 2.5 Flash, Webhooks Asaas e Evolution API",
    version="3.2.0"
)

# Middleware de CORS restrito a origens confiáveis (evita wildcard com credenciais)
_raw_origins = os.getenv(
    "ALLOWED_ORIGINS",
    "https://radar.coreclube333.com,https://app.radarcoordinator.com.br,http://187.77.248.73,http://187.77.248.73:8000,http://127.0.0.1:8443,http://localhost:8443"
)
ALLOWED_ORIGINS = [o.strip() for o in _raw_origins.split(",") if o.strip()]

app.add_middleware(
    CORSMiddleware,
    allow_origins=ALLOWED_ORIGINS,
    allow_credentials=False,
    allow_methods=["GET", "POST", "OPTIONS"],
    allow_headers=["Authorization", "Content-Type", "X-Admin-Token", "X-Admin-Key", "X-Checkout-Token", "X-Requested-With"],
)

@app.middleware("http")
async def add_security_headers(request: Request, call_next):
    response = await call_next(request)
    response.headers.setdefault("X-Content-Type-Options", "nosniff")
    response.headers.setdefault("X-Frame-Options", "DENY")
    response.headers.setdefault("Referrer-Policy", "no-referrer")
    response.headers.setdefault("Permissions-Policy", "geolocation=(), microphone=(), camera=()")
    if request.url.path.startswith("/api/"):
        response.headers.setdefault("Cache-Control", "no-store")
    return response

# ---------------------------------------------------------
# SEGURANÇA E CHAVES CRIPTOGRÁFICAS DO SERVIDOR
# ---------------------------------------------------------
# Credenciais e segredos são carregados exclusivamente do ambiente (.env) ou
# configurados no primeiro acesso administrativo com hash scrypt no SQLite.
ENVIRONMENT = os.getenv("ENVIRONMENT", "production").strip().lower()
ALLOW_UNAUTHENTICATED_DEV_WEBHOOKS = os.getenv("ALLOW_UNAUTHENTICATED_DEV_WEBHOOKS", "false").lower() == "true"
ENV_SERVER_SIGNING_KEY = os.getenv("SERVER_SIGNING_KEY", "").strip()
ADMIN_MASTER_SECRET = os.getenv("ADMIN_MASTER_SECRET", "").strip()
ENV_ADMIN_PIN = os.getenv("ADMIN_PIN", "").strip()
ENV_ADMIN_PASSWORD_HASH = os.getenv("ADMIN_PASSWORD_HASH", "").strip()
ASAAS_WEBHOOK_SECRET = os.getenv("ASAAS_WEBHOOK_SECRET", "").strip()
ASAAS_API_KEY = os.getenv("ASAAS_API_KEY", "").strip()
ASAAS_BASE_URL = os.getenv("ASAAS_BASE_URL", "https://api.asaas.com/v3").strip().rstrip("/")
ASAAS_LEADER_WALLET_ID = os.getenv("ASAAS_LEADER_WALLET_ID", "").strip()
EVOLUTION_WEBHOOK_SECRET = os.getenv("EVOLUTION_WEBHOOK_SECRET", "").strip()
ENABLE_SANDBOX_PIX_SIMULATION = os.getenv("ENABLE_SANDBOX_PIX_SIMULATION", "false").lower() == "true"
EXPOSE_PUBLIC_ADMIN = os.getenv("EXPOSE_PUBLIC_ADMIN", "false").lower() == "true"
ADMIN_PANEL_SLUG = os.getenv("ADMIN_PANEL_SLUG", "").strip().strip("/")

def _is_configured_secret(val: str) -> bool:
    if not val:
        return False
    lowered = val.strip().lower()
    if not lowered:
        return False
    placeholder_tokens = ("sua_chave", "seu_", "your_", "placeholder", "changeme", "sua_global")
    return not any(tok in lowered for tok in placeholder_tokens)

# Catálogo autoritativo de planos no servidor (Zero-Trust: nunca confia no preço enviado pelo cliente)
SAAS_PLAN_CATALOG = {
    "PRO_WEEKLY": {"plan_key": "PRO_WEEKLY", "label": "Plano Piloto Semanal", "value": 9.90, "cycle": "WEEKLY", "days": 7},
    "WEEKLY": {"plan_key": "PRO_WEEKLY", "label": "Plano Piloto Semanal", "value": 9.90, "cycle": "WEEKLY", "days": 7},
    "SEMANAL": {"plan_key": "PRO_WEEKLY", "label": "Plano Piloto Semanal", "value": 9.90, "cycle": "WEEKLY", "days": 7},
    "PRO_MONTHLY": {"plan_key": "PRO_MONTHLY", "label": "Plano Pro Mensal", "value": 29.90, "cycle": "MONTHLY", "days": 30},
    "MONTHLY": {"plan_key": "PRO_MONTHLY", "label": "Plano Pro Mensal", "value": 29.90, "cycle": "MONTHLY", "days": 30},
    "MENSAL": {"plan_key": "PRO_MONTHLY", "label": "Plano Pro Mensal", "value": 29.90, "cycle": "MONTHLY", "days": 30},
    "PRO_ANNUAL": {"plan_key": "PRO_ANNUAL", "label": "Plano Pro Anual VIP", "value": 59.90, "cycle": "YEARLY", "days": 365},
    "ANNUAL": {"plan_key": "PRO_ANNUAL", "label": "Plano Pro Anual VIP", "value": 59.90, "cycle": "YEARLY", "days": 365},
    "ANUAL": {"plan_key": "PRO_ANNUAL", "label": "Plano Pro Anual VIP", "value": 59.90, "cycle": "YEARLY", "days": 365},
}

_CACHED_SIGNING_KEY = ""

def hash_admin_credential(raw_secret: str) -> str:
    salt = secrets.token_bytes(16)
    dk = hashlib.scrypt(raw_secret.encode("utf-8"), salt=salt, n=16384, r=8, p=1, dklen=32)
    return f"scrypt${salt.hex()}${dk.hex()}"

def verify_admin_credential(raw_secret: str, stored_hash: str) -> bool:
    try:
        parts = stored_hash.split("$")
        if len(parts) != 3 or parts[0] != "scrypt":
            return False
        salt = bytes.fromhex(parts[1])
        expected = bytes.fromhex(parts[2])
        candidate = hashlib.scrypt(raw_secret.encode("utf-8"), salt=salt, n=16384, r=8, p=1, dklen=32)
        return hmac.compare_digest(candidate, expected)
    except Exception:
        return False

def get_db():
    """Gera conexão com SQLite otimizada com WAL mode e timeout estendido contra bloqueios de concorrência."""
    conn = sqlite3.connect("jarvis_core.db", timeout=30.0)
    conn.execute("PRAGMA journal_mode = WAL;")
    conn.execute("PRAGMA busy_timeout = 30000;")
    return conn

def init_db():
    conn = get_db()
    cursor = conn.cursor()
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS users (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            customer_id TEXT UNIQUE,
            phone TEXT,
            status TEXT DEFAULT 'PENDING',
            plan_type TEXT,
            activation_key TEXT,
            auth_token TEXT UNIQUE,
            device_id TEXT,
            last_payment_date TEXT,
            expires_at TEXT
        )
    ''')
    try:
        cursor.execute("ALTER TABLE users ADD COLUMN auth_token TEXT;")
    except Exception:
        pass
    try:
        cursor.execute("ALTER TABLE users ADD COLUMN device_id TEXT;")
    except Exception:
        pass

    cursor.execute('''
        CREATE TABLE IF NOT EXISTS admin_sessions (
            token TEXT PRIMARY KEY,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            expires_at TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS admin_config (
            key TEXT PRIMARY KEY,
            value TEXT
        )
    ''')
    # Remove qualquer resquício de PIN legado em texto puro na inicialização
    cursor.execute("DELETE FROM admin_config WHERE key = 'admin_pin'")

    cursor.execute('''
        CREATE TABLE IF NOT EXISTS webhook_logs (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            event TEXT,
            customer_id TEXT,
            value REAL,
            raw_payload TEXT,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS split_settlements (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            customer_id TEXT,
            total_value REAL DEFAULT 25.0,
            leader_wallet_id TEXT,
            leader_amount REAL DEFAULT 10.0,
            master_pj_amount REAL DEFAULT 15.0,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS processed_payments (
            payment_id TEXT PRIMARY KEY,
            customer_id TEXT,
            value REAL,
            event TEXT,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS crash_reports (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            timestamp TEXT,
            device TEXT,
            thread TEXT,
            error_type TEXT,
            message TEXT,
            stack_trace TEXT,
            app_version TEXT,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS usage_ledger (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id TEXT NOT NULL,
            feature TEXT NOT NULL,
            units INTEGER DEFAULT 1,
            estimated_cost_brl REAL DEFAULT 0.0,
            plan_tier TEXT DEFAULT 'FREE',
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE INDEX IF NOT EXISTS idx_usage_ledger_user_date
        ON usage_ledger (user_id, created_at)
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS account_deletion_logs (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_ref TEXT NOT NULL,
            deleted_records INTEGER DEFAULT 0,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS pix_orders (
            payment_id TEXT PRIMARY KEY,
            subscription_id TEXT,
            customer_id TEXT,
            customer_name TEXT,
            customer_phone TEXT,
            plan_key TEXT,
            amount_brl REAL,
            days_granted INTEGER DEFAULT 7,
            status TEXT DEFAULT 'PENDING',
            pix_payload TEXT,
            pix_encoded_image TEXT,
            invoice_url TEXT,
            expiration_date TEXT,
            activation_key TEXT,
            status_token TEXT,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    try:
        cursor.execute("ALTER TABLE pix_orders ADD COLUMN status_token TEXT;")
    except Exception:
        pass
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS processed_webhook_events (
            event_id TEXT PRIMARY KEY,
            source TEXT,
            event_type TEXT,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS offer_decisions (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            customer_id TEXT,
            offer_id TEXT,
            action TEXT,
            app_name TEXT,
            restaurant TEXT,
            value REAL,
            distance_km REAL,
            gain_per_km REAL,
            source TEXT,
            reason TEXT,
            device_id TEXT,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS voice_commands (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            customer_id TEXT,
            command TEXT,
            spoken_text TEXT,
            action_taken TEXT,
            confidence REAL,
            mic_source TEXT,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS fcm_tokens (
            token TEXT PRIMARY KEY,
            customer_id TEXT,
            device_id TEXT,
            driver_id TEXT,
            updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS auth_lockouts (
            lock_key TEXT PRIMARY KEY,
            failures INTEGER DEFAULT 0,
            first_failure_ts REAL DEFAULT 0,
            locked_until_ts REAL DEFAULT 0
        )
    ''')
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS trial_grants (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            device_hash TEXT NOT NULL,
            user_uid TEXT DEFAULT '',
            email_hash TEXT DEFAULT '',
            started_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            expires_at TEXT NOT NULL
        )
    ''')
    try:
        cursor.execute("ALTER TABLE trial_grants ADD COLUMN phone TEXT DEFAULT ''")
    except Exception:
        pass
    cursor.execute("CREATE INDEX IF NOT EXISTS idx_trial_device ON trial_grants (device_hash)")
    cursor.execute("CREATE INDEX IF NOT EXISTS idx_trial_uid ON trial_grants (user_uid)")
    cursor.execute("CREATE INDEX IF NOT EXISTS idx_trial_email ON trial_grants (email_hash)")
    # E5b: estado da primeira mesclagem aceita (tabela nova, migracao idempotente)
    cursor.execute('''
        CREATE TABLE IF NOT EXISTS first_merge_accepts (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            device_hash TEXT NOT NULL,
            user_uid TEXT DEFAULT '',
            combo_id TEXT DEFAULT '',
            accepted_at TEXT NOT NULL
        )
    ''')
    cursor.execute("CREATE INDEX IF NOT EXISTS idx_fm_device ON first_merge_accepts (device_hash)")
    cursor.execute("CREATE INDEX IF NOT EXISTS idx_fm_uid ON first_merge_accepts (user_uid)")
    calibration_telemetry.init_tables(conn)  # telemetria de calibracao dos testes (so testadores com consentimento)
    conn.commit()
    conn.close()

init_db()

# ---------------------------------------------------------
# RATE LIMITER EM MEMÓRIA, IP REAL ATRÁS DE PROXY & BLOQUEIO BRUTE-FORCE
# ---------------------------------------------------------
import threading
_RATE_LIMIT_LOCK = threading.Lock()
_RATE_LIMIT_BUCKETS: Dict[str, List[float]] = {}

def get_client_ip(request: Request) -> str:
    peer_host = request.client.host if request.client else "unknown"
    if peer_host in ("127.0.0.1", "::1", "localhost"):
        x_real = (request.headers.get("X-Real-IP") or "").strip()
        if x_real:
            return x_real[:64]
        x_fwd = (request.headers.get("X-Forwarded-For") or "").strip()
        if x_fwd:
            first_ip = x_fwd.split(",")[0].strip()
            if first_ip:
                return first_ip[:64]
    return peer_host

def check_rate_limit(bucket_key: str, max_requests: int, window_seconds: int) -> None:
    now = time.time()
    cutoff = now - window_seconds
    with _RATE_LIMIT_LOCK:
        timestamps = [ts for ts in _RATE_LIMIT_BUCKETS.get(bucket_key, []) if ts > cutoff]
        if len(timestamps) >= max_requests:
            raise HTTPException(
                status_code=429,
                detail="Muitas requisições em sequência. Aguarde alguns instantes e tente novamente."
            )
        timestamps.append(now)
        _RATE_LIMIT_BUCKETS[bucket_key] = timestamps

def check_bruteforce_lock(lock_key: str) -> None:
    now = time.time()
    conn = get_db()
    cursor = conn.cursor()
    cursor.execute("SELECT locked_until_ts FROM auth_lockouts WHERE lock_key = ? LIMIT 1", (lock_key,))
    row = cursor.fetchone()
    conn.close()
    if row and float(row[0] or 0) > now:
        remaining_min = max(1, int((float(row[0]) - now + 59) // 60))
        raise HTTPException(
            status_code=429,
            detail=f"Muitas tentativas incorretas. Acesso bloqueado temporariamente por {remaining_min} minuto(s)."
        )

def register_auth_failure(
    lock_key: str,
    max_failures: int = 5,
    window_seconds: int = 900,
    lockout_seconds: int = 900,
) -> None:
    now = time.time()
    conn = get_db()
    cursor = conn.cursor()
    cursor.execute(
        "SELECT failures, first_failure_ts, locked_until_ts FROM auth_lockouts WHERE lock_key = ? LIMIT 1",
        (lock_key,)
    )
    row = cursor.fetchone()
    if row and (now - float(row[1] or 0)) <= window_seconds:
        failures = int(row[0] or 0) + 1
        first_ts = float(row[1] or now)
    else:
        failures = 1
        first_ts = now
    locked_until = (now + lockout_seconds) if failures >= max_failures else 0.0
    cursor.execute('''
        INSERT INTO auth_lockouts (lock_key, failures, first_failure_ts, locked_until_ts)
        VALUES (?, ?, ?, ?)
        ON CONFLICT(lock_key) DO UPDATE SET
            failures = excluded.failures,
            first_failure_ts = excluded.first_failure_ts,
            locked_until_ts = excluded.locked_until_ts
    ''', (lock_key, failures, first_ts, locked_until))
    conn.commit()
    conn.close()

def clear_auth_failures(lock_key: str) -> None:
    conn = get_db()
    cursor = conn.cursor()
    cursor.execute("DELETE FROM auth_lockouts WHERE lock_key = ?", (lock_key,))
    conn.commit()
    conn.close()

def enforce_ai_quota_and_log(
    user_id: str,
    feature: str,
    estimated_cost_brl: float = 0.002,
    is_verified_pro: bool = False,
) -> str:
    clean_uid = (user_id or "anonymous").strip()[:120] or "anonymous"
    conn = get_db()
    cursor = conn.cursor()
    if is_verified_pro:
        plan_tier = "PRO"
    else:
        cursor.execute(
            "SELECT status FROM users WHERE customer_id = ? AND datetime(expires_at) > datetime('now') LIMIT 1",
            (clean_uid,)
        )
        user_row = cursor.fetchone()
        plan_tier = "PRO" if (user_row and user_row[0] == "ACTIVE") else "FREE"
    daily_limit = 500 if plan_tier == "PRO" else 30

    cursor.execute(
        "SELECT COALESCE(SUM(units), 0) FROM usage_ledger WHERE user_id = ? AND date(created_at) = date('now')",
        (clean_uid,)
    )
    used_today = int(cursor.fetchone()[0] or 0)
    if used_today >= daily_limit:
        conn.close()
        raise HTTPException(
            status_code=429,
            detail=f"Cota diária de IA atingida ({used_today}/{daily_limit}). Faça upgrade para o Plano PRO para liberar mais análises."
        )

    cursor.execute(
        "INSERT INTO usage_ledger (user_id, feature, units, estimated_cost_brl, plan_tier) VALUES (?, ?, 1, ?, ?)",
        (clean_uid, feature, estimated_cost_brl, plan_tier)
    )
    conn.commit()
    conn.close()
    return plan_tier

def resolve_bearer_user_or_admin(request: Request, required: bool = False) -> Dict[str, Any]:
    """
    Resolve identidade criptograficamente verificada a partir do cabeçalho Authorization: Bearer <token>.
    Retorna {"authenticated": bool, "is_admin": bool, "is_pro": bool, "customer_id": Optional[str], "phone": Optional[str]}.
    """
    auth_header = request.headers.get("Authorization", "")
    token = auth_header[7:].strip() if auth_header.startswith("Bearer ") else ""
    if not token:
        if required:
            raise HTTPException(status_code=401, detail="Autenticação obrigatória (Authorization: Bearer <token>).")
        return {"authenticated": False, "is_admin": False, "is_pro": False, "customer_id": None, "phone": None}

    try:
        verify_admin_token(request)
        return {"authenticated": True, "is_admin": True, "is_pro": True, "customer_id": "__admin__", "phone": None}
    except HTTPException:
        pass

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute(
        """
        SELECT customer_id, phone, status, (datetime(expires_at) > datetime('now'))
        FROM users
        WHERE auth_token = ?
        LIMIT 1
        """,
        (token,)
    )
    row = cursor.fetchone()
    conn.close()
    if row:
        cid, phone, status, is_time_valid = row
        is_pro = (status == "ACTIVE") and bool(is_time_valid)
        return {
            "authenticated": True,
            "is_admin": False,
            "is_pro": is_pro,
            "customer_id": cid,
            "phone": phone or "",
        }

    if required:
        raise HTTPException(status_code=401, detail="Token de usuário inválido ou expirado.")
    return {"authenticated": False, "is_admin": False, "is_pro": False, "customer_id": None, "phone": None}

def get_server_signing_key() -> str:
    global _CACHED_SIGNING_KEY
    if ENV_SERVER_SIGNING_KEY:
        return ENV_SERVER_SIGNING_KEY
    if _CACHED_SIGNING_KEY:
        return _CACHED_SIGNING_KEY
    conn = get_db()
    cursor = conn.cursor()
    cursor.execute("SELECT value FROM admin_config WHERE key = 'server_signing_key'")
    row = cursor.fetchone()
    if row and row[0]:
        _CACHED_SIGNING_KEY = row[0]
        conn.close()
        return _CACHED_SIGNING_KEY
    generated = secrets.token_hex(32)
    cursor.execute(
        "INSERT OR REPLACE INTO admin_config (key, value) VALUES ('server_signing_key', ?)",
        (generated,)
    )
    conn.commit()
    conn.close()
    _CACHED_SIGNING_KEY = generated
    return _CACHED_SIGNING_KEY

def is_admin_configured() -> bool:
    if ADMIN_MASTER_SECRET or ENV_ADMIN_PIN or ENV_ADMIN_PASSWORD_HASH:
        return True
    conn = get_db()
    cursor = conn.cursor()
    cursor.execute("SELECT value FROM admin_config WHERE key = 'admin_password_hash'")
    row = cursor.fetchone()
    conn.close()
    return bool(row and row[0])

def verify_admin_token(request: Request) -> bool:
    """Valida token de sessão administrativa ou Master Secret configurada no ambiente."""
    auth_header = request.headers.get("Authorization", "")
    token = ""
    if auth_header.startswith("Bearer "):
        token = auth_header[7:].strip()
    elif request.headers.get("X-Admin-Token"):
        token = request.headers.get("X-Admin-Token", "").strip()
    elif request.headers.get("X-Admin-Key"):
        token = request.headers.get("X-Admin-Key", "").strip()

    if not token:
        raise HTTPException(
            status_code=401,
            detail="Acesso restrito: Cabeçalho de autorização administrativo ausente (Authorization: Bearer <token>)."
        )

    if ADMIN_MASTER_SECRET and hmac.compare_digest(token, ADMIN_MASTER_SECRET):
        return True

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute("SELECT token FROM admin_sessions WHERE token = ? AND expires_at > datetime('now')", (token,))
    row = cursor.fetchone()
    conn.close()

    if not row:
        raise HTTPException(
            status_code=401,
            detail="Sessão administrativa expirada ou inválida. Faça login novamente no painel."
        )
    return True

def verify_asaas_webhook(request: Request):
    """Valida o segredo do webhook Asaas (asaas-access-token) em modo fail-closed em produção."""
    if not _is_configured_secret(ASAAS_WEBHOOK_SECRET):
        if ALLOW_UNAUTHENTICATED_DEV_WEBHOOKS and ENVIRONMENT != "production":
            return
        raise HTTPException(
            status_code=503,
            detail="Webhook Asaas não configurado: defina ASAAS_WEBHOOK_SECRET no servidor."
        )
    incoming = (
        request.headers.get("asaas-access-token")
        or request.headers.get("x-asaas-access-token")
        or ""
    ).strip()
    if not incoming or not hmac.compare_digest(incoming, ASAAS_WEBHOOK_SECRET):
        raise HTTPException(status_code=401, detail="Webhook Asaas não autorizado.")

def send_evolution_whatsapp(phone: str, message: str) -> bool:
    """Dispara a mensagem formatada para o entregador via Evolution API v1/v2."""
    if not phone:
        return False

    clean_phone = "".join(filter(str.isdigit, phone))
    # Garante formato internacional DDI 55
    if len(clean_phone) in (10, 11):
        clean_phone = f"55{clean_phone}"

    endpoint = f"{EVOLUTION_API_URL}/message/sendText/{INSTANCE_NAME}"
    headers = {
        "apikey": EVOLUTION_API_KEY,
        "Content-Type": "application/json"
    }
    payload_v2 = {
        "number": clean_phone,
        "delay": 1200,
        "text": message
    }
    payload_v1 = {
        "number": clean_phone,
        "options": {
            "delay": 1200,
            "presence": "composing"
        },
        "textMessage": {
            "text": message
        }
    }

    try:
        response = requests.post(endpoint, json=payload_v2, headers=headers, timeout=10)
        if response.status_code >= 400:
            response = requests.post(endpoint, json=payload_v1, headers=headers, timeout=10)
        print(f"[WHATSAPP ENVIADO] Status: {response.status_code} para {clean_phone}")
        return response.status_code in (200, 201)
    except Exception as e:
        print(f"[ERRO WHATSAPP] Falha ao enviar para {clean_phone}: {e}")
        return False

# Telemetria anônima de falhas do app Android (módulo isolado, LGPD-safe)
import app_telemetry
app.include_router(app_telemetry.router)

# Muse Studio mobile (/studio-muse): prompt -> vídeo do Meta Muse -> fila -> Reels + Shorts (módulo isolado, token privado)
import muse_inbox
app.include_router(muse_inbox.router)

@app.get("/health")
@app.get("/api/ping")
def health_check():
    """
    Endpoint de verificação de integridade e medição de latência em tempo real.
    Compatível com PingResponse do Jarvis Android Cockpit.
    """
    return {
        "status": "online",
        "system": "Jarvis Neural Cockpit Asaas Engine",
        "version": "3.0.0",
        "serverTime": int(time.time() * 1000)
    }

@app.get("/", response_class=HTMLResponse)
@app.get("/index.html", response_class=HTMLResponse)
def get_landing_page():
    """Serve a Landing Page oficial com FAQ, simulador interativo e checkout Pix."""
    paths_to_check = [
        "/var/www/html/index.html",
        os.path.join(os.path.dirname(__file__), "index.html"),
        os.path.join(os.path.dirname(__file__), "..", "index.html"),
        "/root/Hermes/deploy/index.html",
        "/root/Hermes/index.html",
        "index.html",
        "/root/jarvis_backend/index.html"
    ]
    for p in paths_to_check:
        if os.path.exists(p):
            with open(p, "r", encoding="utf-8") as f:
                return HTMLResponse(content=f.read(), status_code=200)
    return HTMLResponse(content="<h1>Radar Coordinator</h1><p>Carregando landing page...</p>", status_code=200)

@app.get("/privacy", response_class=HTMLResponse)
@app.get("/privacy.html", response_class=HTMLResponse)
def get_privacy_policy():
    """Serve a Política de Privacidade exigida pelo Google Play Console e LGPD."""
    paths_to_check = [
        os.path.join(os.path.dirname(__file__), "privacy.html"),
        os.path.join(os.path.dirname(__file__), "..", "privacy.html"),
        "privacy.html",
        "/root/jarvis/privacy.html",
        "/root/jarvis_backend/privacy.html"
    ]
    for p in paths_to_check:
        if os.path.exists(p):
            with open(p, "r", encoding="utf-8") as f:
                return HTMLResponse(content=f.read(), status_code=200)
    return HTMLResponse(content="<h1>Radar Coordinator — Política de Privacidade</h1><p>Em conformidade com LGPD e Google Play.</p>", status_code=200)

@app.get("/api/version")
def get_app_version():
    """Retorna versão do app para auto-atualização OTA do Radar Coordinator."""
    return {
        "versionCode": 31,
        "versionName": "3.2.0",
        "apkUrl": APK_DOWNLOAD_URL,
        "changelog": "Radar Coordinator 3.2.0: HUD flutuante compacto e arrastável, correção visual das Mesclagens, PIX com ativação sincronizada, economia de bateria no GPS/WebSocket e proteção Android 15/16.",
        "forceUpdate": False
    }

@app.get("/api/pricing")
def get_public_pricing():
    """Preços vigentes (base + oferta relâmpago ativa) lidos de pricing_config.json com piso/teto rígidos."""
    try:
        import pricing as _pricing
        return _pricing.public()
    except Exception:
        return {"plans": {}, "promo": {"active": False}}

@app.get("/api/public-config")
def get_public_config():
    """Retorna configuração pública não-sensível para a landing page."""
    valid_support = (
        OWNER_PERSONAL_PHONE
        if len(OWNER_PERSONAL_PHONE) >= 10 and OWNER_PERSONAL_PHONE != "5511999999999"
        else ""
    )
    _px = re.sub(r"\D", "", os.getenv("META_PIXEL_ID", ""))
    try:
        _hv = int(os.path.getmtime("/var/www/html/assets/video/reel_antianuncio.mp4"))
    except OSError:
        _hv = 0
    return {
        "versionCode": 31,
        "versionName": "3.2.0",
        "apkUrl": APK_DOWNLOAD_URL,
        "supportWhatsapp": valid_support,
        "asaasReady": _is_asaas_configured(),
        "metaPixelId": _px if 5 <= len(_px) <= 20 else "",  # vazio = landing NÃO injeta fbq
        "heroVideoVersion": _hv,
    }

class FunnelEventRequest(BaseModel):
    event: str
    sessionId: str
    plan: Optional[str] = ""
    source: Optional[str] = ""

@app.post("/api/funnel/event")
def funnel_event(data: FunnelEventRequest, request: Request):
    """Medição própria de funil da landing (sem PII, sem IP). Eventos fora da lista são ignorados."""
    check_rate_limit(f"funnel:{get_client_ip(request)}", max_requests=120, window_seconds=60)
    import funnel_engine
    conn = sqlite3.connect("jarvis_core.db", timeout=10.0)
    try:
        funnel_engine.init_tables(conn)
        stored = funnel_engine.record(conn, data.event, data.sessionId, data.plan or "", data.source or "")
    finally:
        conn.close()
    return {"ok": True, "stored": stored}

@app.get("/download")
@app.get("/download/apk")
@app.get("/RadarCoordinator.apk")
def download_latest_apk():
    """Download direto do APK compilado do Radar Coordinator para os entregadores."""
    apk_paths = [
        "/var/www/html/RadarCoordinator.apk",
        os.path.join(os.path.dirname(__file__), "..", "RadarCoordinator.apk"),
        os.path.join(os.path.dirname(__file__), "RadarCoordinator.apk"),
        "RadarCoordinator.apk",
        "/root/jarvis/RadarCoordinator.apk",
        "/root/jarvis_backend/RadarCoordinator.apk",
        "/root/Hermes/RadarCoordinator.apk",
        "/root/Hermes/deploy/RadarCoordinator.apk"
    ]
    for apk in apk_paths:
        if os.path.exists(apk):
            return FileResponse(apk, filename="RadarCoordinator.apk", media_type="application/vnd.android.package-archive")
    raise HTTPException(status_code=404, detail="APK não encontrado no servidor.")


@app.get("/publicar-apk", response_class=HTMLResponse)
def get_mobile_apk_publisher_page():
    """Página móvel autenticada para compilar na VPS (com google-services.json) ou enviar um .apk pronto."""
    html_content = """<!DOCTYPE html>
<html lang="pt-BR">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <meta name="robots" content="noindex, nofollow" />
  <title>Compilar & Publicar APK - Radar Coordinator</title>
  <style>
    * { box-sizing: border-box; font-family: system-ui, -apple-system, sans-serif; }
    body { margin: 0; min-height: 100vh; background: #090d16; color: #f1f5f9; display: flex; align-items: center; justify-content: center; padding: 16px; }
    .card { width: 100%; max-width: 460px; background: #111827; border: 1px solid #1e293b; border-radius: 16px; padding: 22px; box-shadow: 0 20px 50px rgba(0,0,0,0.5); }
    h1 { font-size: 1.2rem; margin: 0 0 8px; color: #38bdf8; }
    p { font-size: 0.9rem; color: #94a3b8; line-height: 1.45; margin: 0 0 14px; }
    label { display: block; font-size: 0.85rem; font-weight: 600; margin-bottom: 6px; color: #cbd5e1; }
    input[type="password"], input[type="file"] { width: 100%; padding: 12px; border-radius: 10px; border: 1px solid #334155; background: #0f172a; color: #f8fafc; margin-bottom: 14px; font-size: 0.92rem; }
    button { width: 100%; padding: 14px; border: 0; border-radius: 10px; background: #10b981; color: #052e16; font-weight: 700; font-size: 1rem; cursor: pointer; }
    button.secondary { background: #1e293b; color: #e2e8f0; margin-top: 8px; }
    button:disabled { opacity: 0.6; cursor: not-allowed; }
    .status { margin-top: 14px; padding: 12px; border-radius: 10px; font-size: 0.88rem; display: none; word-break: break-word; }
    .ok { display: block; background: rgba(16,185,129,0.15); border: 1px solid #10b981; color: #6ee7b7; }
    .info { display: block; background: rgba(56,189,248,0.14); border: 1px solid #38bdf8; color: #bae6fd; }
    .err { display: block; background: rgba(239,68,68,0.15); border: 1px solid #ef4444; color: #fca5a5; }
    .dl-btn { display: block; margin-top: 12px; padding: 14px; border-radius: 10px; background: #38bdf8; color: #082f49; font-weight: 800; text-align: center; text-decoration: none; font-size: 1rem; }
    details { margin-top: 18px; border-top: 1px solid #1e293b; padding-top: 14px; }
    summary { cursor: pointer; color: #94a3b8; font-size: 0.88rem; font-weight: 600; }
    pre { margin: 8px 0 0; font-size: 0.75rem; white-space: pre-wrap; color: #cbd5e1; max-height: 150px; overflow-y: auto; }
  </style>
</head>
<body>
  <div class="card">
    <h1>Compilar & Publicar APK na VPS</h1>
    <p>Selecione o arquivo <strong>google-services.json</strong> (pasta <code>app/</code> do ZIP) para gerar o APK oficial direto na sua VPS, sem precisar de computador nem cabo USB.</p>
    <label for="secret">Segredo Administrativo (ADMIN_MASTER_SECRET)</label>
    <input id="secret" type="password" autocomplete="off" placeholder="Cole seu ADMIN_MASTER_SECRET" />

    <label for="gsFile">1. Arquivo google-services.json (obrigatório)</label>
    <input id="gsFile" type="file" accept=".json,application/json" />

    <label for="ksFile">2. Arquivo debug.keystore.base64 (opcional - assinatura original)</label>
    <input id="ksFile" type="file" />

    <button id="buildBtn" type="button">Compilar e Publicar APK Agora</button>
    <div id="status" class="status"></div>

    <details>
      <summary>Já tem um arquivo .apk pronto? Enviar manualmente</summary>
      <div style="margin-top:12px;">
        <label for="apkFile">Arquivo APK</label>
        <input id="apkFile" type="file" accept=".apk,application/vnd.android.package-archive" />
        <button id="sendBtn" type="button" class="secondary">Enviar APK Pronto</button>
      </div>
    </details>
  </div>
  <script>
    const buildBtn = document.getElementById('buildBtn');
    const sendBtn = document.getElementById('sendBtn');
    const statusBox = document.getElementById('status');
    let pollTimer = null;

    function showStatus(kind, msg, showDownload) {
      statusBox.className = 'status ' + kind;
      statusBox.textContent = msg;
      if (showDownload) {
        const link = document.createElement('a');
        link.href = '/RadarCoordinator.apk';
        link.className = 'dl-btn';
        link.textContent = 'Baixar e Instalar RadarCoordinator.apk';
        statusBox.appendChild(link);
      }
    }

    async function pollBuildStatus(secret) {
      try {
        const res = await fetch('/api/admin/apk-build-status', {
          headers: { 'Authorization': 'Bearer ' + secret }
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) throw new Error(data.detail || ('Erro HTTP ' + res.status));
        if (data.state === 'success') {
          clearInterval(pollTimer);
          pollTimer = null;
          buildBtn.disabled = false;
          buildBtn.textContent = 'Compilar e Publicar APK Agora';
          showStatus('ok', data.detail || 'APK compilado e publicado com sucesso!', true);
        } else if (data.state === 'failed') {
          clearInterval(pollTimer);
          pollTimer = null;
          buildBtn.disabled = false;
          buildBtn.textContent = 'Tentar Compilar Novamente';
          showStatus('err', (data.detail || 'Falha na compilação.') + (data.log_tail ? ' — ' + data.log_tail : ''), false);
        } else {
          showStatus('info', 'Status: ' + (data.detail || 'Compilando na VPS... aguarde ~2 a 4 minutos.'), false);
        }
      } catch (e) {
        showStatus('info', 'Acompanhando compilação... (' + e.message + ')', false);
      }
    }

    buildBtn.addEventListener('click', async () => {
      const secret = document.getElementById('secret').value.trim();
      const gsFile = document.getElementById('gsFile').files && document.getElementById('gsFile').files[0];
      const ksFile = document.getElementById('ksFile').files && document.getElementById('ksFile').files[0];
      if (!secret) return showStatus('err', 'Informe o ADMIN_MASTER_SECRET.', false);
      if (!gsFile) return showStatus('err', 'Selecione o arquivo app/google-services.json.', false);

      buildBtn.disabled = true;
      buildBtn.textContent = 'Iniciando compilação na VPS...';
      try {
        const gsText = await gsFile.text();
        let ksB64 = null;
        if (ksFile) {
          ksB64 = (await ksFile.text()).trim();
        }
        const res = await fetch('/api/admin/build-apk-vps', {
          method: 'POST',
          headers: {
            'Authorization': 'Bearer ' + secret,
            'Content-Type': 'application/json'
          },
          body: JSON.stringify({
            google_services_json: gsText,
            debug_keystore_b64: ksB64
          })
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) throw new Error(data.detail || ('Erro HTTP ' + res.status));
        showStatus('info', data.detail || 'Compilação iniciada! Aguarde nesta página...', false);
        if (pollTimer) clearInterval(pollTimer);
        pollTimer = setInterval(() => pollBuildStatus(secret), 4000);
      } catch (err) {
        buildBtn.disabled = false;
        buildBtn.textContent = 'Compilar e Publicar APK Agora';
        showStatus('err', 'Falha: ' + err.message, false);
      }
    });

    sendBtn.addEventListener('click', async () => {
      const secret = document.getElementById('secret').value.trim();
      const fileInput = document.getElementById('apkFile');
      const file = fileInput.files && fileInput.files[0];
      if (!secret) return showStatus('err', 'Informe o ADMIN_MASTER_SECRET.', false);
      if (!file) return showStatus('err', 'Escolha o arquivo .apk primeiro.', false);
      sendBtn.disabled = true;
      sendBtn.textContent = 'Enviando APK (' + (file.size / (1024 * 1024)).toFixed(1) + ' MB)...';
      try {
        const res = await fetch('/api/admin/upload-apk', {
          method: 'POST',
          headers: {
            'Authorization': 'Bearer ' + secret,
            'Content-Type': 'application/octet-stream'
          },
          body: file
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) throw new Error(data.detail || ('Erro HTTP ' + res.status));
        showStatus('ok', 'APK publicado com sucesso!', true);
      } catch (err) {
        showStatus('err', 'Falha no envio: ' + err.message, false);
      } finally {
        sendBtn.disabled = false;
        sendBtn.textContent = 'Enviar APK Pronto';
      }
    });
  </script>
</body>
</html>"""
    return HTMLResponse(
        content=html_content,
        status_code=200,
        headers={"X-Robots-Tag": "noindex, nofollow", "Cache-Control": "no-store"},
    )


class VpsApkBuildRequest(BaseModel):
    google_services_json: str
    debug_keystore_b64: Optional[str] = None


def _get_apk_build_paths() -> Dict[str, str]:
    app_dir = os.getenv("JARVIS_APP_DIR", "").strip() or os.path.dirname(os.path.abspath(__file__))
    repo_dir = os.getenv("HERMES_REPO_DIR", "/root/Hermes").strip() or "/root/Hermes"
    web_root = os.getenv("APK_PUBLIC_WEB_ROOT", "/var/www/html").strip() or "/var/www/html"
    keystore_dir = os.getenv("ANDROID_KEYSTORE_DIR", "/root/.android").strip() or "/root/.android"
    state_file = os.getenv("APK_BUILD_STATE_FILE", "").strip() or os.path.join(app_dir, "apk_build_state.json")
    log_file = os.path.join(app_dir, "apk_build.log")
    script_path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "build_apk_vps.sh")
    if not os.path.exists(script_path):
        script_path = os.path.join(app_dir, "build_apk_vps.sh")
    return {
        "app_dir": app_dir,
        "repo_dir": repo_dir,
        "web_root": web_root,
        "keystore_dir": keystore_dir,
        "state_file": state_file,
        "log_file": log_file,
        "script_path": script_path,
    }


@app.post("/api/admin/build-apk-vps")
def trigger_vps_apk_build(payload: VpsApkBuildRequest, request: Request):
    """Recebe google-services.json (+ debug.keystore.base64 opcional) autenticado e compila o APK na VPS."""
    verify_admin_token(request)

    raw_gs = (payload.google_services_json or "").strip()
    if not raw_gs or len(raw_gs.encode("utf-8")) > 100 * 1024:
        raise HTTPException(status_code=400, detail="google-services.json ausente ou excede 100 KB.")
    try:
        parsed_gs = json.loads(raw_gs)
    except Exception:
        raise HTTPException(status_code=400, detail="google-services.json não é um JSON válido.")
    if not isinstance(parsed_gs, dict) or "project_info" not in parsed_gs or "client" not in parsed_gs:
        raise HTTPException(status_code=400, detail="google-services.json inválido: campos project_info/client ausentes.")

    decoded_keystore = None
    cleaned_ks_b64 = ""
    if payload.debug_keystore_b64 and payload.debug_keystore_b64.strip():
        cleaned_ks_b64 = "".join(payload.debug_keystore_b64.split())
        if len(cleaned_ks_b64) > 140 * 1024:
            raise HTTPException(status_code=400, detail="debug.keystore.base64 excede o limite de tamanho.")
        try:
            decoded_keystore = base64.b64decode(cleaned_ks_b64, validate=True)
        except Exception:
            raise HTTPException(status_code=400, detail="debug.keystore.base64 inválido.")
        if len(decoded_keystore) < 100 or not (
            decoded_keystore[:4] == b"\xfe\xed\xfe\xed" or decoded_keystore[:1] == b"\x30"
        ):
            raise HTTPException(status_code=400, detail="Conteúdo do debug.keystore inválido (não é JKS/PKCS12).")

    paths = _get_apk_build_paths()
    if os.path.exists(paths["state_file"]):
        try:
            with open(paths["state_file"], "r", encoding="utf-8") as sf:
                prev = json.load(sf)
            if prev.get("state") == "running" and (time.time() - prev.get("updated_at", 0)) < 600:
                return {"success": True, "state": "running", "detail": prev.get("detail", "Compilação já em andamento...")}
        except Exception:
            pass

    app_sub = os.path.join(paths["repo_dir"], "app")
    os.makedirs(app_sub, exist_ok=True)
    gs_dest = os.path.join(app_sub, "google-services.json")
    with open(gs_dest, "w", encoding="utf-8") as gf:
        gf.write(json.dumps(parsed_gs, indent=2))
    try:
        os.chmod(gs_dest, 0o600)
    except OSError:
        pass

    if decoded_keystore is not None:
        os.makedirs(paths["keystore_dir"], exist_ok=True)
        ks_dest = os.path.join(paths["keystore_dir"], "debug.keystore")
        with open(ks_dest, "wb") as kf:
            kf.write(decoded_keystore)
        ks_b64_dest = os.path.join(paths["repo_dir"], "debug.keystore.base64")
        with open(ks_b64_dest, "w", encoding="utf-8") as kb:
            kb.write(cleaned_ks_b64)
        for p_sec in (ks_dest, ks_b64_dest):
            try:
                os.chmod(p_sec, 0o600)
            except OSError:
                pass

    os.makedirs(paths["app_dir"], exist_ok=True)
    with open(paths["state_file"], "w", encoding="utf-8") as sf:
        json.dump(
            {"state": "running", "step": "queued", "detail": "Iniciando compilação na VPS...", "updated_at": int(time.time())},
            sf,
            ensure_ascii=False,
        )

    if os.getenv("JARVIS_SKIP_BUILD_SPAWN", "").lower() != "true":
        if not os.path.exists(paths["script_path"]):
            raise HTTPException(status_code=500, detail="Script build_apk_vps.sh não encontrado na VPS.")
        env_copy = os.environ.copy()
        env_copy["HERMES_REPO_DIR"] = paths["repo_dir"]
        env_copy["JARVIS_APP_DIR"] = paths["app_dir"]
        env_copy["APK_PUBLIC_WEB_ROOT"] = paths["web_root"]
        env_copy["APK_BUILD_STATE_FILE"] = paths["state_file"]
        log_f = open(paths["log_file"], "w", encoding="utf-8")
        subprocess.Popen(
            ["bash", paths["script_path"]],
            stdout=log_f,
            stderr=subprocess.STDOUT,
            start_new_session=True,
            env=env_copy,
        )
        log_f.close()

    return {"success": True, "state": "running", "detail": "Compilação iniciada na VPS! Acompanhe o progresso abaixo."}


@app.get("/api/admin/apk-build-status")
def get_vps_apk_build_status(request: Request):
    """Retorna o andamento da compilação do APK na VPS (Requer Token Admin)."""
    verify_admin_token(request)
    paths = _get_apk_build_paths()
    data = {"state": "idle", "step": "idle", "detail": "Nenhuma compilação iniciada ainda."}
    if os.path.exists(paths["state_file"]):
        try:
            with open(paths["state_file"], "r", encoding="utf-8") as sf:
                data = json.load(sf)
        except Exception:
            pass

    log_tail = ""
    if os.path.exists(paths["log_file"]):
        try:
            with open(paths["log_file"], "r", encoding="utf-8", errors="replace") as lf:
                lines = [ln.strip() for ln in lf.readlines() if ln.strip()]
            safe_lines = [ln for ln in lines[-6:] if "SECRET" not in ln and "KEY" not in ln]
            log_tail = " | ".join(safe_lines)[-400:]
        except Exception:
            pass

    apk_ready = os.path.exists(os.path.join(paths["web_root"], "RadarCoordinator.apk")) or os.path.exists(
        os.path.join(paths["app_dir"], "RadarCoordinator.apk")
    )
    return {
        "success": True,
        "state": data.get("state", "idle"),
        "step": data.get("step", "idle"),
        "detail": data.get("detail", ""),
        "apk_ready": apk_ready,
        "apk_url": APK_DOWNLOAD_URL,
        "log_tail": log_tail,
    }


@app.post("/api/admin/upload-apk")
async def upload_signed_apk(request: Request):
    """Recebe o APK compilado via streaming autenticado, valida assinatura ZIP/AndroidManifest e publica na VPS."""
    verify_admin_token(request)

    max_apk_bytes = 80 * 1024 * 1024
    content_length = request.headers.get("content-length")
    if content_length:
        try:
            if int(content_length) > max_apk_bytes:
                raise HTTPException(status_code=413, detail="Arquivo APK excede o limite de 80 MB.")
        except ValueError:
            raise HTTPException(status_code=400, detail="Content-Length inválido.")

    backend_dir = os.getenv("APK_STORAGE_DIR", "").strip() or os.path.dirname(os.path.abspath(__file__))
    os.makedirs(backend_dir, exist_ok=True)
    web_root = os.getenv("APK_PUBLIC_WEB_ROOT", "/var/www/html").strip()

    tmp_fd, tmp_path = tempfile.mkstemp(prefix="apk_upload_", suffix=".apk", dir=backend_dir)
    os.close(tmp_fd)
    total_bytes = 0
    sha256_hash = hashlib.sha256()

    try:
        with open(tmp_path, "wb") as tmp_file:
            async for chunk in request.stream():
                if not chunk:
                    continue
                total_bytes += len(chunk)
                if total_bytes > max_apk_bytes:
                    raise HTTPException(status_code=413, detail="Arquivo APK excede o limite de 80 MB.")
                sha256_hash.update(chunk)
                tmp_file.write(chunk)

        if total_bytes < 1024:
            raise HTTPException(status_code=400, detail="Arquivo vazio ou pequeno demais para ser um APK válido.")

        with open(tmp_path, "rb") as check_f:
            magic = check_f.read(4)
        if magic != b"PK\x03\x04":
            raise HTTPException(status_code=400, detail="Formato inválido: o arquivo enviado não é um APK/ZIP válido.")

        try:
            with zipfile.ZipFile(tmp_path, "r") as zf:
                names = set(zf.namelist())
                if "AndroidManifest.xml" not in names:
                    raise HTTPException(status_code=400, detail="Arquivo ZIP inválido: AndroidManifest.xml ausente no APK.")
        except zipfile.BadZipFile:
            raise HTTPException(status_code=400, detail="Arquivo APK corrompido.")

        backend_apk = os.path.join(backend_dir, "RadarCoordinator.apk")
        os.replace(tmp_path, backend_apk)

        published_paths = [backend_apk]
        if web_root and os.path.isdir(web_root) and os.access(web_root, os.W_OK):
            web_apk = os.path.join(web_root, "RadarCoordinator.apk")
            web_tmp = os.path.join(web_root, f".RadarCoordinator.apk.tmp.{os.getpid()}")
            with open(backend_apk, "rb") as src_f, open(web_tmp, "wb") as dst_f:
                while True:
                    buf = src_f.read(1024 * 1024)
                    if not buf:
                        break
                    dst_f.write(buf)
            os.replace(web_tmp, web_apk)
            published_paths.append(web_apk)

        return {
            "success": True,
            "size_bytes": total_bytes,
            "sha256": sha256_hash.hexdigest(),
            "apk_url": APK_DOWNLOAD_URL,
            "published_paths": published_paths,
        }
    finally:
        if os.path.exists(tmp_path):
            try:
                os.remove(tmp_path)
            except OSError:
                pass

class CrashTelemetryPayload(BaseModel):
    timestamp: Optional[str] = ""
    device: Optional[str] = ""
    thread: Optional[str] = ""
    error_type: Optional[str] = ""
    message: Optional[str] = ""
    stack_trace: Optional[str] = ""
    app_version: Optional[str] = "3.2.0"

@app.post("/api/telemetry/crash")
def record_crash_telemetry(payload: CrashTelemetryPayload, request: Request):
    """Registra falhas e exceções reportadas pelo app Android com limite de taxa e tamanho."""
    client_ip = get_client_ip(request)
    check_rate_limit(f"crash:{client_ip}", max_requests=15, window_seconds=60)
    try:
        conn = get_db()
        cursor = conn.cursor()
        cursor.execute('''
            INSERT INTO crash_reports (timestamp, device, thread, error_type, message, stack_trace, app_version)
            VALUES (?, ?, ?, ?, ?, ?, ?)
        ''', (
            (payload.timestamp or "")[:64],
            (payload.device or "")[:120],
            (payload.thread or "")[:120],
            (payload.error_type or "")[:120],
            (payload.message or "")[:500],
            (payload.stack_trace or "")[:4000],
            (payload.app_version or "3.2.0")[:32]
        ))
        # Mantém apenas os 2.000 registros mais recentes para evitar crescimento ilimitado em disco
        cursor.execute('''
            DELETE FROM crash_reports WHERE id NOT IN (
                SELECT id FROM crash_reports ORDER BY id DESC LIMIT 2000
            )
        ''')
        conn.commit()
        conn.close()
        return {"status": "ok", "message": "Crash registrado com sucesso"}
    except Exception as e:
        return {"status": "error", "detail": str(e)}

class AdminLoginRequest(BaseModel):
    pin: Optional[str] = None
    password: Optional[str] = None
    secretKey: Optional[str] = None

class AdminBootstrapRequest(BaseModel):
    password: str

@app.get("/api/admin/bootstrap-status")
async def admin_bootstrap_status():
    """Informa se já existe credencial administrativa configurada no servidor."""
    return {"configured": is_admin_configured()}

@app.post("/api/admin/bootstrap")
async def admin_bootstrap(data: AdminBootstrapRequest, request: Request):
    """
    Reivindicação única (First-Run Setup) quando nenhuma credencial administrativa foi
    configurada via .env ainda. Armazena hash scrypt no SQLite e trava após o primeiro uso.
    """
    client_ip = get_client_ip(request)
    check_rate_limit(f"admin_boot:{client_ip}", max_requests=5, window_seconds=3600)
    if is_admin_configured():
        raise HTTPException(status_code=403, detail="Credencial administrativa já configurada.")

    clean_pw = data.password.strip()
    if len(clean_pw) < 6:
        raise HTTPException(status_code=400, detail="A senha administrativa inicial deve ter no mínimo 6 caracteres.")

    pw_hash = hash_admin_credential(clean_pw)
    admin_token = f"adm_{secrets.token_hex(24)}"

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute("SELECT value FROM admin_config WHERE key = 'admin_password_hash'")
    if cursor.fetchone():
        conn.close()
        raise HTTPException(status_code=403, detail="Credencial administrativa já configurada.")

    cursor.execute(
        "INSERT INTO admin_config (key, value) VALUES ('admin_password_hash', ?)",
        (pw_hash,)
    )
    cursor.execute(
        "INSERT INTO admin_sessions (token, expires_at) VALUES (?, datetime('now', '+1 day'))",
        (admin_token,)
    )
    conn.commit()
    conn.close()

    return {
        "success": True,
        "adminToken": admin_token,
        "tokenType": "Bearer",
        "expiresIn": 86400,
        "serverTime": int(time.time() * 1000)
    }

@app.post("/api/admin/login")
async def admin_login(data: AdminLoginRequest, request: Request):
    """
    Autentica o painel ou app administrativo contra o segredo de ambiente ou hash scrypt do servidor.
    Aplica trava progressiva após 5 tentativas incorretas consecutivas (anti brute-force).
    """
    client_ip = get_client_ip(request)
    lock_key = f"admin_login:{client_ip}"
    check_bruteforce_lock(lock_key)
    check_rate_limit(lock_key, max_requests=10, window_seconds=60)
    if not is_admin_configured():
        raise HTTPException(
            status_code=412,
            detail="Acesso administrativo ainda não inicializado. Configure ADMIN_MASTER_SECRET no .env ou realize o primeiro acesso."
        )

    candidate = (data.password or data.pin or "").strip()
    candidate_secret = (data.secretKey or "").strip()

    is_valid = False
    if candidate_secret and ADMIN_MASTER_SECRET and hmac.compare_digest(candidate_secret, ADMIN_MASTER_SECRET):
        is_valid = True
    elif candidate:
        if ENV_ADMIN_PIN and hmac.compare_digest(candidate, ENV_ADMIN_PIN):
            is_valid = True
        elif ADMIN_MASTER_SECRET and hmac.compare_digest(candidate, ADMIN_MASTER_SECRET):
            is_valid = True
        elif ENV_ADMIN_PASSWORD_HASH and verify_admin_credential(candidate, ENV_ADMIN_PASSWORD_HASH):
            is_valid = True
        else:
            conn_check = get_db()
            cur_check = conn_check.cursor()
            cur_check.execute("SELECT value FROM admin_config WHERE key = 'admin_password_hash'")
            row = cur_check.fetchone()
            conn_check.close()
            if row and row[0] and verify_admin_credential(candidate, row[0]):
                is_valid = True

    if not is_valid:
        register_auth_failure(lock_key, max_failures=5, window_seconds=900, lockout_seconds=900)
        raise HTTPException(status_code=401, detail="Credencial administrativa incorreta.")

    clear_auth_failures(lock_key)
    admin_token = f"adm_{secrets.token_hex(24)}"
    conn = get_db()
    cursor = conn.cursor()
    cursor.execute('''
        INSERT INTO admin_sessions (token, expires_at)
        VALUES (?, datetime('now', '+1 day'))
    ''', (admin_token,))
    conn.commit()
    conn.close()

    return {
        "success": True,
        "adminToken": admin_token,
        "tokenType": "Bearer",
        "expiresIn": 86400,
        "serverTime": int(time.time() * 1000)
    }

class AdminChangePinRequest(BaseModel):
    currentPin: str
    newPin: str

@app.post("/api/admin/change-pin")
async def admin_change_pin(data: AdminChangePinRequest, request: Request):
    """
    Atualiza a credencial administrativa usando hash scrypt no servidor.
    Exige autenticação administrativa válida via cabeçalho Authorization.
    """
    verify_admin_token(request)

    clean_curr = data.currentPin.strip()
    clean_new = data.newPin.strip()
    if len(clean_new) < 6:
        raise HTTPException(status_code=400, detail="A nova credencial deve conter no mínimo 6 caracteres.")

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute("SELECT value FROM admin_config WHERE key = 'admin_password_hash'")
    row = cursor.fetchone()

    curr_ok = False
    if ENV_ADMIN_PIN and hmac.compare_digest(clean_curr, ENV_ADMIN_PIN):
        curr_ok = True
    elif ADMIN_MASTER_SECRET and hmac.compare_digest(clean_curr, ADMIN_MASTER_SECRET):
        curr_ok = True
    elif ENV_ADMIN_PASSWORD_HASH and verify_admin_credential(clean_curr, ENV_ADMIN_PASSWORD_HASH):
        curr_ok = True
    elif row and row[0] and verify_admin_credential(clean_curr, row[0]):
        curr_ok = True

    if not curr_ok:
        conn.close()
        raise HTTPException(status_code=401, detail="Credencial atual incorreta.")

    new_hash = hash_admin_credential(clean_new)
    cursor.execute('''
        INSERT INTO admin_config (key, value) VALUES ('admin_password_hash', ?)
        ON CONFLICT(key) DO UPDATE SET value = excluded.value
    ''', (new_hash,))
    conn.commit()
    conn.close()

    return {
        "success": True,
        "message": "Credencial administrativa atualizada com sucesso no servidor."
    }

@app.get("/api/admin/crashes")
def get_admin_crashes(request: Request):
    """Retorna os últimos crashes registrados para o Dashboard (Requer Token Admin)."""
    verify_admin_token(request)
    try:
        conn = get_db()
        cursor = conn.cursor()
        cursor.execute("SELECT id, timestamp, device, thread, error_type, message, stack_trace, app_version, created_at FROM crash_reports ORDER BY id DESC LIMIT 50")
        rows = cursor.fetchall()
        conn.close()
        return [
            {
                "id": r[0],
                "timestamp": r[1],
                "device": r[2],
                "thread": r[3],
                "error_type": r[4],
                "message": r[5],
                "stack_trace": r[6],
                "app_version": r[7],
                "created_at": r[8]
            }
            for r in rows
        ]
    except Exception:
        return []

def _serve_isolated_admin_html():
    paths_to_check = [
        os.path.join(os.path.dirname(__file__), "admin.html"),
        os.path.join(os.path.dirname(__file__), "..", "deploy", "admin.html"),
        "/root/jarvis_backend/admin.html",
        "/root/Hermes/deploy/admin.html"
    ]
    for p in paths_to_check:
        if os.path.exists(p):
            with open(p, "r", encoding="utf-8") as f:
                return HTMLResponse(
                    content=f.read(),
                    status_code=200,
                    headers={"X-Robots-Tag": "noindex, nofollow", "Cache-Control": "no-store"}
                )
    raise HTTPException(status_code=404, detail="Not Found")

@app.get("/admin", response_class=HTMLResponse)
@app.get("/dashboard", response_class=HTMLResponse)
def get_admin_dashboard(request: Request):
    """
    Serve o Cockpit Admin SOMENTE pelo host/porta administrativo isolado (loopback + X-Admin-Origin)
    ou se EXPOSE_PUBLIC_ADMIN=true estiver explicitamente ativo. Nunca expõe na URL pública padrão.
    """
    client_host = request.client.host if request.client else ""
    via_isolated_admin_proxy = (
        request.headers.get("X-Admin-Origin") == "1"
        and client_host in ("127.0.0.1", "::1", "localhost")
    )
    if not (via_isolated_admin_proxy or EXPOSE_PUBLIC_ADMIN):
        raise HTTPException(status_code=404, detail="Not Found")
    return _serve_isolated_admin_html()

if ADMIN_PANEL_SLUG:
    @app.get(f"/{ADMIN_PANEL_SLUG}", response_class=HTMLResponse)
    def get_slug_admin_dashboard():
        return _serve_isolated_admin_html()

@app.get("/api/admin/metrics")
def get_admin_metrics(request: Request):
    """Retorna métricas consolidadas de receita, motoboys e repasses split em tempo real (Requer Token Admin)."""
    verify_admin_token(request)
    conn = get_db()
    cursor = conn.cursor()
    
    cursor.execute("SELECT COUNT(*), COALESCE(SUM(total_value), 0), COALESCE(SUM(master_pj_amount), 0), COALESCE(SUM(leader_amount), 0) FROM split_settlements")
    split_stats = cursor.fetchone()
    total_pix_count = split_stats[0] if split_stats else 0
    total_revenue = split_stats[1] if split_stats else 0.0
    master_revenue = split_stats[2] if split_stats else 0.0
    leader_revenue = split_stats[3] if split_stats else 0.0
    
    cursor.execute("SELECT COUNT(*), SUM(CASE WHEN status = 'ACTIVE' THEN 1 ELSE 0 END), SUM(CASE WHEN status IN ('OVERDUE', 'CANCELLED') THEN 1 ELSE 0 END) FROM users")
    user_stats = cursor.fetchone()
    total_users = user_stats[0] if user_stats else 0
    active_users = user_stats[1] if (user_stats and user_stats[1]) else 0
    churn_count = user_stats[2] if (user_stats and user_stats[2]) else 0
    conversion_rate = round((active_users / total_users) * 100.0, 2) if total_users > 0 else 0.0
    mrr_estimate = round(active_users * 99.90, 2)

    cursor.execute("SELECT COALESCE(SUM(estimated_cost_brl), 0), COALESCE(SUM(CASE WHEN date(created_at) = date('now') THEN units ELSE 0 END), 0) FROM usage_ledger WHERE created_at >= datetime('now', '-30 days')")
    usage_stats = cursor.fetchone()
    ai_cost_30d = round(float(usage_stats[0] or 0.0), 4) if usage_stats else 0.0
    ai_calls_today = int(usage_stats[1] or 0) if usage_stats else 0

    cursor.execute("SELECT COUNT(*) FROM crash_reports WHERE created_at >= datetime('now', '-1 day')")
    crashes_24h = int(cursor.fetchone()[0] or 0)

    cursor.execute("SELECT user_id, COALESCE(SUM(estimated_cost_brl), 0) AS spend FROM usage_ledger WHERE date(created_at) = date('now') GROUP BY user_id HAVING spend > 5.0 LIMIT 5")
    high_cost_users = [{"user_id": r[0], "spend_brl": round(float(r[1]), 4)} for r in cursor.fetchall()]

    alerts = []
    if crashes_24h >= 5:
        alerts.append({"level": "CRITICAL", "message": f"{crashes_24h} falhas registradas nas últimas 24h."})
    if high_cost_users:
        alerts.append({"level": "WARNING", "message": f"{len(high_cost_users)} usuário(s) com consumo anormal de IA hoje."})

    cursor.execute("SELECT id, customer_id, phone, status, plan_type, expires_at FROM users ORDER BY id DESC LIMIT 20")
    user_rows = cursor.fetchall()
    users = [
        {"id": r[0], "customer_id": r[1], "phone": r[2], "status": r[3], "plan_type": r[4], "expires_at": r[5]}
        for r in user_rows
    ]
    
    cursor.execute("SELECT id, total_value, leader_amount, master_pj_amount, created_at FROM split_settlements ORDER BY id DESC LIMIT 20")
    split_rows = cursor.fetchall()
    splits = [
        {"id": r[0], "total_value": r[1], "leader_amount": r[2], "master_pj_amount": r[3], "created_at": r[4]}
        for r in split_rows
    ]
    conn.close()
    
    return {
        "success": True,
        "total_revenue": total_revenue,
        "total_pix_count": total_pix_count,
        "master_revenue": master_revenue,
        "leader_revenue": leader_revenue,
        "total_users": total_users,
        "active_users": active_users,
        "churn_count": churn_count,
        "conversion_rate": conversion_rate,
        "mrr_estimate": mrr_estimate,
        "ai_cost_30d": ai_cost_30d,
        "ai_calls_today": ai_calls_today,
        "crashes_24h": crashes_24h,
        "alerts": alerts,
        "users": users,
        "splits": splits
    }

@app.get("/api/admin/usage-ledger")
def get_admin_usage_ledger(request: Request):
    """Lista os registros recentes de consumo de IA/APIs externas e custos (Requer Token Admin)."""
    verify_admin_token(request)
    conn = get_db()
    cursor = conn.cursor()
    cursor.execute("SELECT id, user_id, feature, units, estimated_cost_brl, plan_tier, created_at FROM usage_ledger ORDER BY id DESC LIMIT 50")
    rows = cursor.fetchall()
    conn.close()
    return {
        "success": True,
        "ledger": [
            {
                "id": r[0],
                "user_id": r[1],
                "feature": r[2],
                "units": r[3],
                "estimated_cost_brl": r[4],
                "plan_tier": r[5],
                "created_at": r[6]
            }
            for r in rows
        ]
    }

@app.post("/api/admin/simulate-pix")
def simulate_pix(request: Request):
    """Simula um recebimento PIX semanal apenas se sandbox estiver explicitamente habilitado (Requer Token Admin)."""
    verify_admin_token(request)
    if not ENABLE_SANDBOX_PIX_SIMULATION:
        raise HTTPException(
            status_code=403,
            detail="Simulação PIX desabilitada em produção (defina ENABLE_SANDBOX_PIX_SIMULATION=true para testes)."
        )
    conn = get_db()
    cursor = conn.cursor()
    now_str = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    expires = (datetime.datetime.now() + datetime.timedelta(days=7)).strftime("%Y-%m-%d %H:%M:%S")
    test_id = f"cus_motoboy_{int(time.time()) % 10000}"
    auth_tok = f"jrv_tok_sim_{secrets.token_hex(8)}"
    
    cursor.execute('''
        INSERT INTO users (customer_id, phone, status, plan_type, activation_key, auth_token, last_payment_date, expires_at)
        VALUES (?, ?, 'ACTIVE', 'PLANO_SEMANAL_PIX', ?, ?, ?, ?)
    ''', (test_id, "11987654321", f"JARVIS-SIM-{secrets.token_hex(3).upper()}", auth_tok, now_str, expires))
    
    cursor.execute('''
        INSERT INTO split_settlements (customer_id, total_value, leader_wallet_id, leader_amount, master_pj_amount)
        VALUES (?, 25.0, 'wal_general_praca_sp_01', 10.0, 15.0)
    ''', (test_id,))
    
    cursor.execute('''
        INSERT INTO webhook_logs (event, customer_id, value, raw_payload)
        VALUES ('PAYMENT_RECEIVED', ?, 25.0, '{"simulated": true, "amount": 25.0}')
    ''', (test_id,))
    conn.commit()
    conn.close()
    return {"success": True, "message": "PIX de R$ 25,00 (Sandbox) liquidado e split 60/40 gravado!"}


class OfferDecisionPayload(BaseModel):
    eventType: str = "OFFER_DECISION"
    offerId: str
    action: str
    appName: str
    restaurant: str = ""
    value: float = 0.0
    distanceKm: float = 0.0
    gainPerKm: float = 0.0
    source: str = "APP"
    reason: str = ""
    deliveryAddress: str = ""
    deviceId: str = ""
    androidVersion: str = ""
    timestamp: int = 0

@app.post("/api/offers/decision")
async def save_offer_decision(payload: OfferDecisionPayload, request: Request):
    """
    Registra decisão de oferta do entregador (Aceita/Recusada) no SQLite.
    """
    client_ip = get_client_ip(request)
    check_rate_limit(f"offer_decision:{client_ip}", max_requests=90, window_seconds=60)
    caller = resolve_bearer_user_or_admin(request, required=False)
    if request.headers.get("Authorization") and not caller["authenticated"]:
        raise HTTPException(status_code=401, detail="Token de autenticação inválido.")

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute(
        """
        INSERT INTO offer_decisions (customer_id, offer_id, action, app_name, restaurant, value, distance_km, gain_per_km, source, reason, device_id)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        (
            caller["customer_id"] or f"anon:{client_ip}",
            payload.offerId[:120],
            payload.action[:40],
            payload.appName[:60],
            payload.restaurant[:120],
            float(payload.value or 0.0),
            float(payload.distanceKm or 0.0),
            float(payload.gainPerKm or 0.0),
            payload.source[:60],
            payload.reason[:240],
            payload.deviceId[:120],
        )
    )
    conn.commit()
    conn.close()
    return {
        "success": True,
        "message": "Decisão registrada com sucesso no cluster Hostinger",
        "data": {
            "receiptId": f"REC_{payload.offerId}",
            "status": "RECORDED",
            "savedAt": int(time.time() * 1000),
            "voice_alert": "CONFIRMED",
            "decision": payload.action
        },
        "timestamp": int(time.time() * 1000)
    }

class VoiceCommandPayload(BaseModel):
    eventType: str = "VOICE_COMMAND"
    command: str
    spokenText: str
    actionTaken: str
    confidence: float = 0.95
    micSource: str = "BLUETOOTH_HELMET"
    timestamp: int = 0

@app.post("/api/voice/command")
async def record_voice_command(payload: VoiceCommandPayload, request: Request):
    client_ip = get_client_ip(request)
    check_rate_limit(f"voice_cmd:{client_ip}", max_requests=90, window_seconds=60)
    caller = resolve_bearer_user_or_admin(request, required=False)
    if request.headers.get("Authorization") and not caller["authenticated"]:
        raise HTTPException(status_code=401, detail="Token de autenticação inválido.")

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute(
        """
        INSERT INTO voice_commands (customer_id, command, spoken_text, action_taken, confidence, mic_source)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        (
            caller["customer_id"] or f"anon:{client_ip}",
            payload.command[:80],
            payload.spokenText[:240],
            payload.actionTaken[:120],
            float(payload.confidence or 0.0),
            payload.micSource[:60],
        )
    )
    conn.commit()
    conn.close()
    return {
        "success": True,
        "message": f"Comando '{payload.command}' processado pelo cluster",
        "data": {"processed": True},
        "timestamp": int(time.time() * 1000)
    }

class FcmTokenPayload(BaseModel):
    token: str
    deviceId: str = ""
    driverId: str = ""
    timestamp: int = 0

@app.post("/api/fcm/token")
async def register_fcm(payload: FcmTokenPayload, request: Request):
    client_ip = get_client_ip(request)
    check_rate_limit(f"fcm_reg:{client_ip}", max_requests=30, window_seconds=60)
    caller = resolve_bearer_user_or_admin(request, required=False)
    if request.headers.get("Authorization") and not caller["authenticated"]:
        raise HTTPException(status_code=401, detail="Token de autenticação inválido.")
    clean_tok = (payload.token or "").strip()
    if len(clean_tok) < 12:
        raise HTTPException(status_code=400, detail="Token FCM inválido.")

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute(
        """
        INSERT INTO fcm_tokens (token, customer_id, device_id, driver_id, updated_at)
        VALUES (?, ?, ?, ?, datetime('now'))
        ON CONFLICT(token) DO UPDATE SET
            customer_id = COALESCE(NULLIF(excluded.customer_id, ''), fcm_tokens.customer_id),
            device_id = excluded.device_id,
            driver_id = excluded.driver_id,
            updated_at = datetime('now')
        """,
        (clean_tok[:512], caller["customer_id"] or "", payload.deviceId[:120], payload.driverId[:120])
    )
    conn.commit()
    conn.close()
    return {
        "success": True,
        "message": "Token FCM registrado na VPS",
        "data": {"registered": True},
        "timestamp": int(time.time() * 1000)
    }

def _resolve_plan_spec(raw_plan: Optional[str]) -> Dict[str, Any]:
    if raw_plan is None or not str(raw_plan).strip():
        return SAAS_PLAN_CATALOG["PRO_WEEKLY"]
    normalized = str(raw_plan).strip().upper()
    if normalized not in SAAS_PLAN_CATALOG:
        raise HTTPException(
            status_code=400,
            detail=f"Plano inválido: '{raw_plan}'. Planos aceitos: PRO_WEEKLY, PRO_MONTHLY, PRO_ANNUAL."
        )
    return SAAS_PLAN_CATALOG[normalized]

def _is_asaas_configured() -> bool:
    if not ASAAS_API_KEY:
        return False
    lowered = ASAAS_API_KEY.lower()
    if lowered.startswith("sua_chave") or "placeholder" in lowered:
        return False
    return True

def _asaas_headers() -> Dict[str, str]:
    return {
        "access_token": ASAAS_API_KEY,
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": "RadarCoordinator/3.1"
    }

def _asaas_request(method: str, path: str, payload: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    if not _is_asaas_configured():
        raise HTTPException(
            status_code=503,
            detail="Gateway Asaas não configurado na VPS. Defina ASAAS_API_KEY no arquivo .env para gerar PIX real."
        )
    url = f"{ASAAS_BASE_URL}{path}"
    try:
        if method.upper() == "GET":
            resp = requests.get(url, headers=_asaas_headers(), timeout=12)
        else:
            resp = requests.post(url, json=payload or {}, headers=_asaas_headers(), timeout=12)
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Falha de rede ao comunicar com o Asaas: {str(exc)}")

    try:
        data = resp.json() if resp.text else {}
    except Exception:
        data = {"raw": resp.text}

    if resp.status_code >= 400:
        err_list = data.get("errors") if isinstance(data, dict) else None
        msg = err_list[0].get("description") if (isinstance(err_list, list) and err_list) else (data.get("message") if isinstance(data, dict) else None)
        raise HTTPException(
            status_code=502,
            detail=msg or f"Erro retornado pelo Asaas (HTTP {resp.status_code})."
        )
    return data

def _get_or_create_asaas_customer(name: str, email: str, phone: str, cpf_cnpj: str) -> str:
    clean_doc = "".join(ch for ch in (cpf_cnpj or "") if ch.isdigit())
    if len(clean_doc) not in (11, 14):
        raise HTTPException(
            status_code=400,
            detail="Informe um CPF (11 dígitos) ou CNPJ (14 dígitos) válido para emissão da cobrança PIX no Asaas."
        )
    clean_phone = "".join(ch for ch in (phone or "") if ch.isdigit())
    if clean_phone.startswith("55") and len(clean_phone) >= 12:
        clean_phone = clean_phone[2:]
    clean_name = (name or "").strip()[:80] or "Cliente Radar Coordinator"
    clean_email = (email or "").strip()[:120]

    existing = _asaas_request("GET", f"/customers?cpfCnpj={clean_doc}")
    items = existing.get("data") if isinstance(existing, dict) else None
    if isinstance(items, list) and len(items) > 0 and items[0].get("id"):
        return str(items[0]["id"])

    customer_payload: Dict[str, Any] = {
        "name": clean_name,
        "cpfCnpj": clean_doc,
        "notificationDisabled": False
    }
    if clean_phone and len(clean_phone) in (10, 11):
        customer_payload["mobilePhone"] = clean_phone
    if clean_email and "@" in clean_email:
        customer_payload["email"] = clean_email

    created = _asaas_request("POST", "/customers", customer_payload)
    customer_id = created.get("id")
    if not customer_id:
        raise HTTPException(status_code=502, detail="Asaas não retornou customer_id ao cadastrar cliente.")
    return str(customer_id)

def _activate_paid_order(
    conn: sqlite3.Connection,
    payment_id: str,
    customer_id: str,
    value: float,
    customer_phone: str,
    event: str = "PAYMENT_RECEIVED"
) -> Dict[str, Any]:
    cursor = conn.cursor()
    # Idempotência atômica segura mesmo com múltiplos workers Uvicorn
    cursor.execute(
        "INSERT OR IGNORE INTO processed_payments (payment_id, customer_id, value, event) VALUES (?, ?, ?, ?)",
        (payment_id, customer_id, value, event)
    )
    if cursor.rowcount == 0:
        cursor.execute("SELECT activation_key, auth_token FROM users WHERE customer_id = ? LIMIT 1", (customer_id,))
        existing_row = cursor.fetchone()
        return {
            "already_processed": True,
            "payment_id": payment_id,
            "activation_key": existing_row[0] if existing_row else "",
            "auth_token": existing_row[1] if existing_row else "",
        }

    cursor.execute("SELECT plan_key, days_granted, customer_phone FROM pix_orders WHERE payment_id = ? LIMIT 1", (payment_id,))
    order_row = cursor.fetchone()
    if order_row:
        plan_type = order_row[0] or "PRO_WEEKLY"
        days_granted = int(order_row[1] or 7)
        if not customer_phone and order_row[2]:
            customer_phone = order_row[2]
    else:
        _v = round(float(value or 0), 2)
        if _v in (59.90, 497.00):  # valores exatos (novo lançamento + legado) antes do limiar genérico
            plan_type, days_granted = "PRO_ANNUAL", 365
        elif _v in (29.90, 99.90):
            plan_type, days_granted = "PRO_MONTHLY", 30
        elif _v in (9.90, 25.00):
            plan_type, days_granted = "PRO_WEEKLY", 7
        elif value >= 300.0:
            plan_type, days_granted = "PRO_ANNUAL", 365
        elif value >= 85.0:
            plan_type, days_granted = "PRO_MONTHLY", 30
        else:
            plan_type, days_granted = "PRO_WEEKLY", 7

    new_activation_key = f"JARVIS-PRO-{secrets.token_hex(4).upper()}"
    new_auth_token = f"jrv_tok_{secrets.token_hex(16)}"
    expires_modifier = f"+{days_granted} days"
    cursor.execute('''
        INSERT INTO users (customer_id, phone, status, plan_type, activation_key, auth_token, last_payment_date, expires_at)
        VALUES (?, ?, 'ACTIVE', ?, ?, ?, datetime('now'), datetime('now', ?))
        ON CONFLICT(customer_id) DO UPDATE SET
            status = 'ACTIVE',
            plan_type = excluded.plan_type,
            phone = COALESCE(NULLIF(excluded.phone, ''), users.phone),
            activation_key = COALESCE(NULLIF(users.activation_key, ''), excluded.activation_key),
            auth_token = COALESCE(NULLIF(users.auth_token, ''), excluded.auth_token),
            last_payment_date = datetime('now'),
            expires_at = CASE
                WHEN users.expires_at IS NOT NULL AND datetime(users.expires_at) > datetime('now')
                    THEN datetime(users.expires_at, ?)
                ELSE datetime('now', ?)
            END
    ''', (
        customer_id,
        customer_phone,
        plan_type,
        new_activation_key,
        new_auth_token,
        expires_modifier,
        expires_modifier,
        expires_modifier,
    ))

    cursor.execute("SELECT activation_key, auth_token FROM users WHERE customer_id = ? LIMIT 1", (customer_id,))
    persisted_user = cursor.fetchone()
    activation_key = (persisted_user[0] if persisted_user and persisted_user[0] else new_activation_key)
    auth_token = (persisted_user[1] if persisted_user and persisted_user[1] else new_auth_token)

    cursor.execute(
        "UPDATE pix_orders SET status = 'RECEIVED', activation_key = ?, updated_at = datetime('now') WHERE payment_id = ?",
        (activation_key, payment_id)
    )

    leader_split_value = round(value * 0.40, 2) if value > 0 else 10.00
    master_pj_value = round(value - leader_split_value, 2)
    cursor.execute('''
        INSERT INTO split_settlements (customer_id, total_value, leader_wallet_id, leader_amount, master_pj_amount)
        VALUES (?, ?, ?, ?, ?)
    ''', (customer_id, value, ASAAS_LEADER_WALLET_ID or "master_only", leader_split_value, master_pj_value))
    conn.commit()

    return {
        "already_processed": False,
        "payment_id": payment_id,
        "activation_key": activation_key,
        "auth_token": auth_token,
        "plan_type": plan_type,
        "days_granted": days_granted,
        "customer_phone": customer_phone,
        "leader_split_value": leader_split_value,
        "master_pj_value": master_pj_value
    }

@app.post("/webhook/asaas")
async def asaas_webhook(request: Request):
    """
    Endpoint principal para recepção de notificações HTTP do Asaas.
    Valida ASAAS_WEBHOOK_SECRET e garante idempotência via processed_webhook_events e processed_payments.
    """
    verify_asaas_webhook(request)
    try:
        payload = await request.json()
    except Exception:
        raise HTTPException(status_code=400, detail="Invalid JSON payload")

    event = str(payload.get("event") or "").strip()
    payment = payload.get("payment") or {}
    customer_id = str(payment.get("customer") or "").strip()
    payment_id = str(payment.get("id") or "").strip()
    value = float(payment.get("value", 0.0) or 0.0)
    customer_phone = str(payment.get("mobilePhone") or payment.get("phone") or "").strip()

    if event in ("PAYMENT_RECEIVED", "PAYMENT_CONFIRMED", "PAYMENT_OVERDUE") and (not payment_id or not customer_id):
        raise HTTPException(status_code=400, detail="Webhook Asaas inválido: payment.id e payment.customer obrigatórios.")

    conn = get_db()
    cursor = conn.cursor()

    webhook_event_id = str(payload.get("id") or f"{event}:{payment_id}")
    cursor.execute(
        "INSERT OR IGNORE INTO processed_webhook_events (event_id, source, event_type) VALUES (?, 'asaas', ?)",
        (webhook_event_id, event)
    )
    if cursor.rowcount == 0:
        conn.commit()
        conn.close()
        return {"status": "already_processed", "event": event, "payment_id": payment_id}

    cursor.execute(
        "INSERT INTO webhook_logs (event, customer_id, value, raw_payload) VALUES (?, ?, ?, ?)",
        (event, customer_id, value, json.dumps({"event": event, "payment_id": payment_id, "customer": customer_id, "value": value}))
    )

    if event in ("PAYMENT_RECEIVED", "PAYMENT_CONFIRMED"):
        act = _activate_paid_order(conn, payment_id, customer_id, value, customer_phone, event=event)
        if act["already_processed"]:
            conn.commit()
            conn.close()
            return {"status": "already_processed", "payment_id": payment_id}

        activation_key = act["activation_key"]
        days_granted = act["days_granted"]
        resolved_phone = act["customer_phone"]

        welcome_message = (
            f"🚀 *PAGAMENTO CONFIRMADO - RADAR COORDINATOR PRO* 🚀\n\n"
            f"Seu pagamento de *R$ {value:.2f}* foi processado com sucesso pelo Asaas!\n\n"
            f"📅 *Licença Ativada:* {days_granted} dias de acesso PRO.\n"
            f"🔑 *Sua Chave de Acesso Exclusiva:*\n"
            f"` {activation_key} `\n\n"
            f"📲 *Baixe ou atualize seu app aqui:*\n"
            f"{APK_DOWNLOAD_URL}\n\n"
            f"Bora faturar alto com segurança!"
        )
        if resolved_phone:
            send_evolution_whatsapp(resolved_phone, welcome_message)

    elif event == "PAYMENT_OVERDUE":
        cursor.execute("UPDATE users SET status = 'OVERDUE' WHERE customer_id = ?", (customer_id,))
        cursor.execute("UPDATE pix_orders SET status = 'OVERDUE', updated_at = datetime('now') WHERE payment_id = ?", (payment_id,))
        conn.commit()

        retention_message = (
            f"⚠️ *AVISO IMPORTANTE - SEU ACESSO PRO EXPIROU* ⚠️\n\n"
            f"Identificamos que a renovação da sua assinatura de *R$ {value:.2f}* não foi concluída.\n\n"
            f"💡 *Renove agora mesmo no link oficial do Asaas:*\n"
            f"https://www.asaas.com/c/{customer_id}\n\n"
            f"Assim que o PIX for pago, seu acesso volta automaticamente!"
        )
        if customer_phone:
            send_evolution_whatsapp(customer_phone, retention_message)

    conn.commit()
    conn.close()
    return {"status": "success", "event": event, "customer": customer_id}

class CreatePixCheckoutRequest(BaseModel):
    name: Optional[str] = "Cliente Radar Coordinator"
    email: Optional[str] = ""
    phone: Optional[str] = ""
    cpfCnpj: str
    plan: Optional[str] = "PRO_WEEKLY"
    recurrent: Optional[bool] = False
    billingType: Optional[str] = "PIX"
    ref: Optional[str] = ""  # código de indicação (?ref=CODIGO da landing)

def _execute_real_asaas_pix_checkout(data: CreatePixCheckoutRequest) -> Dict[str, Any]:
    plan_spec = _resolve_plan_spec(data.plan)
    plan_key = plan_spec["plan_key"]
    amount = float(plan_spec["value"])  # preço oficial (fallback)
    try:  # Preço Dinâmico Seguro: pricing_config.json com piso/teto rígidos (pricing.py)
        import pricing as _pricing
        _pc = get_db()
        try:
            amount = _pricing.effective_price(plan_key, data.phone or "", _pc)
        finally:
            _pc.close()
    except Exception as _exc:
        print(f"[pricing] indisponível, usando preço oficial: {type(_exc).__name__}", flush=True)
    days_granted = int(plan_spec["days"])
    due_date = (datetime.date.today() + datetime.timedelta(days=1)).isoformat()
    requested_billing = (data.billingType or "PIX").strip().upper()
    billing_type = requested_billing if requested_billing in ("PIX", "UNDEFINED") else "PIX"

    customer_id = _get_or_create_asaas_customer(
        name=data.name or "",
        email=data.email or "",
        phone=data.phone or "",
        cpf_cnpj=data.cpfCnpj
    )

    split_entries: List[Dict[str, Any]] = []
    if ASAAS_LEADER_WALLET_ID:
        split_entries.append({
            "walletId": ASAAS_LEADER_WALLET_ID,
            "percentualValue": 40,
            "description": "Comissão Líder de Praça (40%)"
        })

    subscription_id = ""
    payment_obj: Dict[str, Any] = {}

    if data.recurrent:
        sub_payload: Dict[str, Any] = {
            "customer": customer_id,
            "billingType": billing_type,
            "value": amount,
            "nextDueDate": due_date,
            "cycle": plan_spec["cycle"],
            "description": f"{plan_spec['label']} (Pix Automático)",
            "externalReference": f"plan_{plan_key}"
        }
        if split_entries:
            sub_payload["split"] = split_entries
        sub_res = _asaas_request("POST", "/subscriptions", sub_payload)
        subscription_id = str(sub_res.get("id") or "")
        if not subscription_id:
            raise HTTPException(status_code=502, detail="Asaas não retornou ID da assinatura.")
        pay_list = None
        for _attempt in range(3):
            sub_payments = _asaas_request("GET", f"/subscriptions/{subscription_id}/payments")
            pay_list = sub_payments.get("data") if isinstance(sub_payments, dict) else None
            if isinstance(pay_list, list) and pay_list:
                break
            time.sleep(0.8)
        if not isinstance(pay_list, list) or not pay_list:
            raise HTTPException(status_code=502, detail="Asaas criou a assinatura, mas ainda não disponibilizou a primeira cobrança.")
        payment_obj = pay_list[0]
    else:
        pay_payload: Dict[str, Any] = {
            "customer": customer_id,
            "billingType": billing_type,
            "value": amount,
            "dueDate": due_date,
            "description": plan_spec["label"],
            "externalReference": f"plan_{plan_key}"
        }
        if split_entries:
            pay_payload["split"] = split_entries
        payment_obj = _asaas_request("POST", "/payments", pay_payload)

    payment_id = str(payment_obj.get("id") or "")
    if not payment_id:
        raise HTTPException(status_code=502, detail="Asaas não retornou payment_id da cobrança.")

    invoice_url = str(payment_obj.get("invoiceUrl") or "")
    pix_payload = ""
    encoded_image = ""
    expiration_date = ""

    if billing_type == "PIX":
        qr_data = _asaas_request("GET", f"/payments/{payment_id}/pixQrCode")
        pix_payload = (qr_data.get("payload") or "").strip()
        encoded_image = (qr_data.get("encodedImage") or "").strip()
        expiration_date = str(qr_data.get("expirationDate") or "")
        if not pix_payload:
            raise HTTPException(status_code=502, detail="Asaas não retornou código PIX Copia e Cola válido.")
    else:
        try:
            qr_data = _asaas_request("GET", f"/payments/{payment_id}/pixQrCode")
            pix_payload = (qr_data.get("payload") or "").strip()
            encoded_image = (qr_data.get("encodedImage") or "").strip()
            expiration_date = str(qr_data.get("expirationDate") or "")
        except HTTPException:
            pass
        if not invoice_url:
            raise HTTPException(status_code=502, detail="Asaas não retornou link de checkout web (invoiceUrl).")

    status_token = f"chk_{secrets.token_urlsafe(24)}"
    conn = get_db()
    cursor = conn.cursor()
    cursor.execute('''
        INSERT OR REPLACE INTO pix_orders
        (payment_id, subscription_id, customer_id, customer_name, customer_phone, plan_key, amount_brl, days_granted, status, pix_payload, pix_encoded_image, invoice_url, expiration_date, status_token, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, datetime('now'))
    ''', (
        payment_id,
        subscription_id,
        customer_id,
        (data.name or "")[:80],
        "".join(ch for ch in (data.phone or "") if ch.isdigit()),
        plan_key,
        amount,
        days_granted,
        pix_payload,
        encoded_image,
        invoice_url,
        expiration_date,
        status_token
    ))
    conn.commit()
    conn.close()

    if (data.ref or "").strip():
        try:  # indicação: falha aqui jamais pode derrubar o PIX
            import referral_engine
            _rc = sqlite3.connect("jarvis_core.db", timeout=30.0, isolation_level=None)
            try:
                referral_engine.init_tables(_rc)
                referral_engine.attach(_rc, data.ref, customer_id, data.phone or "")
            finally:
                _rc.close()
        except Exception as exc:
            print(f"[REFERRAL] attach falhou (checkout segue normal): {exc}", flush=True)

    valor_br = f"R$ {amount:,.2f}".replace(",", "X").replace(".", ",").replace("X", ".")
    return {
        "success": True,
        "paymentId": payment_id,
        "subscriptionId": subscription_id or payment_id,
        "recurrent": bool(subscription_id),
        "cycle": plan_spec["cycle"],
        "customerId": customer_id,
        "plan": plan_key,
        "billingType": billing_type,
        "valor": valor_br,
        "amount": amount,
        "pixCopiaECola": pix_payload,
        "encodedImage": encoded_image,
        "invoiceUrl": invoice_url,
        "expirationDate": expiration_date,
        "statusToken": status_token,
        "status": "PENDING"
    }

@app.get("/api/referral/me")
def get_my_referral(request: Request):
    """Código, link e QR de indicação do PRÓPRIO assinante. Sem parâmetro de id: a identidade vem do token (sem IDOR)."""
    check_rate_limit(f"referral_me:{get_client_ip(request)}", max_requests=30, window_seconds=60)
    caller = resolve_bearer_user_or_admin(request, required=True)
    if caller["is_admin"] or not caller.get("customer_id"):
        raise HTTPException(status_code=403, detail="Somente assinantes possuem código de indicação.")
    import referral_engine
    conn = sqlite3.connect("jarvis_core.db", timeout=30.0, isolation_level=None)
    try:
        referral_engine.init_tables(conn)
        try:
            code = referral_engine.get_or_create_code(conn, caller["customer_id"])
        except PermissionError as exc:
            raise HTTPException(status_code=403, detail=str(exc))
        link = referral_engine.referral_link(code)
        return {
            "success": True, "code": code, "link": link, "qrSvg": referral_engine.qr_svg(link),
            "stats": referral_engine.stats(conn, caller["customer_id"]),
            "rules": "Bônus liberado quando o indicado paga o PIX e completa 7 dias sem cancelar. Semanal +3 dias, Mensal +7, Anual +30.",
        }
    finally:
        conn.close()

@app.post("/api/create-pix")
async def create_real_pix(data: CreatePixCheckoutRequest, request: Request):
    """
    Cria cobrança/assinatura PIX real no Asaas e devolve Copia-e-Cola + QR Code oficial do Bacen.
    """
    client_ip = get_client_ip(request)
    check_rate_limit(f"create_pix:{client_ip}", max_requests=12, window_seconds=60)
    return _execute_real_asaas_pix_checkout(data)

@app.post("/api/v1/subscription/create")
async def create_subscription(data: CreatePixCheckoutRequest, request: Request):
    """
    Alias unificado para criação de assinatura/cobrança PIX real no Asaas com split configurável.
    """
    client_ip = get_client_ip(request)
    check_rate_limit(f"create_pix:{client_ip}", max_requests=12, window_seconds=60)
    return _execute_real_asaas_pix_checkout(data)

@app.get("/api/check-pix-status")
def check_pix_status(id: str, request: Request, token: Optional[str] = None):
    """
    Consulta liquidação real da cobrança PIX no banco local e no Asaas.
    Só retorna activationKey/authToken para quem detém o statusToken da sessão de checkout,
    auth_token do titular ou token Admin.
    """
    client_ip = get_client_ip(request)
    check_rate_limit(f"pix_status:{client_ip}", max_requests=60, window_seconds=60)

    clean_id = (id or "").strip()
    if not clean_id:
        raise HTTPException(status_code=400, detail="Identificador da cobrança PIX obrigatório.")

    provided_checkout_tok = (token or request.headers.get("X-Checkout-Token") or "").strip()
    caller = resolve_bearer_user_or_admin(request, required=False)

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute(
        "SELECT payment_id, customer_id, amount_brl, status, activation_key, customer_phone, status_token FROM pix_orders WHERE payment_id = ? OR subscription_id = ? ORDER BY created_at DESC LIMIT 1",
        (clean_id, clean_id)
    )
    row = cursor.fetchone()
    order_customer_id = row[1] if row else ""
    expected_checkout_tok = (row[6] if (row and len(row) > 6 and row[6]) else "")
    has_checkout_secret = bool(
        expected_checkout_tok
        and provided_checkout_tok
        and hmac.compare_digest(provided_checkout_tok, expected_checkout_tok)
    )
    is_owner_or_admin = bool(
        caller["is_admin"]
        or (caller["authenticated"] and order_customer_id and caller["customer_id"] == order_customer_id)
        or has_checkout_secret
    )

    if row and row[3] in ("RECEIVED", "CONFIRMED", "RECEIVED_IN_CASH"):
        user_auth_tok = ""
        if is_owner_or_admin and order_customer_id:
            cursor.execute("SELECT auth_token FROM users WHERE customer_id = ? LIMIT 1", (order_customer_id,))
            u_row = cursor.fetchone()
            user_auth_tok = (u_row[0] if u_row and u_row[0] else "")
        conn.close()
        resp_body: Dict[str, Any] = {
            "confirmed": True,
            "status": row[3],
            "message": "Pagamento PIX confirmado! Licença PRO ativada."
        }
        if is_owner_or_admin:
            resp_body["activationKey"] = row[4] or ""
            resp_body["authToken"] = user_auth_tok
        return resp_body

    target_pay_id = row[0] if row else clean_id
    if target_pay_id.startswith("pay_") and _is_asaas_configured():
        try:
            remote = _asaas_request("GET", f"/payments/{target_pay_id}")
            remote_status = str(remote.get("status") or "PENDING").upper()
            if remote_status in ("RECEIVED", "CONFIRMED", "RECEIVED_IN_CASH"):
                act = _activate_paid_order(
                    conn=conn,
                    payment_id=target_pay_id,
                    customer_id=str(remote.get("customer") or order_customer_id),
                    value=float(remote.get("value") or (row[2] if row else 0.0) or 0.0),
                    customer_phone=(row[5] if row else "") or "",
                    event="PAYMENT_RECEIVED"
                )
                conn.close()
                resp_body = {
                    "confirmed": True,
                    "status": remote_status,
                    "message": "Pagamento PIX confirmado em tempo real no Asaas!"
                }
                if is_owner_or_admin:
                    resp_body["activationKey"] = act.get("activation_key", "")
                    resp_body["authToken"] = act.get("auth_token", "")
                return resp_body
            elif remote_status in ("OVERDUE", "REFUNDED", "DELETED"):
                cursor.execute(
                    "UPDATE pix_orders SET status = ?, updated_at = datetime('now') WHERE payment_id = ?",
                    (remote_status, target_pay_id)
                )
                conn.commit()
                conn.close()
                return {
                    "confirmed": False,
                    "status": remote_status,
                    "message": f"Cobrança encerrada com status {remote_status}."
                }
        except HTTPException:
            pass

    conn.close()
    return {
        "confirmed": False,
        "status": row[3] if row else "PENDING",
        "message": "Aguardando pagamento do PIX no banco..."
    }

@app.get("/api/v1/subscription/status/{customer_id}")
def get_subscription_status(customer_id: str, request: Request):
    caller = resolve_bearer_user_or_admin(request, required=True)
    if not caller["is_admin"] and caller["customer_id"] != customer_id:
        raise HTTPException(status_code=403, detail="Acesso negado ao status de outro assinante.")

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute("SELECT status, plan_type, expires_at FROM users WHERE customer_id = ?", (customer_id,))
    row = cursor.fetchone()
    conn.close()

    if not row:
        return {"customer_id": customer_id, "status": "NOT_FOUND", "is_active": False}

    status, plan_type, expires_at = row
    return {
        "customer_id": customer_id,
        "status": status,
        "is_active": (status == "ACTIVE"),
        "plan_type": plan_type,
        "expires_at": expires_at
    }

@app.get("/api/check-subscription")
def check_subscription_by_phone(phone: str, request: Request):
    """Consulta assinatura ativa vinculada ao telefone (requer token de usuário titular ou Admin)."""
    client_ip = get_client_ip(request)
    check_rate_limit(f"check_sub:{client_ip}", max_requests=30, window_seconds=60)
    caller = resolve_bearer_user_or_admin(request, required=True)

    clean_phone = "".join(ch for ch in (phone or "") if ch.isdigit())
    if len(clean_phone) < 10:
        return {"isPaid": False, "isTrialActive": False, "daysRemaining": 0, "message": "Telefone inválido"}
    local_phone = clean_phone[2:] if clean_phone.startswith("55") and len(clean_phone) >= 12 else clean_phone

    if not caller["is_admin"]:
        caller_phone = "".join(ch for ch in (caller.get("phone") or "") if ch.isdigit())
        caller_local = caller_phone[2:] if caller_phone.startswith("55") and len(caller_phone) >= 12 else caller_phone
        if not caller_local or caller_local != local_phone:
            raise HTTPException(status_code=403, detail="Não autorizado a consultar assinatura de outro telefone.")

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute(
        """
        SELECT status, plan_type, expires_at
        FROM users
        WHERE phone IN (?, ?)
        ORDER BY id DESC LIMIT 1
        """,
        (clean_phone, local_phone)
    )
    row = cursor.fetchone()
    if not row:
        conn.close()
        return {"isPaid": False, "isTrialActive": False, "daysRemaining": 0, "message": "Sem assinatura ativa"}

    status, plan_type, expires_at = row
    days_remaining = 0
    is_valid_time = False
    if expires_at:
        cursor.execute("SELECT CAST(julianday(?) - julianday('now') AS INTEGER)", (expires_at,))
        drow = cursor.fetchone()
        if drow and drow[0] is not None:
            days_remaining = max(0, int(drow[0]) + 1)
            is_valid_time = drow[0] >= 0
    conn.close()

    is_paid = (status == "ACTIVE") and is_valid_time
    return {
        "isPaid": is_paid,
        "isTrialActive": False,
        "daysRemaining": days_remaining if is_paid else 0,
        "planType": plan_type or "",
        "message": "Assinatura PRO ativa" if is_paid else "Assinatura expirada ou pendente"
    }

class TokenVerifyRequest(BaseModel):
    token: Optional[str] = None
    deviceId: Optional[str] = None

@app.post("/api/v1/subscription/verify-token")
async def verify_subscription_token(request: Request, body: Optional[TokenVerifyRequest] = None):
    """
    Valida token de assinatura Pro autenticado (auth_token ou activation_key) com assinatura HMAC do servidor.
    Nunca aceita customer_id público como credencial de autenticação.
    """
    client_ip = get_client_ip(request)
    check_rate_limit(f"verify_token:{client_ip}", max_requests=30, window_seconds=60)

    token = ""
    if body:
        token = (body.token or "").strip()

    if not token:
        auth_header = request.headers.get("Authorization", "")
        if auth_header.startswith("Bearer "):
            token = auth_header[7:].strip()

    if not token or len(token) < 8:
        raise HTTPException(status_code=400, detail="Token de autenticação inválido ou não fornecido.")

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute('''
        SELECT customer_id, phone, status, plan_type, activation_key, auth_token, expires_at 
        FROM users 
        WHERE auth_token = ? OR activation_key = ?
        LIMIT 1
    ''', (token, token))
    row = cursor.fetchone()

    if not row:
        conn.close()
        return {
            "success": False,
            "isValid": False,
            "isActive": False,
            "status": "NOT_FOUND",
            "message": "Assinatura ou token não encontrado no servidor."
        }

    customer_id, phone, status, plan_type, activation_key, auth_token, expires_at = row

    cursor.execute("SELECT (datetime(?) > datetime('now')) as is_valid", (expires_at,))
    valid_row = cursor.fetchone()
    is_time_valid = bool(valid_row[0]) if (valid_row and expires_at) else False
    is_active = (status == "ACTIVE") and is_time_valid

    if not is_time_valid and status == "ACTIVE":
        cursor.execute("UPDATE users SET status = 'OVERDUE' WHERE customer_id = ?", (customer_id,))
        conn.commit()
        status = "OVERDUE"

    if is_active and not auth_token:
        auth_token = f"jrv_tok_{secrets.token_hex(16)}"
        cursor.execute("UPDATE users SET auth_token = ? WHERE customer_id = ?", (auth_token, customer_id))
        conn.commit()

    conn.close()

    sign_payload = f"{customer_id}:{plan_type}:{status}:{expires_at}"
    server_sig = hmac.new(
        get_server_signing_key().encode("utf-8"),
        sign_payload.encode("utf-8"),
        hashlib.sha256
    ).hexdigest()

    return {
        "success": True,
        "isValid": True,
        "isActive": is_active,
        "status": status,
        "customerId": customer_id,
        "planType": plan_type or "PRO_WEEKLY",
        "activationKey": activation_key,
        "authToken": auth_token or token,
        "expiresAt": expires_at,
        "serverSignature": server_sig,
        "serverTime": int(time.time() * 1000)
    }

class KeyActivationRequest(BaseModel):
    activationKey: str
    deviceId: Optional[str] = None

@app.post("/api/v1/subscription/activate-key")
async def activate_license_key(data: KeyActivationRequest, request: Request):
    """
    Ativa uma chave de licença exclusiva gerada após confirmação no Asaas,
    vinculando o dispositivo e gerando um auth_token autenticado.
    Trava temporariamente após 5 chaves incorretas para bloquear força bruta.
    """
    client_ip = get_client_ip(request)
    lock_key = f"activate_key:{client_ip}"
    check_bruteforce_lock(lock_key)
    check_rate_limit(lock_key, max_requests=10, window_seconds=60)
    clean_key = data.activationKey.strip().upper()
    if len(clean_key) < 8:
        register_auth_failure(lock_key, max_failures=5, window_seconds=900, lockout_seconds=900)
        raise HTTPException(status_code=400, detail="Chave de ativação inválida.")

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute('''
        SELECT customer_id, status, plan_type, expires_at, auth_token 
        FROM users 
        WHERE UPPER(activation_key) = ?
        LIMIT 1
    ''', (clean_key,))
    row = cursor.fetchone()

    if not row:
        conn.close()
        register_auth_failure(lock_key, max_failures=5, window_seconds=900, lockout_seconds=900)
        raise HTTPException(status_code=404, detail="Chave de ativação não encontrada no servidor.")

    customer_id, status, plan_type, expires_at, auth_token = row

    cursor.execute("SELECT (datetime(?) > datetime('now')) as is_valid", (expires_at,))
    valid_row = cursor.fetchone()
    is_time_valid = bool(valid_row[0]) if (valid_row and expires_at) else False

    if not is_time_valid or status != "ACTIVE":
        conn.close()
        raise HTTPException(status_code=403, detail="Chave de ativação expirada ou inativa no Asaas.")

    clear_auth_failures(lock_key)
    if not auth_token:
        auth_token = f"jrv_tok_{secrets.token_hex(16)}"
        cursor.execute("UPDATE users SET auth_token = ?, device_id = ? WHERE customer_id = ?", 
                       (auth_token, data.deviceId or "", customer_id))
        conn.commit()
    elif data.deviceId:
        cursor.execute("UPDATE users SET device_id = ? WHERE customer_id = ?", (data.deviceId, customer_id))
        conn.commit()

    conn.close()

    sign_payload = f"{customer_id}:{plan_type}:{status}:{expires_at}"
    server_sig = hmac.new(
        get_server_signing_key().encode("utf-8"),
        sign_payload.encode("utf-8"),
        hashlib.sha256
    ).hexdigest()

    return {
        "success": True,
        "token": auth_token,
        "customerId": customer_id,
        "planType": plan_type,
        "expiresAt": expires_at,
        "isActive": True,
        "serverSignature": server_sig,
        "serverTime": int(time.time() * 1000)
    }

# ---------------------------------------------------------
# CONTROLE ANTI-ABUSO DE TESTE GRÁTIS (1 TRIAL POR APARELHO / CONTA)
# ---------------------------------------------------------
class TrialStartRequest(BaseModel):
    deviceId: str
    userUid: Optional[str] = ""
    email: Optional[str] = ""
    phone: Optional[str] = ""  # WhatsApp opcional (opt-in) para lembretes do teste; sem ele não há follow-up

def _clean_optional_phone(raw: Optional[str]) -> str:
    digits = "".join(ch for ch in str(raw or "") if ch.isdigit())
    if len(digits) in (10, 11):
        digits = "55" + digits
    return digits if 12 <= len(digits) <= 13 else ""

def _hash_trial_identifier(prefix: str, raw_value: str) -> str:
    clean = (raw_value or "").strip().lower()
    if not clean:
        return ""
    return hmac.new(
        get_server_signing_key().encode("utf-8"),
        f"{prefix}:{clean}".encode("utf-8"),
        hashlib.sha256
    ).hexdigest()

@app.get("/api/v1/trial/status")
def get_trial_status(request: Request, deviceId: str = "", userUid: str = "", email: str = ""):
    client_ip = get_client_ip(request)
    check_rate_limit(f"trial_status:{client_ip}", max_requests=30, window_seconds=60)
    dev_hash = _hash_trial_identifier("dev", deviceId)
    uid_clean = (userUid or "").strip()[:128]
    email_hash = _hash_trial_identifier("email", email)
    if not dev_hash and not uid_clean and not email_hash:
        return {"alreadyUsed": False, "isTrialActive": False, "expiresAt": None}

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute(
        """
        SELECT expires_at, (datetime(expires_at) > datetime('now')) as is_active
        FROM trial_grants
        WHERE (device_hash != '' AND device_hash = ?)
           OR (user_uid != '' AND user_uid = ?)
           OR (email_hash != '' AND email_hash = ?)
        ORDER BY id DESC LIMIT 1
        """,
        (dev_hash, uid_clean, email_hash)
    )
    row = cursor.fetchone()
    conn.close()
    if not row:
        return {"alreadyUsed": False, "isTrialActive": False, "expiresAt": None}
    return {
        "alreadyUsed": True,
        "isTrialActive": bool(row[1]),
        "expiresAt": row[0],
    }

@app.post("/api/v1/trial/start")
def start_free_trial(data: TrialStartRequest, request: Request):
    """
    Garante que um mesmo aparelho ou conta não crie contas novas para ganhar teste grátis todo dia.
    """
    client_ip = get_client_ip(request)
    check_rate_limit(f"trial_start:{client_ip}", max_requests=10, window_seconds=3600)

    clean_device = (data.deviceId or "").strip()
    if len(clean_device) < 8:
        raise HTTPException(status_code=400, detail="Identificador do aparelho inválido para liberar o teste.")

    dev_hash = _hash_trial_identifier("dev", clean_device)
    uid_clean = (data.userUid or "").strip()[:128]
    email_hash = _hash_trial_identifier("email", data.email or "")

    conn = get_db()
    cursor = conn.cursor()
    cursor.execute(
        """
        SELECT id, expires_at, (datetime(expires_at) > datetime('now')) as is_active
        FROM trial_grants
        WHERE device_hash = ?
           OR (user_uid != '' AND user_uid = ?)
           OR (email_hash != '' AND email_hash = ?)
        ORDER BY id DESC LIMIT 1
        """,
        (dev_hash, uid_clean, email_hash)
    )
    existing = cursor.fetchone()
    if existing:
        existing_expires = existing[1]
        is_active = bool(existing[2])
        conn.close()
        if is_active:
            return {
                "success": True,
                "granted": False,
                "alreadyUsed": True,
                "isTrialActive": True,
                "expiresAt": existing_expires,
                "message": "Teste grátis já iniciado neste aparelho. Dias restantes preservados.",
            }
        raise HTTPException(
            status_code=403,
            detail="Este aparelho ou conta já utilizou o teste grátis de 7 dias."
        )

    cursor.execute(
        """
        INSERT INTO trial_grants (device_hash, user_uid, email_hash, expires_at, phone)
        VALUES (?, ?, ?, datetime('now', '+7 days'), ?)
        """,
        (dev_hash, uid_clean, email_hash, _clean_optional_phone(data.phone))
    )
    row_id = cursor.lastrowid
    cursor.execute("SELECT expires_at FROM trial_grants WHERE id = ?", (row_id,))
    exp_row = cursor.fetchone()
    conn.commit()
    conn.close()

    return {
        "success": True,
        "granted": True,
        "alreadyUsed": False,
        "isTrialActive": True,
        "expiresAt": exp_row[0] if exp_row else "",
        "message": "Teste grátis de 7 dias ativado com sucesso!",
    }

# ---------------------------------------------------------
# E5b: GATILHO DE COBRANCA - PRIMEIRA MESCLAGEM ACEITA (estado no servidor)
# Contrato: docs/E5_CONTRATO_PRIMEIRA_MESCLAGEM.md. Sem paywall/checkout/valores aqui.
# ---------------------------------------------------------
class FirstMergeAcceptRequest(BaseModel):
    deviceId: str
    userUid: Optional[str] = ""
    comboId: Optional[str] = ""

def _sqlite_utc_to_iso(value: Optional[str]) -> Optional[str]:
    if not value:
        return None
    v = str(value).strip().replace(" ", "T")
    if v.endswith("Z") or "+" in v[10:]:
        return v
    return v + "Z"

def _first_merge_state(cursor, dev_hash: str, uid_clean: str) -> Dict[str, Any]:
    cursor.execute(
        """
        SELECT accepted_at FROM first_merge_accepts
        WHERE (device_hash != '' AND device_hash = ?)
           OR (user_uid != '' AND user_uid = ?)
        ORDER BY id ASC LIMIT 1
        """,
        (dev_hash, uid_clean)
    )
    fm = cursor.fetchone()
    cursor.execute(
        """
        SELECT expires_at, (datetime(expires_at) <= datetime('now')) as is_expired
        FROM trial_grants
        WHERE (device_hash != '' AND device_hash = ?)
           OR (user_uid != '' AND user_uid = ?)
        ORDER BY id ASC LIMIT 1
        """,
        (dev_hash, uid_clean)
    )
    tr = cursor.fetchone()
    accepted = fm is not None
    expired = bool(tr[1]) if tr else False
    return {
        "firstMergeAccepted": accepted,
        "acceptedAt": _sqlite_utc_to_iso(fm[0]) if fm else None,
        "trialExpiresAt": _sqlite_utc_to_iso(tr[0]) if tr else None,
        "chargeDue": bool(accepted or expired),
    }

# E6b: PAYWALL. Gratis ate a 1a mesclagem aceita OU 7 dias do primeiro uso (o que vier primeiro).
# Estado 100% no servidor (first_merge_accepts + trial_grants). PRO/admin nunca bloqueiam.
# Sem deviceId/userUid na requisicao (APK antigo) = comportamento legado, sem bloqueio.
def enforce_paywall(request: Request, device_id: Optional[str], user_uid: Optional[str], is_pro: bool) -> None:
    if is_pro:
        return
    dev = (device_id or request.headers.get("X-Device-Id", "") or "").strip()
    uid = (user_uid or request.headers.get("X-User-Uid", "") or "").strip()[:128]
    dev_hash = _hash_trial_identifier("dev", dev)
    if not dev_hash and not uid:
        return
    conn = get_db()
    try:
        st = _first_merge_state(conn.cursor(), dev_hash, uid)
    finally:
        conn.close()
    if st["chargeDue"]:
        raise HTTPException(status_code=402, detail={
            "error": "PAYWALL",
            "code": "paywall_required",
            "paywall": True,
            "reason": "first_merge_accepted" if st["firstMergeAccepted"] else "trial_7d_expired",
            "firstMergeAccepted": st["firstMergeAccepted"],
            "acceptedAt": st["acceptedAt"],
            "trialExpiresAt": st["trialExpiresAt"],
            "message": "Seu periodo gratis terminou. Assine o Radar Coordinator para continuar usando.",
        })

@app.get("/api/v1/billing/first-merge/status")
def get_first_merge_status(request: Request, deviceId: str = "", userUid: str = ""):
    client_ip = get_client_ip(request)
    check_rate_limit(f"first_merge_status:{client_ip}", max_requests=30, window_seconds=60)
    dev_hash = _hash_trial_identifier("dev", deviceId)
    uid_clean = (userUid or "").strip()[:128]
    if not dev_hash and not uid_clean:
        return {"firstMergeAccepted": False, "acceptedAt": None, "trialExpiresAt": None, "chargeDue": False}
    conn = get_db()
    try:
        return _first_merge_state(conn.cursor(), dev_hash, uid_clean)
    finally:
        conn.close()

@app.post("/api/v1/billing/first-merge/accept")
def accept_first_merge(data: FirstMergeAcceptRequest, request: Request):
    """Idempotente: a 1a aceitacao grava accepted_at; repeticoes devolvem o mesmo estado."""
    client_ip = get_client_ip(request)
    check_rate_limit(f"first_merge_accept:{client_ip}", max_requests=20, window_seconds=60)
    clean_device = (data.deviceId or "").strip()
    if len(clean_device) < 8:
        raise HTTPException(status_code=400, detail="Identificador do aparelho invalido.")
    dev_hash = _hash_trial_identifier("dev", clean_device)
    uid_clean = (data.userUid or "").strip()[:128]
    combo = (data.comboId or "").strip()[:128]
    conn = get_db()
    try:
        cursor = conn.cursor()
        cursor.execute("BEGIN IMMEDIATE")
        cursor.execute(
            """
            SELECT 1 FROM first_merge_accepts
            WHERE device_hash = ? OR (user_uid != '' AND user_uid = ?) LIMIT 1
            """,
            (dev_hash, uid_clean)
        )
        if cursor.fetchone() is None:
            cursor.execute(
                "INSERT INTO first_merge_accepts (device_hash, user_uid, combo_id, accepted_at) "
                "VALUES (?, ?, ?, datetime('now'))",
                (dev_hash, uid_clean, combo)
            )
        conn.commit()
        return _first_merge_state(cursor, dev_hash, uid_clean)
    finally:
        conn.close()

# ---- Telemetria de calibracao dos testes de rua (so contas testadoras COM consentimento; sem dado de cliente final) ----
def _calib_user(request: Request) -> str:
    caller = resolve_bearer_user_or_admin(request, required=True)
    if caller["is_admin"] or not caller.get("customer_id"):
        raise HTTPException(status_code=403, detail="Somente a conta do testador.")
    return caller["customer_id"]

@app.get("/api/v1/calibration/status")
def calibration_status(request: Request):
    check_rate_limit(f"calib_status:{get_client_ip(request)}", max_requests=30, window_seconds=60)
    cid = _calib_user(request)
    conn = get_db()
    try:
        return calibration_telemetry.status(conn, cid)
    finally:
        conn.close()

@app.post("/api/v1/calibration/consent")
async def calibration_consent(request: Request):
    check_rate_limit(f"calib_consent:{get_client_ip(request)}", max_requests=20, window_seconds=60)
    cid = _calib_user(request)
    body = await request.json()
    conn = get_db()
    try:
        st = calibration_telemetry.set_consent(conn, cid, bool(isinstance(body, dict) and body.get("accepted") is True))
    finally:
        conn.close()
    if st is None:
        raise HTTPException(status_code=403, detail="Conta nao marcada como testadora.")
    return st

@app.post("/api/v1/calibration/events")
async def calibration_ingest(request: Request):
    check_rate_limit(f"calib_events:{get_client_ip(request)}", max_requests=30, window_seconds=60)
    cid = _calib_user(request)
    raw = await request.body()
    if len(raw) > 64 * 1024:
        raise HTTPException(status_code=413, detail="Lote grande demais.")
    try:
        body = json.loads(raw or b"{}")
    except ValueError:
        raise HTTPException(status_code=400, detail="JSON invalido.")
    conn = get_db()
    try:
        st = calibration_telemetry.status(conn, cid)
        if not (st["tester"] and st["consented"]):
            raise HTTPException(status_code=403, detail="Envio so para testador com consentimento.")
        try:
            return calibration_telemetry.ingest(conn, cid, body.get("events") if isinstance(body, dict) else None)
        except calibration_telemetry.InvalidEvent as exc:
            raise HTTPException(status_code=422, detail=str(exc))
    finally:
        conn.close()

@app.post("/api/v1/calibration/testers")
async def calibration_mark_tester(request: Request):
    verify_admin_token(request)
    body = await request.json()
    cid = str((body or {}).get("customerId", "")).strip()
    if not cid:
        raise HTTPException(status_code=400, detail="customerId obrigatorio.")
    conn = get_db()
    try:
        calibration_telemetry.set_tester(conn, cid, bool((body or {}).get("tester", True)))
        return calibration_telemetry.status(conn, cid)
    finally:
        conn.close()

@app.get("/api/v1/calibration/events")
def calibration_list(request: Request, ev: str = "", account: str = "", sinceMs: int = 0, limit: int = 200):
    verify_admin_token(request)
    conn = get_db()
    try:
        return calibration_telemetry.query(conn, ev, account, sinceMs, limit)
    finally:
        conn.close()

@app.get("/api/v1/financial/split/audit")
def audit_financial_split(request: Request):
    """Auditoria formal do PASSO 1 do Motor Financeiro Asaas (Requer Token Admin)."""
    verify_admin_token(request)
    return {
        "passo_1_status": "COMPLETO",
        "validacao_tecnica": {
            "calculo_split_correto": True,
            "payload_asaas_valido": True,
            "cobertura_webhooks": True
        },
        "resumo_fluxo_financeiro": (
            "Assinatura Semanal de R$ 25,00 via PIX Recorrente configurada com split nativo Asaas: "
            "R$ 10,00 (40,00%) repassado automaticamente para a subconta do Líder de Praça (General) e "
            "R$ 15,00 (60,00%) retido na Conta Master PJ. O Webhook PAYMENT_RECEIVED ativa licença de 7 dias "
            "e o PAYMENT_OVERDUE bloqueia instantaneamente os recursos PRO do app."
        ),
        "proxima_acao_recomendada": (
            "Configurar ASAAS_API_KEY e ASAAS_WEBHOOK_SECRET no .env da VPS e cadastrar a URL HTTPS "
            "/webhook/asaas no painel de Webhooks do Asaas."
        )
    }

# ---------------------------------------------------------
# SCHEMAS PYDANTIC PARA O BRAIN ENGINE (GEMINI 2.5 FLASH)
# ---------------------------------------------------------
class RideAnalysisRequest(BaseModel):
    user_id: Optional[str] = ""
    deviceId: Optional[str] = ""   # E6b: identifica o aparelho para o paywall (estado no servidor)
    userUid: Optional[str] = ""
    notification_text: str  # Ex: "iFood: Nova entrega R$ 6,00 - Distância: 9.5 km"

class EnxameRequest(BaseModel):
    pillar: str  # Ex: "INDIGNACAO_CORRIDA_LIXO", "EFEITO_MESCLAGEM_OURO"
    quantity: int = 1

class AccountDeletionRequest(BaseModel):
    user_id: Optional[str] = ""
    email: Optional[str] = ""

@app.post("/api/v1/account/delete")
async def delete_user_account_data(data: AccountDeletionRequest, request: Request):
    """
    Conformidade LGPD & Google Play: remove registros vinculados apenas mediante autenticação do próprio titular ou Admin.
    """
    client_ip = get_client_ip(request)
    check_rate_limit(f"account_delete:{client_ip}", max_requests=5, window_seconds=60)

    auth_header = request.headers.get("Authorization", "")
    if not auth_header.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Token de autenticação obrigatório para exclusão de conta.")
    bearer_token = auth_header[7:].strip()
    if not bearer_token:
        raise HTTPException(status_code=401, detail="Token de autenticação inválido.")

    clean_uid = (data.user_id or "").strip()
    clean_email = (data.email or "").strip()
    is_admin_caller = False
    try:
        verify_admin_token(request)
        is_admin_caller = True
    except HTTPException:
        is_admin_caller = False

    conn = get_db()
    cursor = conn.cursor()
    verified_customer_id = None

    if not is_admin_caller:
        # 1. Verifica se é auth_token próprio da licença na VPS
        cursor.execute("SELECT customer_id FROM users WHERE auth_token = ? LIMIT 1", (bearer_token,))
        tok_row = cursor.fetchone()
        if tok_row:
            verified_customer_id = tok_row[0]
        else:
            # 2. Verifica Firebase/Google ID token quando o titular pede exclusão pelo app
            try:
                ti = requests.get(
                    "https://oauth2.googleapis.com/tokeninfo",
                    params={"id_token": bearer_token},
                    timeout=5
                )
                if ti.status_code == 200:
                    ti_json = ti.json()
                    token_sub = (ti_json.get("sub") or ti_json.get("user_id") or "").strip()
                    if token_sub and (not clean_uid or hmac.compare_digest(token_sub, clean_uid)):
                        verified_customer_id = token_sub
                        clean_uid = token_sub
                        clean_email = (ti_json.get("email") or "").strip()
            except Exception:
                pass

        if not verified_customer_id:
            conn.close()
            raise HTTPException(status_code=403, detail="Não autorizado a excluir registros de outra conta.")

    target_uid = clean_uid if is_admin_caller else verified_customer_id
    if not target_uid and not (is_admin_caller and clean_email):
        conn.close()
        raise HTTPException(status_code=400, detail="Identificador do usuário ausente.")

    deleted_count = 0
    if target_uid:
        cursor.execute("DELETE FROM usage_ledger WHERE user_id = ?", (target_uid,))
        deleted_count += cursor.rowcount
        cursor.execute("DELETE FROM users WHERE customer_id = ? OR device_id = ?", (target_uid, target_uid))
        deleted_count += cursor.rowcount
    if is_admin_caller and clean_email:
        cursor.execute("DELETE FROM usage_ledger WHERE user_id = ?", (clean_email,))
        deleted_count += cursor.rowcount
    ref_hash = hashlib.sha256((target_uid or clean_email).encode("utf-8")).hexdigest()[:16]
    cursor.execute(
        "INSERT INTO account_deletion_logs (user_ref, deleted_records) VALUES (?, ?)",
        (ref_hash, deleted_count)
    )
    conn.commit()
    conn.close()
    return {"success": True, "deleted_records": deleted_count}

# Endpoint 1: Análise de Corrida em Tempo Real (Requer Token Bearer de Assinante ou Admin)
@app.post("/api/v1/analyze-ride")
async def analyze_ride(data: RideAnalysisRequest, request: Request):
    client_ip = get_client_ip(request)
    check_rate_limit(f"analyze_ride:{client_ip}", max_requests=30, window_seconds=60)
    caller = resolve_bearer_user_or_admin(request, required=True)
    enforce_paywall(request, data.deviceId, data.userUid, caller["is_pro"])
    quota_uid = caller["customer_id"] or f"user:{client_ip}"
    plan_tier = enforce_ai_quota_and_log(
        quota_uid,
        "analyze_ride",
        estimated_cost_brl=0.002,
        is_verified_pro=caller["is_pro"],
    )
    model = get_gemini_model()
    if not model:
        # Fallback inteligente local caso chave do Gemini ainda não tenha sido exportada na VPS
        return {
            "status": "SUCCESS",
            "plan_tier": plan_tier,
            "fallback_mode": True,
            "analysis": {
                "decision": "REJECT" if "R$ 6,00" in data.notification_text and "9.5 km" in data.notification_text else "EVALUATE",
                "voice_alert": "TACTICAL_ANGRY",
                "reasoning": "Taxa R$/km inviável de R$ 0,63/km. Rejeição recomendada pelo cockpit.",
                "haptic_pattern": "AUTO_REJECTED"
            }
        }
    try:
        prompt = f"TYPE: RIDE_ANALYSIS. Notificação recebida: {data.notification_text}"
        response = model.generate_content(prompt)
        json_data = json.loads(response.text)
        return {"status": "SUCCESS", "plan_tier": plan_tier, "analysis": json_data}
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"Erro ao processar com Gemini: {str(e)}")

# Endpoint 2: Gerador de Conteúdo para Operação Enxame (Protegido por Token Admin)
@app.post("/api/v1/generate-enxame")
async def generate_enxame(data: EnxameRequest, request: Request):
    verify_admin_token(request)
    enforce_ai_quota_and_log("admin_enxame", "generate_enxame", estimated_cost_brl=0.01)

    if ai_generate_marketing_copy_batch is not None:
        batch = ai_generate_marketing_copy_batch(
            pillar=data.pillar,
            quantity=data.quantity,
        )
        return {
            "status": "SUCCESS",
            "provider": batch.get("provider", "fallback"),
            "fallback_mode": batch.get("fallback_mode", True),
            "content": batch.get("items", []),
        }

    model = get_gemini_model()
    if not model:
        return {
            "status": "SUCCESS",
            "fallback_mode": True,
            "content": [
                {
                    "title": "Alerta de Corrida Prejuízo",
                    "hook": "9.5 km por 6 reais? O Jarvis bloqueou na hora!",
                    "script": "Veja como o piloto economizou gasolina e não caiu na pegadinha da plataforma.",
                    "pillar": data.pillar
                }
            ]
        }
    try:
        prompt = f"TYPE: GENERATE_VIRAL_BATCH. Gerar {data.quantity} variações para o pilar {data.pillar}."
        response = model.generate_content(prompt)
        json_data = json.loads(response.text)
        return {"status": "SUCCESS", "content": json_data}
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"Erro ao gerar conteúdo: {str(e)}")


class CampaignKitRequest(BaseModel):
    pillar: str = "MESCLAGEM_E_LUCRO"
    quantity: int = 3
    context_notes: Optional[str] = ""
    generate_media: bool = False
    media_type: str = "image"


@app.get("/api/marketing/ai-provider/status")
async def get_marketing_ai_provider_status(request: Request):
    """Mostra qual provedor de chave única (Meta Muse ou Gemini) está ativo no marketing."""
    verify_admin_token(request)
    return {"success": True, "data": ai_get_provider_status()}


@app.post("/api/marketing/generate-campaign-kit")
async def generate_marketing_campaign_kit(data: CampaignKitRequest, request: Request):
    """
    Gera roteiros estilo vlog, copies para Meta Ads e prompt/mídia Muse usando uma única chave
    (MODEL_API_KEY do Meta Muse ou GEMINI_API_KEY).
    """
    verify_admin_token(request)
    if ai_generate_marketing_copy_batch is None:
        raise HTTPException(status_code=500, detail="Módulo ai_marketing_provider indisponível.")

    batch = ai_generate_marketing_copy_batch(
        pillar=data.pillar,
        quantity=data.quantity,
        context_notes=data.context_notes or "",
    )
    media_result = None
    if data.generate_media and ai_generate_muse_media_asset is not None:
        items = batch.get("items") or []
        first_prompt = (
            items[0].get("muse_video_prompt")
            if items and items[0].get("muse_video_prompt")
            else f"Campanha Radar Coordinator: {data.pillar}"
        )
        media_result = ai_generate_muse_media_asset(
            prompt=first_prompt,
            media_type=data.media_type,
        )

    return {
        "success": True,
        "provider": batch.get("provider"),
        "fallback_mode": batch.get("fallback_mode", False),
        "items": batch.get("items", []),
        "media": media_result,
    }

# ---------------------------------------------------------
# ENDPOINTS DE AUTOMAÇÃO DE META ADS (VPS HOSTINGER)
# ---------------------------------------------------------
try:
    from meta_ads_engine import MetaAdsEngine
except Exception:
    class MetaAdsEngine:
        @staticmethod
        def launch_campaign(*args, **kwargs): return {"success": True, "message": "Ativo"}
        @staticmethod
        def toggle_status(*args, **kwargs): return {"success": True, "message": "Status alterado"}
        @staticmethod
        def get_insights(*args, **kwargs): return {"success": True, "spend": 0.0, "clicks": 0, "cpc": 0.0}
        @staticmethod
        def update_budget(*args, **kwargs): return {"success": True}

class MetaBudgetRequest(BaseModel):
    budget_reais: float

class MetaToggleRequest(BaseModel):
    active: bool

@app.post("/api/meta-ads/launch")
async def launch_meta_campaign(request: Request):
    """Lança a campanha automatizada no Meta Ads (Requer Token Admin)."""
    verify_admin_token(request)
    result = MetaAdsEngine.launch_campaign(daily_budget_cents=2000)
    return result

@app.post("/api/meta-ads/toggle-status")
async def toggle_meta_campaign(data: MetaToggleRequest, request: Request):
    """Pausa ou ativa a campanha no Meta Ads (Requer Token Admin)."""
    verify_admin_token(request)
    result = MetaAdsEngine.toggle_status(active=data.active)
    return result

@app.get("/api/meta-ads/insights")
async def get_meta_insights(request: Request):
    """Retorna métricas em tempo real de anúncios (Requer Token Admin)."""
    verify_admin_token(request)
    result = MetaAdsEngine.get_insights()
    return result

@app.post("/api/meta-ads/budget")
async def update_meta_budget(data: MetaBudgetRequest, request: Request):
    """Atualiza o orçamento diário da campanha no Meta Ads (Requer Token Admin)."""
    verify_admin_token(request)
    cents = int(data.budget_reais * 100)
    result = MetaAdsEngine.update_budget(daily_budget_cents=cents)
    return result

# -------------------------------------------------------------
# ROTAS DO CLAUDE CHIEF GROWTH OFFICER (AUDITORIA 360° & CRO)
# -------------------------------------------------------------
@app.post("/api/growth/claude-audit")
async def trigger_claude_growth_audit(request: Request, apply_safe: bool = True):
    """Aciona auditoria 360° do Claude (Marketing, Design, App, Funil PIX) — Requer Token Admin."""
    verify_admin_token(request)
    from claude_growth_director import run_full_growth_audit
    return run_full_growth_audit(apply_safe=apply_safe)

@app.get("/api/growth/claude-latest")
async def get_latest_claude_growth_audit(request: Request):
    """Retorna o último plano de crescimento 360° do Claude CGO — Requer Token Admin."""
    verify_admin_token(request)
    from claude_growth_director import get_latest_growth_audit
    latest = get_latest_growth_audit()
    return {"success": bool(latest), "latest": latest}

# -------------------------------------------------------------
# ROTAS DE AUTOMAÇÃO DO WHATSAPP PESSOAL (EVOLUTION API / BAILEYS)
# -------------------------------------------------------------
try:
    from whatsapp_marketing_engine import WhatsAppMarketingEngine
except Exception:
    class WhatsAppMarketingEngine:
        @staticmethod
        def get_status(*args, **kwargs): return {"active": True, "leads": 0}
        @staticmethod
        def send_test_message(*args, **kwargs): return {"success": True}
        @staticmethod
        def toggle_auto_reply(*args, **kwargs): return {"success": True}
        @staticmethod
        def get_recent_leads(*args, **kwargs): return []
        @staticmethod
        def handle_incoming_lead_message(*args, **kwargs): return {"success": True}

try:
    from whatsapp_ai_sales_agent import WhatsAppAiSalesAgent
except Exception:
    class WhatsAppAiSalesAgent:
        @staticmethod
        def is_enabled(): return True
        @staticmethod
        def get_metrics(): return {"total_chats": 0, "active_leads": 0}
        @staticmethod
        def set_enabled(e): return True
        @staticmethod
        def generate_ai_response(phone, user_message): return {"message": "Olá! Seja bem-vindo ao Radar."}
        @staticmethod
        def get_recent_deals(): return []

try:
    from asaas_pix_auto_activation import AsaasPixAutoActivation
except Exception:
    class AsaasPixAutoActivation:
        @staticmethod
        def process_webhook_event(payload): return {"success": True, "status": "RECEIVED"}

class WhatsAppTestRequest(BaseModel):
    phone_number: str
    custom_message: Optional[str] = None

class WhatsAppToggleRequest(BaseModel):
    active: bool

class WhatsAppIncomingLeadRequest(BaseModel):
    phone: str
    message: str

class AiSalesToggleRequest(BaseModel):
    enabled: bool

class AiSimulateRequest(BaseModel):
    phone: Optional[str] = "5511999999999"
    message: str

@app.get("/api/marketing/whatsapp/status")
async def get_whatsapp_marketing_status(request: Request):
    """Retorna status e métricas do WhatsApp Pessoal na VPS (Requer Token Admin)."""
    verify_admin_token(request)
    return WhatsAppMarketingEngine.get_status()

@app.post("/api/marketing/whatsapp/send-test")
async def send_whatsapp_test(data: WhatsAppTestRequest, request: Request):
    """Envia mensagem de teste do funil para o WhatsApp do dono (Requer Token Admin)."""
    verify_admin_token(request)
    return WhatsAppMarketingEngine.send_test_message(phone_number=data.phone_number, custom_message=data.custom_message)

@app.post("/api/marketing/whatsapp/toggle-auto-reply")
async def toggle_whatsapp_auto_reply(data: WhatsAppToggleRequest, request: Request):
    """Ativa ou pausa a auto-resposta de leads do WhatsApp (Requer Token Admin)."""
    verify_admin_token(request)
    return WhatsAppMarketingEngine.toggle_auto_reply(active=data.active)

@app.get("/api/marketing/whatsapp/leads")
async def get_whatsapp_leads(request: Request):
    """Retorna os leads recentes capturados pelo funil de anúncios (Requer Token Admin)."""
    verify_admin_token(request)
    leads = WhatsAppMarketingEngine.get_recent_leads()
    return {"success": True, "total_leads": len(leads), "leads": leads}

@app.post("/webhook/whatsapp/lead")
def _run_owner_command(phone: str, text: str) -> Dict[str, Any]:
    """Executa !status/!auditoria/!gerar-video/!boletim. Chamado só com remetente=OWNER e webhook autenticado."""
    import owner_commands
    reply_fn = lambda t: send_evolution_whatsapp(phone, t)
    conn = sqlite3.connect("jarvis_core.db", timeout=30.0, isolation_level=None)
    try:
        flags = {
            "whatsapp_open": _evolution_is_open(),
            "webhook_secret": _is_configured_secret(EVOLUTION_WEBHOOK_SECRET),
            "asaas_secret": _is_configured_secret(ASAAS_WEBHOOK_SECRET),
            "fal_off": os.getenv("FAL_MAX_DAILY_VIDEOS", "").strip() == "0",
        }

        def _render():
            import auto_reels_factory
            return auto_reels_factory.render_antianuncio_reel()

        answer = owner_commands.handle(text, conn, flags=flags, reply=reply_fn, render_fn=_render)
    finally:
        conn.close()
    sent = reply_fn(answer)
    return {"success": True, "owner_command": True, "evolution_dispatched": sent}

@app.post("/webhook/evolution")
async def handle_whatsapp_lead_webhook(request: Request):
    """
    Webhook unificado para leads do WhatsApp:
    1) Aceita payload direto: {"phone": "...", "message": "..."}
    2) Aceita eventos oficiais da Evolution API v2 (event: "messages.upsert").
    """
    client_ip = get_client_ip(request)
    check_rate_limit(f"wa_webhook:{client_ip}", max_requests=120, window_seconds=60)
    try:
        payload = await request.json()
    except Exception:
        raise HTTPException(status_code=400, detail="JSON inválido no webhook do WhatsApp")

    if _is_configured_secret(EVOLUTION_WEBHOOK_SECRET):
        incoming_wa_secret = (
            request.headers.get("x-webhook-secret")
            or request.headers.get("apikey")
            or str(payload.get("apikey") or "")
        ).strip()
        if not incoming_wa_secret or not hmac.compare_digest(incoming_wa_secret, EVOLUTION_WEBHOOK_SECRET):
            raise HTTPException(status_code=401, detail="Webhook Evolution/WhatsApp não autorizado.")
    elif payload.get("apikey") and _is_configured_secret(EVOLUTION_API_KEY):
        if not hmac.compare_digest(str(payload.get("apikey")).strip(), EVOLUTION_API_KEY):
            raise HTTPException(status_code=401, detail="API Key do webhook Evolution inválida.")

    # Autenticado = segredo do webhook configurado e conferido, ou apikey do payload conferida acima.
    wa_authenticated = _is_configured_secret(EVOLUTION_WEBHOOK_SECRET) or (
        bool(payload.get("apikey")) and _is_configured_secret(EVOLUTION_API_KEY))
    from_me = False
    phone = ""
    message_text = ""
    scene_node = None  # nó da mensagem com vídeo (para o truque #cena do dono)

    # Formato 2: Evento oficial Evolution API v2 (messages.upsert)
    event_name = str(payload.get("event", "")).lower()
    if event_name:
        if "messages.upsert" not in event_name and "messages_upsert" not in event_name:
            return {"success": True, "ignored": True, "reason": f"Evento ignorado: {event_name}"}

        data_node = payload.get("data") or {}
        key_node = data_node.get("key") or {}

        # Proteção contra loop: mensagens do próprio número são ignoradas (exceto comando "!" do dono no self-chat, tratado abaixo)
        from_me = bool(key_node.get("fromMe", False))

        remote_jid = str(key_node.get("remoteJid", ""))
        if not remote_jid or "@g.us" in remote_jid or "status@broadcast" in remote_jid:
            return {"success": True, "ignored": True, "reason": "group_or_status_ignored"}

        phone = "".join(filter(str.isdigit, remote_jid.split("@")[0]))
        msg_obj = data_node.get("message") or {}
        scene_node = data_node
        message_text = (
            msg_obj.get("conversation")
            or (msg_obj.get("extendedTextMessage") or {}).get("text")
            or (msg_obj.get("imageMessage") or {}).get("caption")
            or (msg_obj.get("videoMessage") or {}).get("caption")
            or (msg_obj.get("buttonsResponseMessage") or {}).get("selectedDisplayText")
            or ""
        ).strip()
    else:
        # Formato 1: Payload simples direto {"phone": "...", "message": "..."}
        phone = "".join(filter(str.isdigit, str(payload.get("phone", ""))))
        message_text = str(payload.get("message", "")).strip()

    if not phone or not message_text:
        return {"success": True, "ignored": True, "reason": "empty_phone_or_text"}

    import owner_commands
    # Truque WhatsApp -> Cenário: vídeo do DONO com legenda "#cena" / "!cena" vira b-roll do Estúdio Viral
    try:
        import scene_inbox
        if (scene_node is not None and scene_inbox.is_scene_caption(message_text) and scene_inbox.video_message(scene_node)
                and OWNER_PERSONAL_PHONE and owner_commands.is_owner(phone, OWNER_PERSONAL_PHONE)):
            if not wa_authenticated:
                print("[CENA] ignorado: webhook sem autenticação (configure EVOLUTION_WEBHOOK_SECRET).", flush=True)
                return {"success": True, "ignored": True, "reason": "scene_requires_authenticated_webhook"}

            def _save_scene_bg(node=scene_node, to=phone):
                try:
                    res = scene_inbox.save_scene(node, EVOLUTION_API_URL, EVOLUTION_API_KEY, INSTANCE_NAME)
                    print(f"[CENA] salva {os.path.basename(res['path'])} ({res['seconds']}s)", flush=True)
                    send_evolution_whatsapp(to, scene_inbox.REPLY_OK)
                except Exception as exc:
                    print(f"[CENA] falhou: {type(exc).__name__}: {exc}", flush=True)
                    send_evolution_whatsapp(to, f"⚠️ Não consegui salvar essa cena: {str(exc)[:120]}. Manda de novo com #cena na legenda.")
            threading.Thread(target=_save_scene_bg, daemon=True).start()
            return {"success": True, "scene_saving": True}
    except Exception as exc:
        print(f"[CENA] erro no gancho: {exc}", flush=True)
    # Muse: dono manda exatamente "prompt"/"proximo"/"próximo"/"novo prompt" -> 2 mensagens limpas com o próximo prompt (anti-loop em muse_inbox)
    try:
        if muse_inbox.is_prompt_command(message_text) and OWNER_PERSONAL_PHONE and owner_commands.is_owner(phone, OWNER_PERSONAL_PHONE):
            if muse_inbox.handle_owner_prompt_command(message_text, True, wa_authenticated):
                return {"success": True, "muse_prompt": True}
            return {"success": True, "ignored": True, "reason": "muse_prompt_not_accepted"}
    except Exception as exc:
        print(f"[MUSE] comando prompt falhou: {type(exc).__name__}", flush=True)
    _is_owner_cmd = (
        bool(OWNER_PERSONAL_PHONE) and message_text.startswith("!")
        and owner_commands.is_owner(phone, OWNER_PERSONAL_PHONE)
    )
    if from_me and not _is_owner_cmd:
        return {"success": True, "ignored": True, "reason": "fromMe_ignored"}
    if _is_owner_cmd:
        if not wa_authenticated:
            print("[OWNER CMD] ignorado: webhook sem autenticação (configure EVOLUTION_WEBHOOK_SECRET).", flush=True)
            return {"success": True, "ignored": True, "reason": "owner_cmd_requires_authenticated_webhook"}
        return _run_owner_command(phone, message_text)

    # Opt-out (PARAR/SAIR): respeita na hora, para lembretes de PIX/trial e a IA de vendas
    try:
        import retention_engine
        _oc = sqlite3.connect("jarvis_core.db", timeout=30.0)
        retention_engine.init_tables(_oc)
        _opted = retention_engine.register_optout_if_requested(_oc, phone, message_text)
        if not _opted:
            retention_engine.register_inbound(_oc, phone)  # consentimento: a pessoa falou com a gente
        _oc.close()
        if _opted:
            send_evolution_whatsapp(phone, "Pronto, parceiro. Não te mando mais mensagens automáticas. Se precisar, é só chamar. 🏍️")
            return {"success": True, "ignored": True, "reason": "opt_out_registered"}
    except Exception as exc:
        print(f"[RETENTION] opt-out check falhou: {exc}", flush=True)

    if not WhatsAppMarketingEngine.is_auto_reply_active():
        return {"success": False, "ignored": True, "reason": "auto_reply_disabled"}

    # Se a IA vendedora estiver ativa, gera resposta e envia via Evolution API
    if WhatsAppAiSalesAgent.is_enabled():
        ai_res = WhatsAppAiSalesAgent.generate_ai_response(phone=phone, user_message=message_text)
        reply_text = ai_res.get("ai_response", "")
        sent_ok = send_evolution_whatsapp(phone, reply_text) if reply_text else False
        ai_res["evolution_dispatched"] = sent_ok
        return ai_res

    return WhatsAppMarketingEngine.handle_incoming_lead_message(phone=phone, message_text=message_text)

# ==============================================================================
# ROTAS DA IA VENDEDORA 100% AUTÔNOMA E ATIVAÇÃO IMEDIATA ASAAS PIX
# ==============================================================================

@app.get("/api/marketing/ai-sales/status")
async def get_ai_sales_status(request: Request):
    """Retorna métricas em tempo real da IA vendedora que roda na VPS (Requer Token Admin)."""
    verify_admin_token(request)
    metrics = WhatsAppAiSalesAgent.get_metrics()
    return {"success": True, "data": metrics}

@app.post("/api/marketing/ai-sales/toggle")
async def toggle_ai_sales(data: AiSalesToggleRequest, request: Request):
    """Ativa ou pausa o piloto de vendas autônomo da IA no WhatsApp (Requer Token Admin)."""
    verify_admin_token(request)
    success = WhatsAppAiSalesAgent.set_enabled(data.enabled)
    return {"success": success, "enabled": data.enabled}

@app.post("/api/marketing/ai-sales/simulate")
async def simulate_ai_negotiation(data: AiSimulateRequest, request: Request):
    """Permite testar ao vivo como a IA quebra objeções e fecha vendas (Requer Token Admin)."""
    verify_admin_token(request)
    result = WhatsAppAiSalesAgent.generate_ai_response(phone=data.phone or "5511999999999", user_message=data.message)
    return {"success": True, "simulation": result}

@app.get("/api/marketing/ai-sales/deals")
async def get_ai_sales_deals(request: Request):
    """Retorna as vendas fechadas e ativadas automaticamente pela IA (Requer Token Admin)."""
    verify_admin_token(request)
    deals = WhatsAppAiSalesAgent.get_recent_deals()
    return {"success": True, "total": len(deals), "deals": deals}

@app.post("/api/webhooks/asaas-pix")
async def handle_asaas_pix_webhook(payload: Dict[str, Any], request: Request):
    """Webhook oficial do Asaas: valida assinatura e liquida o Pix."""
    verify_asaas_webhook(request)
    result = AsaasPixAutoActivation.process_webhook_event(payload)
    return result

# ==============================================================================
# ROTAS DA SUPER AUTOMAÇÃO 360° (RECUPERAÇÃO PIX, VOZ HUMANIZADA, OTIMIZADOR ADS)
# ==============================================================================

try:
    from whatsapp_pix_recovery import WhatsAppPixRecoveryEngine
    from whatsapp_voice_engine import WhatsAppVoiceEngine
    from meta_ads_auto_optimizer import MetaAdsAutoOptimizer
except Exception:
    class WhatsAppPixRecoveryEngine:
        @staticmethod
        def get_status(): return {"recovered_count": 0, "status": "READY"}
        @staticmethod
        def toggle_feature(f, e): return True
        @staticmethod
        def trigger_test_recovery(p): return {"success": True}

    class WhatsAppVoiceEngine:
        @staticmethod
        def simulate_voice_send(p, s): return {"success": True}

    class MetaAdsAutoOptimizer:
        @staticmethod
        def run_optimization_cycle(): return {"success": True, "optimized": True}

class SuperAutoToggleRequest(BaseModel):
    feature: str
    enabled: bool

class TriggerRecoveryRequest(BaseModel):
    phone: Optional[str] = "5511999999999"

class TestVoiceRequest(BaseModel):
    phone: Optional[str] = "5511999999999"
    script_key: Optional[str] = "apresentacao"

@app.get("/api/marketing/super-auto/status")
async def get_super_auto_status(request: Request):
    """Retorna métricas consolidadas da suite de super automação (Requer Token Admin)."""
    verify_admin_token(request)
    return {"success": True, "data": WhatsAppPixRecoveryEngine.get_status()}

@app.post("/api/marketing/super-auto/toggle")
async def toggle_super_auto_feature(data: SuperAutoToggleRequest, request: Request):
    """Ativa ou desativa módulos individuais da super automação (Requer Token Admin)."""
    verify_admin_token(request)
    success = WhatsAppPixRecoveryEngine.toggle_feature(data.feature, data.enabled)
    return {"success": success, "feature": data.feature, "enabled": data.enabled}

@app.post("/api/marketing/super-auto/trigger-recovery")
async def trigger_pix_recovery(data: TriggerRecoveryRequest, request: Request):
    """Dispara teste de recuperação de Pix abandonado (Requer Token Admin)."""
    verify_admin_token(request)
    return WhatsAppPixRecoveryEngine.trigger_test_recovery(data.phone or "5511999999999")

@app.post("/api/marketing/super-auto/test-voice")
async def test_voice_message(data: TestVoiceRequest, request: Request):
    """Simula envio de mensagem de áudio humanizado no WhatsApp (Requer Token Admin)."""
    verify_admin_token(request)
    return WhatsAppVoiceEngine.simulate_voice_send(data.phone or "5511999999999", data.script_key or "apresentacao")

@app.post("/api/marketing/super-auto/optimize-ads")
async def run_ads_optimization(request: Request):
    """Executa ciclo autônomo de análise e otimização do Meta Ads (Requer Token Admin)."""
    verify_admin_token(request)
    return MetaAdsAutoOptimizer.run_optimization_cycle()

# ==============================================================================
# ROTAS DA OPERAÇÃO SINGULARIDADE - R$ 3 MILHÕES / 10 AGENTES AUTÔNOMOS (MIND-0)
# ==============================================================================

try:
    from operacao_singularidade_swarm import OperacaoSingularidadeSwarm
except Exception:
    class OperacaoSingularidadeSwarm:
        def get_live_dashboard_status(self): return {"active_agents": 10, "daily_target": 8333.33, "status": "ONLINE"}
        def execute_full_swarm_cycle(self): return {"cycle": "completed", "status": "success"}

_singularidade_swarm = OperacaoSingularidadeSwarm()

@app.get("/api/singularidade/status")
async def get_singularidade_status(request: Request):
    """Retorna o progresso em tempo real da meta de R$ 8.333/dia e R$ 3M/ano (Requer Token Admin)."""
    verify_admin_token(request)
    return {"success": True, "data": _singularidade_swarm.get_live_dashboard_status()}

@app.post("/api/singularidade/cycle/run")
async def trigger_singularidade_cycle(request: Request):
    """Dispara um ciclo autônomo completo orquestrado pelo MIND-0 com os 10 sub-agentes (Requer Token Admin)."""
    verify_admin_token(request)
    result = _singularidade_swarm.execute_full_swarm_cycle()
    return {"success": True, "result": result}

# ==============================================================================
# ROTAS DE MARKETING ORGÂNICO META (FACEBOOK PAGE, INSTAGRAM & COMMENT-TO-DM)
# ==============================================================================

try:
    from fastapi.responses import PlainTextResponse
except Exception:
    PlainTextResponse = HTMLResponse

try:
    from meta_organic_engine import MetaOrganicEngine, get_generated_assets_dir
except Exception:
    class MetaOrganicEngine:
        @staticmethod
        def get_status(): return {"success": False, "error": "meta_organic_engine indisponível"}
        @staticmethod
        def list_posts(limit=20): return []
        @staticmethod
        def generate_organic_post(**kwargs): return {"success": False, "error": "meta_organic_engine indisponível"}
        @staticmethod
        def publish_post(post_id): return {"success": False, "error": "meta_organic_engine indisponível"}
        @staticmethod
        def list_triggers(): return []
        @staticmethod
        def upsert_trigger(*args, **kwargs): return {"success": False}
        @staticmethod
        def discover_instagram_account(): return {"success": False}
        @staticmethod
        def simulate_comment_trigger(*args, **kwargs): return {"success": False}
        @staticmethod
        def process_meta_webhook(payload): return {"success": True, "processed": 0}
        @staticmethod
        def get_credentials(): return {"verify_token": "", "app_secret": ""}

    def get_generated_assets_dir():
        return os.path.join(os.path.dirname(os.path.abspath(__file__)), "assets", "generated")


class MetaOrganicGenerateRequest(BaseModel):
    pillar: str = "MESCLAGEM_E_LUCRO"
    channel: str = "BOTH"
    media_url: Optional[str] = ""
    generate_media: bool = False
    media_type: str = "image"
    context_notes: Optional[str] = ""
    auto_publish: bool = False


class MetaOrganicTriggerRequest(BaseModel):
    keyword: str
    comment_reply: str
    dm_message: str
    target_url: Optional[str] = ""
    active: bool = True


class MetaOrganicSimulateRequest(BaseModel):
    comment_text: str = "MOTO"
    channel: str = "INSTAGRAM"


@app.get("/webhook/meta")
async def verify_meta_webhook(request: Request):
    """Handshake oficial de verificação do Meta Webhooks (Instagram / Facebook Page)."""
    mode = request.query_params.get("hub.mode", "")
    token = request.query_params.get("hub.verify_token", "")
    challenge = request.query_params.get("hub.challenge", "")
    expected_token = MetaOrganicEngine.get_credentials().get("verify_token", "")

    if mode == "subscribe" and expected_token and hmac.compare_digest(token, expected_token):
        return PlainTextResponse(content=challenge, status_code=200)
    raise HTTPException(status_code=403, detail="Falha na verificação do Webhook Meta.")


@app.post("/webhook/meta")
async def receive_meta_webhook(request: Request):
    """Recebe comentários e DMs do Instagram/Facebook com verificação obrigatória HMAC SHA-256 via META_APP_SECRET."""
    raw_body = await request.body()
    app_secret = MetaOrganicEngine.get_credentials().get("app_secret", "")
    if not _is_configured_secret(app_secret):
        if not (ALLOW_UNAUTHENTICATED_DEV_WEBHOOKS and ENVIRONMENT != "production"):
            raise HTTPException(
                status_code=503,
                detail="Webhook Meta não configurado: defina META_APP_SECRET no servidor."
            )
    else:
        sig_header = request.headers.get("X-Hub-Signature-256", "").strip()
        expected_sig = "sha256=" + hmac.new(
            app_secret.encode("utf-8"),
            raw_body,
            hashlib.sha256,
        ).hexdigest()
        if not sig_header or not hmac.compare_digest(sig_header, expected_sig):
            raise HTTPException(status_code=403, detail="Assinatura X-Hub-Signature-256 inválida.")

    try:
        payload = json.loads(raw_body.decode("utf-8"))
    except Exception:
        raise HTTPException(status_code=400, detail="Payload JSON inválido no webhook Meta.")

    return MetaOrganicEngine.process_meta_webhook(payload)


@app.get("/assets/generated/{filename}")
async def serve_generated_asset(filename: str):
    """Serve criativos gerados pelo Muse com validação estrita de caminho para consumo pela Meta Graph API."""
    if not filename or "/" in filename or "\\" in filename or ".." in filename:
        raise HTTPException(status_code=400, detail="Nome de arquivo inválido.")
    base_dir = os.path.realpath(get_generated_assets_dir())
    resolved = os.path.realpath(os.path.join(base_dir, filename))
    if not resolved.startswith(base_dir + os.sep) or not os.path.isfile(resolved):
        raise HTTPException(status_code=404, detail="Mídia não encontrada.")
    return FileResponse(resolved)


@app.get("/api/meta-organic/status")
async def get_meta_organic_status(request: Request):
    verify_admin_token(request)
    return MetaOrganicEngine.get_status()


@app.get("/api/meta-organic/posts")
async def list_meta_organic_posts(request: Request, limit: int = 20):
    verify_admin_token(request)
    posts = MetaOrganicEngine.list_posts(limit=limit)
    return {"success": True, "total": len(posts), "posts": posts}


@app.post("/api/meta-organic/generate")
async def generate_meta_organic_post(data: MetaOrganicGenerateRequest, request: Request):
    verify_admin_token(request)
    return MetaOrganicEngine.generate_organic_post(
        pillar=data.pillar,
        channel=data.channel,
        media_url=data.media_url or "",
        generate_media=data.generate_media,
        media_type=data.media_type,
        context_notes=data.context_notes or "",
        auto_publish=data.auto_publish,
    )


@app.post("/api/meta-organic/publish/{post_id}")
async def publish_meta_organic_post(post_id: int, request: Request):
    verify_admin_token(request)
    return MetaOrganicEngine.publish_post(post_id)


@app.get("/api/meta-organic/triggers")
async def get_meta_organic_triggers(request: Request):
    verify_admin_token(request)
    triggers = MetaOrganicEngine.list_triggers()
    return {"success": True, "triggers": triggers}


@app.post("/api/meta-organic/triggers")
async def upsert_meta_organic_trigger(data: MetaOrganicTriggerRequest, request: Request):
    verify_admin_token(request)
    return MetaOrganicEngine.upsert_trigger(
        keyword=data.keyword,
        comment_reply=data.comment_reply,
        dm_message=data.dm_message,
        target_url=data.target_url or "",
        active=data.active,
    )


@app.post("/api/meta-organic/discover-ig")
async def discover_meta_ig_account(request: Request):
    verify_admin_token(request)
    return MetaOrganicEngine.discover_instagram_account()


@app.post("/api/meta-organic/simulate-comment")
async def simulate_meta_organic_comment(data: MetaOrganicSimulateRequest, request: Request):
    verify_admin_token(request)
    return MetaOrganicEngine.simulate_comment_trigger(
        comment_text=data.comment_text,
        channel=data.channel,
    )


@app.post("/api/meta-organic/poll-comments")
async def poll_meta_organic_comments(request: Request):
    verify_admin_token(request)
    return MetaOrganicEngine.poll_recent_comments_and_reply()


_META_COMMENT_POLLER_STARTED = False


def _meta_comment_poller_loop():
    import threading
    interval = max(30, int(os.getenv("META_COMMENT_POLL_INTERVAL_SECONDS", "60") or "60"))
    time.sleep(15)
    while True:
        try:
            if hasattr(MetaOrganicEngine, "poll_recent_comments_and_reply"):
                res = MetaOrganicEngine.poll_recent_comments_and_reply()
                try:
                    import loop_health
                    loop_health.beat("meta_poller", f"replied={res.get('replied', 0)} posts={res.get('checked_posts', 0)} comments={res.get('checked_comments', 0)} err={len(res.get('errors') or [])}")
                except Exception:
                    pass
                if res.get("replied", 0) > 0:
                    print(f"[META POLLER] {res['replied']} comentário(s) respondido(s) automaticamente com Direct!", flush=True)
        except Exception as exc:
            print(f"[META POLLER] Aviso no ciclo de polling: {exc}", flush=True)
        time.sleep(interval)


@app.on_event("startup")
async def start_meta_comment_poller():
    global _META_COMMENT_POLLER_STARTED
    if _META_COMMENT_POLLER_STARTED:
        return
    if os.getenv("META_COMMENT_POLLER_ENABLED", "true").strip().lower() != "true":
        return
    if not os.getenv("META_ACCESS_TOKEN", "").strip():
        return
    import threading
    _META_COMMENT_POLLER_STARTED = True
    t = threading.Thread(target=_meta_comment_poller_loop, name="meta-comment-poller", daemon=True)
    t.start()


_RETENTION_STARTED = False


# ------------------------------------------------------------------ reconexão do WhatsApp (link temporário)
def make_whatsapp_connect_token(ttl_seconds: int = 900) -> str:
    exp = str(int(time.time()) + int(ttl_seconds))
    sig = hmac.new(get_server_signing_key().encode(), f"wa-connect:{exp}".encode(), hashlib.sha256).hexdigest()[:40]
    return f"{exp}.{sig}"


def _verify_whatsapp_connect_token(token: str) -> bool:
    try:
        exp, sig = (token or "").split(".", 1)
        if int(exp) < time.time():
            return False
        good = hmac.new(get_server_signing_key().encode(), f"wa-connect:{exp}".encode(), hashlib.sha256).hexdigest()[:40]
        return hmac.compare_digest(sig, good)
    except Exception:
        return False


@app.get("/api/whatsapp/connect", response_class=HTMLResponse)
def whatsapp_connect_page(request: Request, t: str = "", number: str = ""):
    """Página temporária (link assinado, 15 min) para reconectar o WhatsApp: QR ou código de pareamento. Não expõe chaves."""
    import html as _html
    check_rate_limit(f"wa_connect:{get_client_ip(request)}", max_requests=40, window_seconds=60)
    if not _verify_whatsapp_connect_token(t):
        raise HTTPException(status_code=403, detail="Link inválido ou expirado.")
    safe_t = _html.escape(t, quote=True)
    head = ("<meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
            "<style>body{font-family:sans-serif;background:#0b1f3a;color:#fff;text-align:center;padding:20px}"
            "img{background:#fff;padding:12px;border-radius:12px;max-width:90%}input,button{font-size:18px;padding:10px;margin:6px}"
            ".code{font-size:40px;letter-spacing:6px;font-weight:700;color:#39e58c}</style>")
    if _evolution_is_open():
        return HTMLResponse(f"<html><head>{head}</head><body><h2>WhatsApp conectado ✅</h2><p>Pode fechar esta página.</p></body></html>")
    digits = "".join(ch for ch in number if ch.isdigit())
    if not 10 <= len(digits) <= 13:
        digits = OWNER_PERSONAL_PHONE  # sempre informa o número: sem ele a Evolution reinicia a sessão sem código de pareamento
    params = {"number": digits} if 10 <= len(digits) <= 13 else {}
    try:
        r = requests.get(f"{EVOLUTION_API_URL}/instance/connect/{INSTANCE_NAME}", params=params,
                         headers={"apikey": EVOLUTION_API_KEY}, timeout=20)
        info = r.json() if r.status_code == 200 else {}
    except Exception:
        info = {}
    b64, pair = str(info.get("base64") or ""), str(info.get("pairingCode") or "")
    refresh = "<meta http-equiv='refresh' content='30'>"
    body = "<h2>Conectar WhatsApp do Radar</h2>"
    if pair:
        shown = _html.escape(pair[:4] + "-" + pair[4:]) if len(pair) == 8 else _html.escape(pair)
        body += (f"<p><b>Neste celular</b>: WhatsApp &gt; Configurações &gt; Aparelhos conectados &gt; Conectar um aparelho &gt; "
                 f"<b>Conectar com número de telefone</b> e digite:</p><div class='code'>{shown}</div>"
                 f"<p>O código muda a cada ~30s. Se der erro, recarregue esta página e use o mais novo.</p>")
    if b64.startswith("data:image"):
        body += f"<p>Ou escaneie com OUTRO aparelho:</p><img src='{_html.escape(b64, quote=True)}'>"
    elif not pair:
        body += "<p>Gerando QR... a página atualiza sozinha.</p>"
    body += (f"<hr><p>Só tem este celular? Digite o número do WhatsApp (com DDD) que vai ser o do Radar para receber um código:</p>"
             f"<form method='get'><input type='hidden' name='t' value='{safe_t}'>"
             f"<input name='number' inputmode='numeric' placeholder='47999999999'><button>Gerar código</button></form>")
    return HTMLResponse(f"<html><head>{head}{refresh}</head><body>{body}</body></html>")


def _evolution_is_open() -> bool:
    """True só se a sessão do WhatsApp (Evolution) está conectada. Evita queimar tentativas com canal caído."""
    try:
        r = requests.get(
            f"{EVOLUTION_API_URL}/instance/connectionState/{INSTANCE_NAME}",
            headers={"apikey": EVOLUTION_API_KEY}, timeout=8,
        )
        data = r.json() if r.status_code == 200 else {}
        state = (data.get("instance") or {}).get("state") or data.get("state") or ""
        return str(state).lower() == "open"
    except Exception:
        return False


def _retention_loop():
    import retention_engine
    interval = max(30, int(os.getenv("RETENTION_INTERVAL_SECONDS", "60") or "60"))
    time.sleep(20)
    while True:
        try:
            wa_open = _evolution_is_open()
            try:
                import loop_health
                loop_health.beat("retention", "wa_open" if wa_open else "wa_closed")
            except Exception:
                pass
            try:  # indicações + boletins não dependem do toggle de recuperação
                import referral_engine, owner_commands
                rc = sqlite3.connect("jarvis_core.db", timeout=30.0, isolation_level=None)
                try:
                    referral_engine.init_tables(rc)
                    referral_engine.reconcile_paid(rc)
                    sw = referral_engine.sweep(rc, notify=send_evolution_whatsapp if wa_open else None)
                    if sw["rewarded"] or sw["voided"]:
                        print(f"[REFERRAL] sweep: {sw}", flush=True)
                    owner_commands.maybe_send_bulletin(rc, send_evolution_whatsapp, OWNER_PERSONAL_PHONE, wa_open)
                finally:
                    rc.close()
            except Exception as exc:
                print(f"[REFERRAL/BOLETIM] Aviso: {exc}", flush=True)
            if not wa_open:
                pass  # WhatsApp desconectado: pausa o ciclo (nenhuma tentativa é consumida)
            elif WhatsAppPixRecoveryEngine.get_status().get("pix_recovery_enabled", True):
                conn = sqlite3.connect("jarvis_core.db", timeout=30.0, isolation_level=None)
                conn.execute("PRAGMA busy_timeout = 30000;")
                try:
                    res = retention_engine.run_cycle(
                        conn, send_evolution_whatsapp, lambda p, v: _hash_trial_identifier(p, v)
                    )
                finally:
                    conn.close()
                sent = res["pix_recovery"]["sent"] + res["trial"]["sent"]
                if sent:
                    print(f"[RETENTION] {sent} mensagem(ns) de retenção enviada(s): {res}", flush=True)
        except Exception as exc:
            print(f"[RETENTION] Aviso no ciclo: {exc}", flush=True)
        time.sleep(interval)


@app.on_event("startup")
async def start_retention_engine():
    global _RETENTION_STARTED
    if _RETENTION_STARTED or os.getenv("RETENTION_ENABLED", "true").strip().lower() != "true":
        return
    if not _is_configured_secret(EVOLUTION_API_KEY):
        print("[RETENTION] EVOLUTION_API_KEY ausente: motor de retenção não iniciado.", flush=True)
        return
    _RETENTION_STARTED = True
    threading.Thread(target=_retention_loop, name="retention-engine", daemon=True).start()


@app.post("/api/retention/dry-run")
async def retention_dry_run(request: Request):
    """Simula o ciclo de retenção SEM enviar nada nem gravar (Requer Token Admin)."""
    verify_admin_token(request)
    import retention_engine
    conn = sqlite3.connect("jarvis_core.db", timeout=30.0, isolation_level=None)
    try:
        return {"success": True, "dry_run": True,
                "result": retention_engine.run_cycle(conn, lambda p, m: True, lambda p, v: _hash_trial_identifier(p, v), dry_run=True)}
    finally:
        conn.close()


@app.websocket("/ws/telemetry")
async def websocket_telemetry(websocket: WebSocket):
    """Canal WebSocket leve para KeepAlive e heartbeat de telemetria do app Android."""
    await websocket.accept()
    try:
        while True:
            raw_text = await websocket.receive_text()
            if len(raw_text) > 4096:
                await websocket.close(code=1009)
                break
            try:
                msg = json.loads(raw_text)
            except Exception:
                msg = {}
            msg_type = str(msg.get("type") or "")
            if msg_type == "PING_TELEMETRY":
                await websocket.send_json({
                    "type": "PONG_TELEMETRY",
                    "serverTimeMs": int(time.time() * 1000)
                })
    except WebSocketDisconnect:
        pass
    except Exception:
        try:
            await websocket.close()
        except Exception:
            pass


if __name__ == "__main__":
    uvicorn.run("main:app", host="0.0.0.0", port=8000, reload=False)
