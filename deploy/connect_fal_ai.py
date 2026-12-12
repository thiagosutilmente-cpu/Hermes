#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - CONECTOR SEGURO FAL.AI (INFLUENCER REAL + LIMITE DIÁRIO)
# ==============================================================================
# Salva FAL_KEY e FAL_MAX_DAILY_VIDEOS no /root/jarvis_backend/.env, limpa lixo
# de colagem do Terminal Web (ANSI), reinicia o Jarvis e já oferece gerar o 1º
# Reels com Influencer Real falando da Mesclagem!
# ==============================================================================

import os
import re
import subprocess
import sys

ENV_PATH = "/root/jarvis_backend/.env"


def sanitize_key(raw: str) -> str:
    # Remove sequências ANSI de colagem (ex: [200~ ... [201~) e espaços/quebras
    cleaned = re.sub(r"\x1b\[[0-9;]*[A-Za-z~]", "", raw or "")
    cleaned = re.sub(r"\[200~|\[201~", "", cleaned)
    cleaned = re.sub(r"\s+", "", cleaned)
    return cleaned.strip()


def upsert_env(path: str, updates: dict) -> None:
    lines = []
    if os.path.isfile(path):
        with open(path, "r", encoding="utf-8") as f:
            lines = f.readlines()

    remaining = dict(updates)
    new_lines = []
    for line in lines:
        stripped = line.strip()
        replaced = False
        if stripped and not stripped.startswith("#") and "=" in stripped:
            key = stripped.split("=", 1)[0].strip()
            if key in remaining:
                new_lines.append(f"{key}={remaining.pop(key)}\n")
                replaced = True
        if not replaced:
            new_lines.append(line)

    for key, val in remaining.items():
        if new_lines and not new_lines[-1].endswith("\n"):
            new_lines.append("\n")
        new_lines.append(f"{key}={val}\n")

    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.writelines(new_lines)


def main() -> None:
    print("==================================================================")
    print("🎬 CONECTAR FAL.AI (KLING AVATAR V2 - INFLUENCER REAL AUTOMÁTICO)")
    print("==================================================================")
    raw_key = input("1) Cole sua chave FAL_KEY (ex: fal_sk_... ou ID:SEGREDO): ")
    fal_key = sanitize_key(raw_key)
    is_valid_format = fal_key.startswith("fal_") or (":" in fal_key)
    if len(fal_key) < 16 or not is_valid_format:
        print("❌ Chave inválida. Copie a chave completa em fal.ai/dashboard/keys (começa com fal_sk_ ou tem ID:SEGREDO).")
        sys.exit(1)

    raw_limit = input("2) Limite de vídeos reais por dia (Enter = 1 por dia para economizar saldo): ").strip()
    try:
        max_daily = max(1, min(int(raw_limit), 6)) if raw_limit else 1
    except ValueError:
        max_daily = 1

    upsert_env(
        ENV_PATH,
        {
            "FAL_KEY": fal_key,
            "FAL_AVATAR_MODEL": "fal-ai/kling-video/ai-avatar/v2/standard",
            "FAL_MAX_DAILY_VIDEOS": str(max_daily),
            "META_AUTOPILOT_MODE": "reels",
            "META_ORGANIC_AUTO_PUBLISH": "true",
        },
    )
    print(f"✅ FAL_KEY salva em {ENV_PATH} (limite seguro: {max_daily} vídeo(s) fal.ai/dia)!")
    subprocess.run(["systemctl", "restart", "jarvis"], check=False)

    test_now = input("3) Quer gerar e publicar agora o 1º Reels com Influencer REAL falando? (s/N): ").strip().lower()
    if test_now in ("s", "sim", "y", "yes"):
        py_bin = "/root/jarvis_backend/venv/bin/python3"
        if not os.path.isfile(py_bin):
            py_bin = "/usr/bin/python3"
        print("⏳ Gerando roteiro inteligente + voz PT-BR + Influencer Real Kling Avatar v2 (leva ~1 a 2 minutos)...")
        subprocess.run([py_bin, "/root/jarvis_backend/auto_reels_factory.py", "--publish"], check=False)
    else:
        print("✅ Tudo pronto! O próximo ciclo automático das 11:00 ou 18:00 já vai rodar com Influencer Real.")


if __name__ == "__main__":
    main()
