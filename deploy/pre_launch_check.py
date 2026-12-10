#!/usr/bin/env python3
"""
Pré-check de Lançamento em Produção - Radar Coordinator
Verifica .env, APK publicado e endpoints HTTP locais da VPS sem expor segredos.
"""

import json
import os
import urllib.request


def load_env_file(path: str) -> dict:
    values = {}
    if not os.path.exists(path):
        return values
    with open(path, "r", encoding="utf-8") as f:
        for raw_line in f:
            line = raw_line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            values[k.strip()] = v.strip().strip('"').strip("'")
    return values


def is_real_value(val: str) -> bool:
    if not val:
        return False
    lowered = val.lower()
    placeholders = (
        "sua_chave",
        "seu_meta",
        "act_sua_conta",
        "5511999999999",
        "placeholder",
        "seu_token",
    )
    return not any(p in lowered for p in placeholders)


def main() -> None:
    env_candidates = ["/root/jarvis_backend/.env", os.path.join(os.path.dirname(__file__), ".env")]
    env_path = next((p for p in env_candidates if os.path.exists(p)), "")
    env_vars = load_env_file(env_path) if env_path else {}
    merged = {**env_vars, **{k: v for k, v in os.environ.items() if v}}

    print("=== CHECKLIST PRÉ-LANÇAMENTO RADAR COORDINATOR ===")
    print(f"Arquivo .env encontrado: {env_path or 'NÃO ENCONTRADO'}")

    checks = [
        ("ASAAS_API_KEY (PIX Real)", is_real_value(merged.get("ASAAS_API_KEY", ""))),
        ("ASAAS_WEBHOOK_SECRET (Segurança Webhook)", is_real_value(merged.get("ASAAS_WEBHOOK_SECRET", ""))),
        ("ADMIN_MASTER_SECRET (Acesso Admin)", is_real_value(merged.get("ADMIN_MASTER_SECRET", ""))),
        ("EVOLUTION_API_KEY (WhatsApp Bot)", is_real_value(merged.get("EVOLUTION_API_KEY", ""))),
        (
            "IA Marketing (MODEL_API_KEY ou GEMINI_API_KEY)",
            is_real_value(merged.get("MODEL_API_KEY", "")) or is_real_value(merged.get("GEMINI_API_KEY", "")),
        ),
        ("OWNER_PERSONAL_PHONE (Suporte WhatsApp)", is_real_value(merged.get("OWNER_PERSONAL_PHONE", ""))),
        ("META_ACCESS_TOKEN (Meta Graph API)", is_real_value(merged.get("META_ACCESS_TOKEN", ""))),
        ("META_PAGE_ID (Página Facebook / IG)", is_real_value(merged.get("META_PAGE_ID", ""))),
        ("META_WEBHOOK_VERIFY_TOKEN (Comment-to-DM)", is_real_value(merged.get("META_WEBHOOK_VERIFY_TOKEN", ""))),
        ("META_APP_SECRET (Assinatura Webhook Meta)", is_real_value(merged.get("META_APP_SECRET", ""))),
    ]

    for label, ok in checks:
        print(f"  [{'OK' if ok else 'PENDENTE'}] {label}")

    apk_paths = [
        "/var/www/html/RadarCoordinator.apk",
        "/root/jarvis_backend/RadarCoordinator.apk",
        os.path.join(os.path.dirname(__file__), "RadarCoordinator.apk"),
        os.path.join(os.path.dirname(__file__), "..", "RadarCoordinator.apk"),
    ]
    apk_found = next((p for p in apk_paths if os.path.exists(p) and os.path.getsize(p) > 100_000), None)
    print(f"  [{'OK' if apk_found else 'PENDENTE'}] APK RadarCoordinator.apk ({apk_found or 'não encontrado'})")

    for url in ("http://127.0.0.1:8000/api/ping", "http://127.0.0.1:8000/api/version", "http://127.0.0.1:8000/api/public-config"):
        try:
            with urllib.request.urlopen(url, timeout=3) as resp:
                body = json.loads(resp.read().decode("utf-8"))
                print(f"  [OK] {url} -> {resp.status} ({list(body.keys())})")
        except Exception as exc:
            print(f"  [OFFLINE] {url} -> {exc}")


if __name__ == "__main__":
    main()
