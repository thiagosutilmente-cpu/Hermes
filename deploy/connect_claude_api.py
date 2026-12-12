#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - CONECTOR RÁPIDO DA API CLAUDE (ANTHROPIC) NA VPS
# ==============================================================================
# Pede a ANTHROPIC_API_KEY (sk-ant-...), valida ao vivo na Anthropic API,
# detecta automaticamente os melhores modelos Sonnet e Haiku ativos na conta,
# salva no /root/jarvis_backend/.env, ativa o cron diário do Claude CGO (08:30 BRT),
# reinicia o Jarvis e já roda a 1ª Auditoria 360° do projeto inteiro!
# ==============================================================================

import json
import os
import re
import subprocess
import sys
from typing import List, Tuple
from urllib import error as urllib_error
from urllib import request as urllib_request

ENV_PATH = "/root/jarvis_backend/.env"
CRON_PATH = "/etc/cron.d/radar-claude-cgo"


def _sanitize_key(raw: str) -> str:
    # Remove códigos de colagem ANSI comuns no Web Terminal mobile (ex: \x1b[200~)
    cleaned = re.sub(r"\x1b\[[0-9;?]*[A-Za-z~]", "", raw or "")
    cleaned = cleaned.replace("[200~", "").replace("[201~", "")
    cleaned = cleaned.strip().strip('"').strip("'")
    cleaned = re.sub(r"\s+", "", cleaned)
    return cleaned


def _upsert_env(path: str, updates: dict) -> None:
    lines: List[str] = []
    if os.path.isfile(path):
        with open(path, "r", encoding="utf-8") as f:
            lines = f.read().splitlines()

    remaining = dict(updates)
    new_lines: List[str] = []
    for line in lines:
        stripped = line.strip()
        if stripped and not stripped.startswith("#") and "=" in stripped:
            k = stripped.split("=", 1)[0].strip()
            if k in remaining:
                new_lines.append(f"{k}={remaining.pop(k)}")
                continue
        new_lines.append(line)

    for k, v in remaining.items():
        new_lines.append(f"{k}={v}")

    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(new_lines).rstrip() + "\n")


def _discover_best_claude_models(api_key: str) -> Tuple[str, str]:
    """Consulta GET /v1/models para descobrir os modelos Sonnet e Haiku mais recentes ativos na conta."""
    default_sonnet = "claude-sonnet-4-6"
    default_haiku = "claude-haiku-4-5"
    req = urllib_request.Request(
        "https://api.anthropic.com/v1/models",
        headers={
            "x-api-key": api_key,
            "anthropic-version": "2023-06-01",
        },
        method="GET",
    )
    try:
        with urllib_request.urlopen(req, timeout=20) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        models = [str(m.get("id") or "") for m in (data.get("data") or []) if isinstance(m, dict)]
        sonnets = [m for m in models if "sonnet" in m.lower()]
        haikus = [m for m in models if "haiku" in m.lower()]
        chosen_sonnet = sonnets[0] if sonnets else (models[0] if models else default_sonnet)
        chosen_haiku = haikus[0] if haikus else chosen_sonnet
        return chosen_sonnet, chosen_haiku
    except Exception:
        return default_sonnet, default_haiku


def _test_claude_key(api_key: str, model_id: str) -> Tuple[bool, str]:
    payload = json.dumps(
        {
            "model": model_id,
            "max_tokens": 32,
            "messages": [{"role": "user", "content": "Responda apenas: CLAUDE_OK"}],
        }
    ).encode("utf-8")
    req = urllib_request.Request(
        "https://api.anthropic.com/v1/messages",
        data=payload,
        headers={
            "x-api-key": api_key,
            "anthropic-version": "2023-06-01",
            "Content-Type": "application/json",
        },
        method="POST",
    )
    try:
        with urllib_request.urlopen(req, timeout=30) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        blocks = data.get("content") or []
        txt = "".join(str(b.get("text") or "") for b in blocks if isinstance(b, dict)).strip()
        return True, txt or "OK"
    except urllib_error.HTTPError as err:
        body = err.read().decode("utf-8", errors="replace") if err.fp else str(err)
        return False, f"HTTP {err.code}: {body[:260]}"
    except Exception as exc:
        return False, str(exc)


