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


def main() -> int:
    print("\n=== CONEXÃO AUTOMÁTICA META (INSTAGRAM + FACEBOOK) ===")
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

    st_acc, acc_data = graph_get(
        "me/accounts",
        {"fields": "id,name,access_token,instagram_business_account", "access_token": raw_token},
    )
    pages = acc_data.get("data") if isinstance(acc_data, dict) else None

    if st_acc >= 400 or not pages:
        print("\n⚠️ Nenhuma PÁGINA do Facebook encontrada nesse perfil!")
        print("   (O perfil pessoal 'Radar Coordinator' ainda precisa criar uma Página de Empresa.)")
        print("👉 Abra no Chrome: https://www.facebook.com/pages/create")
        print("   Crie a Página 'Radar Coordinator', conecte seu Instagram a ela e rode este comando de novo.")
        return 2

    chosen = pages[0]
    for p in pages:
        if "radar" in str(p.get("name", "")).lower():
            chosen = p
            break

    page_id = str(chosen.get("id") or "").strip()
    page_name = str(chosen.get("name") or "").strip()
    page_token = str(chosen.get("access_token") or raw_token).strip()
    ig_obj = chosen.get("instagram_business_account") or {}
    ig_user_id = str(ig_obj.get("id") or "").strip()

    print(f"✅ Página encontrada: {page_name} (ID: {page_id})")
    if ig_user_id:
        print(f"✅ Instagram Business encontrado! (IG ID: {ig_user_id})")
    else:
        print("⚠️ Instagram ainda não vinculado a essa Página do Facebook (postará no Facebook; vincule o IG à Página para postar nos dois!).")

    env_updates = {
        "META_ACCESS_TOKEN": page_token,
        "META_PAGE_ID": page_id,
        "META_ORGANIC_AUTO_PUBLISH": "true",
        "PUBLIC_BASE_URL": "https://radar.coreclube333.com",
    }
    if ig_user_id:
        env_updates["META_IG_USER_ID"] = ig_user_id

    update_env_file(env_updates)
    print(f"✅ Credenciais salvas com segurança em {ENV_PATH}!")

    print("🔄 Reiniciando serviço Jarvis...")
    subprocess.run(["systemctl", "restart", "jarvis"], check=False)

    ans = input("\n🚀 Quer disparar o 1º post 100% automático AGORA no Instagram + Facebook? (s/n): ").strip().lower()
    if ans in ("s", "sim", "y", "yes"):
        sys.path.insert(0, "/root/jarvis_backend")
        os.environ.update(env_updates)
        # Carrega demais chaves do .env (ex: GEMINI_API_KEY)
        if os.path.exists(ENV_PATH):
            with open(ENV_PATH, "r", encoding="utf-8") as f:
                for line in f:
                    s = line.strip()
                    if s and not s.startswith("#") and "=" in s:
                        k, v = s.split("=", 1)
                        os.environ.setdefault(k.strip(), v.strip().strip('"').strip("'"))

        from meta_organic_engine import MetaOrganicEngine
        print("⏳ Gerando legenda com IA e publicando arte HD...")
        res = MetaOrganicEngine.run_scheduled_organic_cycle()
        print("\n=== RESULTADO DA PUBLICAÇÃO ===")
        print(json.dumps(res, ensure_ascii=False, indent=2))

    print("\n✅ Tudo pronto! Marketing automático configurado na VPS.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
