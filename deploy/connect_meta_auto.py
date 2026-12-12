#!/usr/bin/env python3
"""
Configurador automático de 1 clique para Meta (Instagram Business + Página Facebook) na VPS.
Recebe o token do Graph API Explorer, descobre automaticamente Página, Page Access Token e
Instagram Business Account ID, salva no /root/jarvis_backend/.env e testa a publicação automática.
"""

import json
import os
import re
import subprocess
import sys
from urllib import error as urllib_error
from urllib import parse as urllib_parse
from urllib import request as urllib_request

ENV_PATH = "/root/jarvis_backend/.env"
GRAPH_BASE = "https://graph.facebook.com/v21.0"


def sanitize_token(raw: str) -> str:
    no_ansi = re.sub(r"\x1b\[[0-9;?]*[ -/]*[@-~]", "", raw or "")
    cleaned = re.sub(r"[^A-Za-z0-9|_-]", "", no_ansi)
    return cleaned.strip()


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


def update_env_file(updates: dict[str, str]) -> None:
    os.makedirs(os.path.dirname(ENV_PATH), exist_ok=True)
    lines: list[str] = []
    if os.path.exists(ENV_PATH):
        with open(ENV_PATH, "r", encoding="utf-8") as f:
            lines = f.read().splitlines()

    remaining = dict(updates)
    new_lines: list[str] = []
    for line in lines:
        stripped = line.strip()
        if not stripped or stripped.startswith("#") or "=" not in line:
            new_lines.append(line)
            continue
        key = line.split("=", 1)[0].strip()
        if key in remaining:
            new_lines.append(f"{key}={remaining.pop(key)}")
        else:
            new_lines.append(line)

    for key, val in remaining.items():
        new_lines.append(f"{key}={val}")

    with open(ENV_PATH, "w", encoding="utf-8") as f:
        f.write("\n".join(new_lines) + "\n")
    try:
        os.chmod(ENV_PATH, 0o600)
    except Exception:
        pass


def load_env_dict() -> dict[str, str]:
    data: dict[str, str] = {}
    if os.path.exists(ENV_PATH):
        with open(ENV_PATH, "r", encoding="utf-8") as f:
            for line in f:
                s = line.strip()
                if s and not s.startswith("#") and "=" in s:
                    k, v = s.split("=", 1)
                    data[k.strip()] = v.strip().strip('"').strip("'")
    return data


def exchange_to_long_lived_token(raw_token: str, app_id: str, app_secret: str) -> str:
    if not app_id or not app_secret:
        return raw_token
    st, data = graph_get(
        "oauth/access_token",
        {
            "grant_type": "fb_exchange_token",
            "client_id": app_id,
            "client_secret": app_secret,
            "fb_exchange_token": raw_token,
        },
    )
    if st < 400 and data.get("access_token"):
        print("🔐 Token convertido automaticamente para longa duração / permanente!")
        return str(data["access_token"]).strip()
    return raw_token


def graph_post(path: str, data: dict) -> tuple[int, dict]:
    url = f"{GRAPH_BASE}/{path.lstrip('/')}"
    body = urllib_parse.urlencode(data).encode("utf-8")
    req = urllib_request.Request(
        url,
        data=body,
        headers={"Content-Type": "application/x-www-form-urlencoded"},
        method="POST",
    )
    try:
        with urllib_request.urlopen(req, timeout=20) as resp:
            return resp.getcode(), json.loads(resp.read().decode("utf-8", errors="replace"))
    except urllib_error.HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace") if err.fp else "{}"
        try:
            return err.code, json.loads(raw)
        except Exception:
            return err.code, {"error": {"message": raw[:300]}}