def _install_cgo_cron() -> None:
    py_bin = "/root/jarvis_backend/venv/bin/python3"
    if not os.path.isfile(py_bin):
        py_bin = "/usr/bin/python3"
    cron_content = (
        "# Radar Coordinator - Claude Chief Growth Officer (Auditoria 360° diária às 08:30 BRT / 11:30 UTC)\n"
        "SHELL=/bin/bash\n"
        "PATH=/usr/local/sbin:/usr/local/bin:/sbin:/bin:/usr/sbin:/usr/bin\n"
        f"30 11 * * * root {py_bin} /root/jarvis_backend/claude_growth_director.py >> /var/log/radar_claude_cgo.log 2>&1\n"
    )
    try:
        with open(CRON_PATH, "w", encoding="utf-8") as f:
            f.write(cron_content)
        os.chmod(CRON_PATH, 0o644)
        subprocess.run(["systemctl", "restart", "cron"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except Exception as exc:
        print(f"⚠️ Aviso ao configurar cron diário do Claude CGO: {exc}")


def main() -> None:
    print("==================================================================")
    print("🧠 CONECTAR CLAUDE (ANTHROPIC API) — DIRETOR DE MARKETING & GROWTH")
    print("==================================================================")
    print("Cole sua chave da Anthropic (começa com sk-ant-api03-...) e aperte Enter:")
    raw = sys.argv[1] if len(sys.argv) > 1 else input("ANTHROPIC_API_KEY: ")
    api_key = _sanitize_key(raw)

    if not api_key or len(api_key) < 25 or not api_key.startswith("sk-ant-"):
        print("❌ Chave inválida. A chave da Anthropic deve começar com 'sk-ant-'.")
        sys.exit(1)

    print("🔎 Detectando os melhores modelos Claude liberados na sua conta...")
    sonnet_model, haiku_model = _discover_best_claude_models(api_key)
    print(f"   • Estratégia/Copy/Auditoria: {sonnet_model}")
    print(f"   • Atendimento rápido DM/Zap: {haiku_model}")

    print("🧪 Testando conexão ao vivo com a API da Anthropic...")
    ok, msg = _test_claude_key(api_key, sonnet_model)
    if not ok:
        print(f"❌ A Anthropic recusou a chamada: {msg}")
        print("💡 Verifique se você adicionou crédito pré-pago em https://console.anthropic.com/settings/billing")
        sys.exit(1)

    _upsert_env(
        ENV_PATH,
        {
            "ANTHROPIC_API_KEY": api_key,
            "AI_PROVIDER": "claude",
            "CLAUDE_MODEL": sonnet_model,
            "CLAUDE_FAST_MODEL": haiku_model,
        },
    )
    os.environ["ANTHROPIC_API_KEY"] = api_key
    os.environ["AI_PROVIDER"] = "claude"
    os.environ["CLAUDE_MODEL"] = sonnet_model
    os.environ["CLAUDE_FAST_MODEL"] = haiku_model

    _install_cgo_cron()
    subprocess.run(["systemctl", "restart", "jarvis"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    print("\n✅ CLAUDE CONECTADO COM SUCESSO NO COMANDO DO MARKETING!")
    print(f"   • Resposta ao vivo: {msg}")
    print("   • Backup automático: Gemini permanece pronto se o saldo acabar.")
    print("   • Auditoria 360° diária agendada às 08:30 (horário de Brasília).")
    print("\n🚀 Rodando a 1ª Auditoria 360° do Radar Coordinator agora...\n")

    sys.path.insert(0, "/root/jarvis_backend")
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    from claude_growth_director import run_full_growth_audit

    audit_res = run_full_growth_audit(apply_safe=True)
    if audit_res.get("success"):
        print(audit_res["markdown_report"])
    else:
        print(f"⚠️ Claude conectado, mas auditoria inicial retornou aviso: {audit_res.get('error')}")


if __name__ == "__main__":
    main()
