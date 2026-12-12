#!/usr/bin/env python3
"""
Ativa o Piloto Automático 24h definitivo do Radar Coordinator na VPS:
1. Converte o token temporário da Meta em Page Access Token PERMANENTE (não expira em 1h)
2. Salva META_APP_SECRET + GEMINI_MODEL=gemini-3.5-flash-lite no /root/jarvis_backend/.env
3. Instala agendamento automático (cron) para publicar 2x por dia no Instagram + Facebook
   nos horários de pico de motoboys (11:00 e 18:00 horário de Brasília).
"""

import json
import os
import re
import subprocess
from urllib import error as urllib_error
from urllib import parse as urllib_parse
from urllib import request as urllib_request

ENV_PATH = "/root/jarvis_backend/.env"
CRON_PATH = "/etc/cron.d/radar-autopilot"
GRAPH_BASE = "https://graph.facebook.com/v21.0"
DEFAULT_APP_ID = "1044924048667533"
DEFAULT_PAGE_ID = "1461572487050063"
DEFAULT_IG_ID = "17841426942860672"


def clean_input(raw: str) -> str:
    no_ansi = re.sub(r"\x1b\[[0-9;?]*[ -/]*[@-~]", "", raw or "")
    return re.sub(r"[^A-Za-z0-9|_-]", "", no_ansi).strip()


def graph_get(path: str, params: dict) -> tuple[int, dict]:
    url = f"{GRAPH_BASE}/{path.lstrip('/')}?{urllib_parse.urlencode(params)}"
    req = urllib_request.Request(url, method="GET")
    try:
        with urllib_request.urlopen(req, timeout=20) as resp:
            return resp.getcode(), json.loads(resp.read().decode("utf-8", errors="replace"))
    except urllib_error.HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace") if err.fp else "{}"
        try:
            return err.code, json.loads(raw)
        except Exception:
            return err.code, {"error": {"message": raw[:300]}}


def read_env() -> dict[str, str]:
    out: dict[str, str] = {}
    if os.path.exists(ENV_PATH):
        with open(ENV_PATH, "r", encoding="utf-8") as f:
            for line in f:
                s = line.strip()
                if s and not s.startswith("#") and "=" in s:
                    k, v = s.split("=", 1)
                    out[k.strip()] = v.strip().strip('"').strip("'")
    return out


def update_env(updates: dict[str, str]) -> None:
    lines: list[str] = []
    if os.path.exists(ENV_PATH):
        with open(ENV_PATH, "r", encoding="utf-8") as f:
            lines = f.read().splitlines()

    remaining = dict(updates)
    new_lines: list[str] = []
    for line in lines:
        s = line.strip()
        if not s or s.startswith("#") or "=" not in line:
            new_lines.append(line)
            continue
        k = line.split("=", 1)[0].strip()
        if k in remaining:
            new_lines.append(f"{k}={remaining.pop(k)}")
        else:
            new_lines.append(line)

    for k, v in remaining.items():
        new_lines.append(f"{k}={v}")

    with open(ENV_PATH, "w", encoding="utf-8") as f:
        f.write("\n".join(new_lines) + "\n")
    try:
        os.chmod(ENV_PATH, 0o600)
    except Exception:
        pass


def install_cron() -> None:
    # 14:00 UTC = 11:00 BRT (pré-almoço) | 21:00 UTC = 18:00 BRT (pré-jantar)
    cmd = (
        "set -a && . /root/jarvis_backend/.env && set +a && "
        "PYTHONPATH=/root/jarvis_backend /usr/bin/python3 -c "
        "\"from meta_organic_engine import MetaOrganicEngine; print(MetaOrganicEngine.run_scheduled_organic_cycle())\" "
        ">> /var/log/radar_autopilot.log 2>&1"
    )
    cron_content = (
        "SHELL=/bin/bash\n"
        "PATH=/usr/local/sbin:/usr/local/bin:/sbin:/bin:/usr/sbin:/usr/bin\n"
        f"0 14,21 * * * root {cmd}\n"
    )
    with open(CRON_PATH, "w", encoding="utf-8") as f:
        f.write(cron_content)
    os.chmod(CRON_PATH, 0o644)
    subprocess.run(["systemctl", "reload", "cron"], check=False)


def main() -> int:
    print("\n=== ATIVAR PILOTO AUTOMÁTICO 24H (TOKEN PERMANENTE + AGENDADOR) ===")
    env = read_env()
    app_id = env.get("META_APP_ID") or DEFAULT_APP_ID
    page_id = env.get("META_PAGE_ID") or DEFAULT_PAGE_ID
    ig_id = env.get("META_IG_USER_ID") or DEFAULT_IG_ID

    app_secret = clean_input(input("1) Cole a Chave Secreta do App (Configurações -> Básico): "))
    user_token = clean_input(input("2) Cole um Token do Usuário recente do Explorador (ou Enter para usar o atual): "))
    if not user_token:
        user_token = clean_input(env.get("META_ACCESS_TOKEN", ""))

    if not app_secret or not user_token:
        print("❌ Chave Secreta e Token são obrigatórios.")
        return 1

    print("⏳ Trocando token por versão de longa duração (60 dias)...")
    st_ll, ll_data = graph_get(
        "oauth/access_token",
        {
            "grant_type": "fb_exchange_token",
            "client_id": app_id,
            "client_secret": app_secret,
            "fb_exchange_token": user_token,
        },
    )
    if st_ll >= 400 or not ll_data.get("access_token"):
        msg = (ll_data.get("error") or {}).get("message") or str(ll_data)
        print(f"❌ Erro ao estender token: {msg}")
        return 1

    long_user_token = ll_data["access_token"]
    print("✅ Token de longa duração gerado!")

    print(f"⏳ Gerando Token PERMANENTE da Página {page_id}...")
    st_pg, pg_data = graph_get(
        page_id,
        {"fields": "id,name,access_token,instagram_business_account", "access_token": long_user_token},
    )
    perm_page_token = str(pg_data.get("access_token") or "").strip() if st_pg < 400 else ""
    if not perm_page_token:
        print("⚠️ A Meta não devolveu Page Token separado — usando o Long-Lived Token (60 dias).")
        perm_page_token = long_user_token
    else:
        print("✅ Token PERMANENTE da Página (não expira!) gerado com sucesso!")

    resolved_ig = str(((pg_data.get("instagram_business_account") or {}).get("id")) or ig_id).strip()

    update_env({
        "META_APP_ID": app_id,
        "META_APP_SECRET": app_secret,
        "META_ACCESS_TOKEN": perm_page_token,
        "META_PAGE_ID": page_id,
        "META_IG_USER_ID": resolved_ig,
        "META_ORGANIC_AUTO_PUBLISH": "true",
        "GEMINI_MODEL": "gemini-3.5-flash-lite",
        "PUBLIC_BASE_URL": "https://radar.coreclube333.com",
    })
    print(f"✅ Configurações salvas em {ENV_PATH}!")

    install_cron()
    print(f"✅ Agendador instalado em {CRON_PATH}: posts automáticos todo dia às 11:00 e 18:00 (Brasília)!")

    subprocess.run(["systemctl", "restart", "jarvis"], check=False)
    print("🔄 Serviço Jarvis reiniciado com Gemini 3.5 Flash Lite + Token Permanente!")
    print("\n🎉 PILOTO AUTOMÁTICO 100% ATIVO!")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