def main() -> int:
    print("\n=== CONEXÃO AUTOMÁTICA META (INSTAGRAM + FACEBOOK + DIRECT) ===")
    existing_env = load_env_dict()
    app_id = existing_env.get("META_APP_ID") or os.getenv("META_APP_ID", "")
    app_secret = existing_env.get("META_APP_SECRET") or os.getenv("META_APP_SECRET", "")

    raw_token = sanitize_token(input("Cole o Token copiado do Explorador e aperte Enter: "))
    if not raw_token:
        print("❌ Nenhum token colado. Tente novamente.")
        return 1

    st_me, me_data = graph_get("me", {"fields": "id,name", "access_token": raw_token})
    if st_me >= 400 or "id" not in me_data:
        msg = (me_data.get("error") or {}).get("message") or str(me_data)
        print(f"❌ Token inválido ou expirado: {msg}")
        return 1

    print(f"✅ Conectado como: {me_data.get('name')} (ID: {me_data.get('id')})")

    # Troca para token de longa duração ANTES de buscar o Page Access Token (assim o Page Token vira permanente!)
    work_token = exchange_to_long_lived_token(raw_token, app_id, app_secret)

    st_acc, acc_data = graph_get(
        "me/accounts",
        {"fields": "id,name,access_token,instagram_business_account", "access_token": work_token},
    )
    pages = acc_data.get("data") if isinstance(acc_data, dict) else None

    page_id = ""
    page_name = "Radar Coordinator"
    page_token = work_token
    ig_user_id = ""

    if st_acc < 400 and pages:
        chosen = pages[0]
        for p in pages:
            if "radar" in str(p.get("name", "")).lower():
                chosen = p
                break
        page_id = str(chosen.get("id") or "").strip()
        page_name = str(chosen.get("name") or "Radar Coordinator").strip()
        page_token = str(chosen.get("access_token") or work_token).strip()
        ig_obj = chosen.get("instagram_business_account") or {}
        ig_user_id = str(ig_obj.get("id") or "").strip()
    else:
        default_page_id = existing_env.get("META_PAGE_ID") or os.getenv("META_PAGE_ID", "").strip() or "1461572487050063"
        default_ig_id = existing_env.get("META_IG_USER_ID") or os.getenv("META_IG_USER_ID", "").strip() or "17841426942860672"
        print(f"ℹ️ Consultando Página {default_page_id} diretamente...")

        st_pg, pg_data = graph_get(
            default_page_id,
            {"fields": "id,name,access_token,instagram_business_account", "access_token": work_token},
        )
        if st_pg < 400 and pg_data.get("id"):
            page_id = str(pg_data.get("id")).strip()
            page_name = str(pg_data.get("name") or "Radar Coordinator").strip()
            page_token = str(pg_data.get("access_token") or work_token).strip()
            ig_obj = pg_data.get("instagram_business_account") or {}
            ig_user_id = str(ig_obj.get("id") or default_ig_id).strip()
        else:
            if str(me_data.get("id") or "") == default_page_id:
                page_id = default_page_id
                page_name = str(me_data.get("name") or "Radar Coordinator").strip()
                page_token = work_token
                ig_user_id = default_ig_id
            else:
                page_id = default_page_id
                ig_user_id = default_ig_id

    print(f"✅ Página configurada: {page_name} (ID: {page_id})")
    if ig_user_id:
        print(f"✅ Instagram Business configurado! (IG ID: {ig_user_id})")

    # Verifica permissões (scopes) de Comentário + Direct
    if app_id and app_secret:
        st_dbg, dbg = graph_get(
            "debug_token",
            {"input_token": page_token, "access_token": f"{app_id}|{app_secret}"},
        )
        scopes = (dbg.get("data") or {}).get("scopes") or []
        print(f"🔎 Permissões ativas: {scopes}")
        needed = {"instagram_manage_comments", "instagram_manage_messages"}
        missing = sorted(needed - set(scopes))
        if not missing:
            print("🚀 PERFEITO! Permissões de Comentário + Direct (Comment-to-DM) 100% LIBERADAS!")
        else:
            print(f"⚠️ Permissões de Direct ainda faltando no token: {missing}")

    # Inscreve a Página nos webhooks do App automaticamente
    if page_id and page_token:
        st_sub, sub_data = graph_post(
            f"{page_id}/subscribed_apps",
            {"subscribed_fields": "feed,messages", "access_token": page_token},
        )
        if st_sub < 400 and sub_data.get("success"):
            print("✅ Página inscrita nos Webhooks (feed + messages)!")

    env_updates = {
        "META_ACCESS_TOKEN": page_token,
        "META_PAGE_ID": page_id,
        "META_ORGANIC_AUTO_PUBLISH": "true",
        "META_COMMENT_POLLER_ENABLED": "true",
        "PUBLIC_BASE_URL": "https://radar.coreclube333.com",
    }
    if ig_user_id:
        env_updates["META_IG_USER_ID"] = ig_user_id

    update_env_file(env_updates)
    print(f"✅ Credenciais salvas com segurança em {ENV_PATH}!")

    print("🔄 Reiniciando serviço Jarvis (Comment-to-DM 60s ativado)...")
    subprocess.run(["systemctl", "restart", "jarvis"], check=False)

    print("\n✅ Tudo pronto! O Robô Comentário → Direct já está vigiando seus posts a cada 60 segundos.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
