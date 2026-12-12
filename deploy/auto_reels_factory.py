#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - FÁBRICA 100% AUTOMÁTICA DE VLOG REELS (24/7 VPS)
# ==============================================================================
# Gera automaticamente vídeos verticais 9:16 (.mp4) no estilo vlog de motoboy:
#   1) Roteiro inédito com Gemini (gemini-3.5-flash-lite) em PT-BR de rua
#   2) Locução neural brasileira realista (edge-tts) com timestamps palavra a palavra
#   3) HUD tático do Radar Coordinator (Pillow RGBA overlay) + CTA no rodapé seguro
#   4) Legendas dinâmicas estilo Reels/TikTok (.ass) sincronizadas com a voz
#   5) Motor FFmpeg: usa vídeos reais de /var/www/html/assets/clips/ se existirem,
#      ou anima em Ken Burns cinematográfico as cenas POV de /assets/reels_bg/
#   6) Publica automaticamente como Instagram Reels + Facebook Video via MetaOrganicEngine
# ==============================================================================

import argparse
import asyncio
import inspect
import json
import logging
import os
import random
import re
import shutil
import subprocess
import sys
import tempfile
import time
import uuid
from typing import Any, Dict, List, Optional, Tuple

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
if BASE_DIR not in sys.path:
    sys.path.insert(0, BASE_DIR)

logging.basicConfig(
    level=logging.INFO,
    format="[%(asctime)s] %(levelname)s %(name)s: %(message)s",
)
logger = logging.getLogger("AutoReelsFactory")


def load_env_file() -> None:
    """Carrega variáveis do .env da VPS sem sobrescrever variáveis já exportadas."""
    candidates = [
        "/root/jarvis_backend/.env",
        os.path.join(BASE_DIR, ".env"),
    ]
    for path in candidates:
        if not os.path.isfile(path):
            continue
        try:
            with open(path, "r", encoding="utf-8") as f:
                for raw_line in f:
                    line = raw_line.strip()
                    if not line or line.startswith("#") or "=" not in line:
                        continue
                    key, val = line.split("=", 1)
                    key = key.strip()
                    val = val.strip().strip('"').strip("'")
                    if key and key not in os.environ:
                        os.environ[key] = val
            break
        except Exception as exc:
            logger.warning(f"Erro ao ler {path}: {exc}")


load_env_file()

try:
    from PIL import Image, ImageDraw, ImageFont
except ImportError:
    Image = None
    ImageDraw = None
    ImageFont = None

try:
    import edge_tts
except ImportError:
    edge_tts = None

try:
    from ai_marketing_provider import (
        _extract_json_payload,
        generate_text as ai_generate_text,
    )
except Exception:
    _extract_json_payload = None
    ai_generate_text = None

VIDEO_W = 720
VIDEO_H = 1280
VIDEO_FPS = 30

PILLARS = [
    "CORRIDA_PREJUIZO",
    "AVISO_NO_FONE",
    "MESCLAGEM_ROTAS",
    "CHUVA_E_GASOLINA",
    "TESTE_7_DIAS_GRATIS",
]

BR_VOICES = [
    "pt-BR-AntonioNeural",
    "pt-BR-FabioNeural",
    "pt-BR-DonatoNeural",
]

HIGHLIGHT_WORDS = {
    "R$", "KM", "LUCRO", "PREJUÍZO", "PREJUIZO", "RADAR", "GRÁTIS", "GRATIS",
    "PIX", "ACEITAR", "RECUSAR", "FONE", "CHUVA", "GASOLINA", "IFOOD", "UBER",
    "99", "MOTO", "MESCLA", "DIRETO", "DINHEIRO",
}

FALLBACK_VLOGS: Dict[str, Dict[str, str]] = {
    "CORRIDA_PREJUIZO": {
        "title": "Você pagou pra trabalhar nessa corrida",
        "hook_badge": "ALERTA DE PREJUÍZO",
        "hud_rate": "R$ 0,66 / km",
        "hud_verdict": "RECUSAR",
        "hud_subline": "9,2 km • R$ 6,10 • Corrida furada",
        "spoken_script": (
            "Olha essa corrida que acabou de tocar na tela. Seis reais pra rodar quase nove quilômetros. "
            "Se você aceita no susto no meio do trânsito, você paga gasolina pra trabalhar. "
            "Com o Radar Coordinator, ele faz a conta na hora e avisa direto no meu fone: sessenta e seis centavos por quilômetro, recusa! "
            "Quer testar sete dias grátis? Comenta MOTO aqui embaixo."
        ),
        "cta_keyword": "MOTO",
        "caption_hook": "Tocou R$ 6 pra rodar 9 km? Você acabou de pagar pra trabalhar.",
    },
    "AVISO_NO_FONE": {
        "title": "Lucro real por km direto no fone",
        "hook_badge": "NO FONE AO VIVO",
        "hud_rate": "R$ 3,40 / km",
        "hud_verdict": "ACEITAR",
        "hud_subline": "4,2 km • R$ 14,30 • Rota rápida",
        "spoken_script": (
            "No trânsito pesado não dá pra ficar fazendo conta de cabeça olhando pro celular no guidão. "
            "O Radar Coordinator lê a oferta na tela e fala direto no meu fone em menos de um segundo: "
            "três e quarenta o quilômetro, pode aceitar! "
            "Sem risco de bloqueio, sem clique automático. Testa sete dias grátis agora, comenta RADAR!"
        ),
        "cta_keyword": "RADAR",
        "caption_hook": "Chega de arriscar sua segurança fazendo conta no trânsito.",
    },
    "MESCLAGEM_ROTAS": {
        "title": "Dobrou o ganho da hora mesclando rotas",
        "hook_badge": "MESCLAGEM INTELIGENTE",
        "hud_rate": "R$ 4,15 / km",
        "hud_verdict": "ACEITAR",
        "hud_subline": "Rota dupla • Mesma direção • +R$ 24",
        "spoken_script": (
            "Sabe como os caras que fazem trezentos reais no dia trabalham? "
            "Eles não pegam qualquer corrida. Eles mesclam entrega na mesma direção sem atrasar o cliente. "
            "O Radar Coordinator mostra na hora quando a segunda rota encaixa no seu trajeto e compensa no bolso. "
            "Quer liberar o app na sua moto? Comenta MESCLA que eu te mando o link."
        ),
        "cta_keyword": "MESCLA",
        "caption_hook": "Mesclar rotas na mesma direção muda o seu faturamento diário.",
    },
    "CHUVA_E_GASOLINA": {
        "title": "Na chuva só roda corrida que paga bem",
        "hook_badge": "MODO CHUVA ATIVO",
        "hud_rate": "R$ 3,85 / km",
        "hud_verdict": "ACEITAR",
        "hud_subline": "Pista molhada • Tarifa dinâmica",
        "spoken_script": (
            "Asfalto molhado, capa de chuva e gasolina lá em cima. "
            "Nessas horas você não pode errar uma corrida sequer. "
            "Eu deixo o meu mínimo configurado no Radar Coordinator e ele filtra tudo no áudio do capacete. "
            "Abaixo da meta eu nem olho, acima da meta eu lucro pesado. Comenta CHUVA pra testar sete dias grátis!"
        ),
        "cta_keyword": "CHUVA",
        "caption_hook": "Na chuva e com gasolina cara, só aceita corrida acima da sua meta.",
    },
    "TESTE_7_DIAS_GRATIS": {
        "title": "7 dias grátis pra provar na rua",
        "hook_badge": "7 DIAS GRÁTIS",
        "hud_rate": "R$ 3,20 / km",
        "hud_verdict": "ACEITAR",
        "hud_subline": "Depois só R$ 25/semana no PIX",
        "spoken_script": (
            "Não acredita em papo furado? Então faz o teste na prática rodando hoje mesmo. "
            "O Radar Coordinator libera sete dias grátis pra você ver na sua tela quanto cada corrida paga de verdade por quilômetro. "
            "Em duas corridas ruins que ele te livra, o plano semanal de vinte e cinco reais já se pagou. "
            "Comenta QUERO que o link cai no seu Direct agora!"
        ),
        "cta_keyword": "QUERO",
        "caption_hook": "Duas corridas furadas recusadas já pagam o app inteiro.",
    },
}


def get_public_base_url() -> str:
    return os.getenv("PUBLIC_BASE_URL", "https://radar.coreclube333.com").strip().rstrip("/")


def get_generated_dir() -> str:
    preferred = "/var/www/html/assets/generated"
    if os.path.isdir("/var/www/html") and os.access("/var/www/html", os.W_OK):
        os.makedirs(preferred, exist_ok=True)
        return preferred
    local = os.path.join(BASE_DIR, "assets", "generated")
    os.makedirs(local, exist_ok=True)
    return local


def find_media_sources() -> Tuple[List[str], List[str]]:
    """
    Retorna (video_clips, bg_images).
    Se houver vídeos reais (.mp4/.mov) em assets/clips/, eles têm prioridade automática!
    Caso contrário usa as cenas POV HD em assets/reels_bg/.
    """
    clip_dirs = [
        "/var/www/html/assets/clips",
        "/root/jarvis_backend/assets/clips",
        os.path.join(BASE_DIR, "assets", "clips"),
    ]
    bg_dirs = [
        "/var/www/html/assets/reels_bg",
        "/root/jarvis_backend/assets/reels_bg",
        os.path.join(BASE_DIR, "assets", "reels_bg"),
    ]

    clips: List[str] = []
    seen_clips = set()
    for d in clip_dirs:
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                low = f.lower()
                if low.endswith((".mp4", ".mov", ".mkv")) and f not in seen_clips:
                    full = os.path.join(d, f)
                    if os.path.getsize(full) > 50_000:
                        clips.append(full)
                        seen_clips.add(f)

    images: List[str] = []
    seen_imgs = set()
    for d in bg_dirs:
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                low = f.lower()
                if low.endswith((".jpg", ".jpeg", ".png")) and f not in seen_imgs:
                    full = os.path.join(d, f)
                    if os.path.getsize(full) > 20_000:
                        images.append(full)
                        seen_imgs.add(f)

    return clips, images


def is_reels_factory_ready() -> Tuple[bool, str]:
    """Verifica se FFmpeg, Pillow e edge-tts + mídias base estão instalados."""
    if not shutil.which("ffmpeg"):
        return False, "ffmpeg não instalado"
    if not shutil.which("ffprobe"):
        return False, "ffprobe não instalado"
    if Image is None:
        return False, "Pillow não instalado"
    if edge_tts is None:
        return False, "edge-tts não instalado"
    clips, images = find_media_sources()
    if not clips and not images:
        return False, "nenhuma cena encontrada em assets/reels_bg ou assets/clips"
    return True, "ok"


def pick_pillar(preferred: Optional[str] = None) -> str:
    if preferred and preferred.upper() in PILLARS:
        return preferred.upper()
    slot = int(time.time() // 21600)  # troca a cada 6 horas
    return PILLARS[slot % len(PILLARS)]


def generate_vlog_script(pillar: str) -> Tuple[Dict[str, str], str]:
    """Gera roteiro inédito em 1ª pessoa (estilo vlog motoboy) via Gemini ou fallback rico."""
    fallback = dict(FALLBACK_VLOGS.get(pillar, FALLBACK_VLOGS["CORRIDA_PREJUIZO"]))
    plans_url = f"{get_public_base_url()}/#planos"

    default_caption = (
        f"{fallback['caption_hook']}\n\n"
        f"O Radar Coordinator calcula o R$/km real no seu fone em tempo real (iFood, 99 e Uber) — "
        f"sem risco de clique automático.\n\n"
        f"Comenta \"{fallback['cta_keyword']}\" aqui embaixo que eu te mando o link oficial dos 7 dias grátis no Direct!\n"
        f"Ou acesse direto: {plans_url}\n\n"
        "#motoboy #entregador #ifood #ubermoto #99moto #vlogmotoboy #radarcoordinator"
    )
    fallback["caption"] = default_caption

    if ai_generate_text is None or _extract_json_payload is None:
        return fallback, "fallback"

    system_prompt = (
        "Você é um motoboy brasileiro criador de Reels virais no Instagram. "
        "Fale em 1ª pessoa como quem está gravando vlog na rua com câmera no capacete. "
        "Tom real, direto, ritmo rápido de retenção nos 2 primeiros segundos, zero clichê corporativo. "
        "Produto real: Radar Coordinator (app Android que calcula R$/km em tempo real e avisa por voz no fone de ouvido, "
        "leitura passiva sem clique automático, 7 dias grátis, planos Semanal R$ 25 no PIX, Mensal R$ 99,90, Anual R$ 650). "
        "Responda EXCLUSIVAMENTE com um objeto JSON válido."
    )
    user_prompt = (
        f"Crie 1 roteiro inédito de Reels Vlog focado no pilar: {pillar}.\n"
        "Retorne JSON com exatamente estas chaves:\n"
        "{\n"
        '  "title": "título curto até 42 caracteres",\n'
        '  "hook_badge": "etiqueta curta maiúscula até 22 caracteres (ex: ALERTA DE PREJUÍZO)",\n'
        '  "hud_rate": "valor por km realista no formato R$ 3,40 / km ou R$ 0,68 / km",\n'
        '  "hud_verdict": "ACEITAR ou RECUSAR",\n'
        '  "hud_subline": "detalhe curto até 32 caracteres (ex: 4,5 km • R$ 15,30 • iFood)",\n'
        '  "spoken_script": "texto falado em português do Brasil, 40 a 58 palavras (16 a 22 segundos), SEM emojis, SEM hashtags, SEM URLs, escrevendo números de forma natural para narração, terminando chamando pra comentar a palavra-chave",\n'
        '  "caption_hook": "primeira frase forte da legenda até 110 caracteres",\n'
        '  "cta_keyword": "uma palavra entre MOTO, RADAR, CHUVA, MESCLA, QUERO"\n'
        "}"
    )

    res = ai_generate_text(
        system_prompt=system_prompt,
        user_prompt=user_prompt,
        fast=False,
        json_mode=True,
        temperature=0.82,
    )
    if not res.get("ok") or not res.get("text"):
        logger.warning(f"IA indisponível ({res.get('error')}), usando roteiro fallback.")
        return fallback, "fallback"

    try:
        parsed = _extract_json_payload(res["text"])
        if not isinstance(parsed, dict):
            raise ValueError("JSON não é objeto")

        spoken = re.sub(r"\s+", " ", str(parsed.get("spoken_script") or "")).strip()
        # Remove eventuais emojis ou hashtags da fala
        spoken = re.sub(r"[#@]\w+", "", spoken).strip()
        if len(spoken.split()) < 22:
            raise ValueError("spoken_script curto demais")

        verdict = str(parsed.get("hud_verdict") or fallback["hud_verdict"]).upper().strip()
        if verdict not in ("ACEITAR", "RECUSAR"):
            verdict = fallback["hud_verdict"]

        cta_kw = re.sub(r"[^A-Z0-9]", "", str(parsed.get("cta_keyword") or fallback["cta_keyword"]).upper())
        if cta_kw not in ("MOTO", "RADAR", "CHUVA", "MESCLA", "QUERO", "LINK"):
            cta_kw = fallback["cta_keyword"]

        caption_hook = str(parsed.get("caption_hook") or fallback["caption_hook"]).strip()
        data = {
            "title": str(parsed.get("title") or fallback["title"]).strip()[:60],
            "hook_badge": str(parsed.get("hook_badge") or fallback["hook_badge"]).upper().strip()[:26],
            "hud_rate": str(parsed.get("hud_rate") or fallback["hud_rate"]).strip()[:20],
            "hud_verdict": verdict,
            "hud_subline": str(parsed.get("hud_subline") or fallback["hud_subline"]).strip()[:36],
            "spoken_script": spoken,
            "cta_keyword": cta_kw,
            "caption": (
                f"{caption_hook}\n\n"
                f"O Radar Coordinator calcula o R$/km real e avisa direto no seu fone antes de você aceitar no iFood, 99 ou Uber.\n\n"
                f"Comenta \"{cta_kw}\" aqui embaixo que eu te mando o link dos 7 dias grátis no Direct agora!\n"
                f"Ou acesse direto: {plans_url}\n\n"
                "#motoboy #entregador #ifood #ubermoto #99moto #vlogmotoboy #radarcoordinator"
            ),
        }
        return data, str(res.get("provider") or "gemini")
    except Exception as exc:
        logger.warning(f"Erro ao interpretar roteiro da IA ({exc}), usando fallback.")
        return fallback, "fallback"


async def _synthesize_edge_tts(
    text: str,
    out_mp3: str,
    voice: str,
    rate: str = "+8%",
) -> List[Tuple[float, float, str]]:
    """Gera áudio MP3 neural via edge-tts e retorna lista de (start_s, end_s, word)."""
    sig = inspect.signature(edge_tts.Communicate.__init__)
    kwargs: Dict[str, Any] = {"text": text, "voice": voice, "rate": rate}
    if "boundary" in sig.parameters:
        kwargs["boundary"] = "WordBoundary"

    communicator = edge_tts.Communicate(**kwargs)
    word_events: List[Tuple[float, float, str]] = []
    sentence_events: List[Tuple[float, float, str]] = []

    with open(out_mp3, "wb") as audio_file:
        async for chunk in communicator.stream():
            ctype = chunk.get("type")
            if ctype == "audio":
                audio_file.write(chunk["data"])
            elif ctype == "WordBoundary":
                start_s = float(chunk.get("offset", 0)) / 10_000_000.0
                dur_s = float(chunk.get("duration", 0)) / 10_000_000.0
                wtext = str(chunk.get("text") or "").strip()
                if wtext:
                    word_events.append((start_s, start_s + max(dur_s, 0.12), wtext))
            elif ctype == "SentenceBoundary":
                start_s = float(chunk.get("offset", 0)) / 10_000_000.0
                dur_s = float(chunk.get("duration", 0)) / 10_000_000.0
                stext = str(chunk.get("text") or "").strip()
                if stext:
                    sentence_events.append((start_s, start_s + max(dur_s, 0.4), stext))

    if word_events:
        return word_events

    # Fallback: divide sentenças proporcionalmente caso o serviço retorne só SentenceBoundary
    if sentence_events:
        derived: List[Tuple[float, float, str]] = []
        for s_start, s_end, s_text in sentence_events:
            words = s_text.split()
            if not words:
                continue
            total_chars = sum(max(len(w), 2) for w in words)
            cur = s_start
            span = max(s_end - s_start, 0.3)
            for w in words:
                w_dur = span * (max(len(w), 2) / total_chars)
                derived.append((cur, cur + w_dur, w))
                cur += w_dur
        return derived

    return []


def synthesize_voiceover(text: str, out_mp3: str) -> Tuple[List[Tuple[float, float, str]], str]:
    """Tenta vozes brasileiras neurais em ordem com fallback automático."""
    slot = int(time.time() // 21600)
    ordered = BR_VOICES[slot % len(BR_VOICES):] + BR_VOICES[: slot % len(BR_VOICES)]
    last_err = None
    for voice in ordered:
        try:
            words = asyncio.run(_synthesize_edge_tts(text, out_mp3, voice=voice, rate="+8%"))
            if os.path.isfile(out_mp3) and os.path.getsize(out_mp3) > 5_000:
                return words, voice
        except Exception as exc:
            last_err = exc
            logger.warning(f"Falha na voz {voice}: {exc}")
    raise RuntimeError(f"Falha ao sintetizar voz brasileira via edge-tts: {last_err}")


def probe_duration(media_path: str) -> float:
    cmd = [
        "ffprobe",
        "-v", "error",
        "-show_entries", "format=duration",
        "-of", "default=noprint_wrappers=1:nokey=1",
        media_path,
    ]
    out = subprocess.check_output(cmd, text=True, timeout=15).strip()
    return max(float(out), 1.0)


def _fmt_ass_time(sec: float) -> str:
    sec = max(0.0, sec)
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = sec % 60.0
    cs = int(round((s - int(s)) * 100))
    si = int(s)
    if cs >= 100:
        cs = 0
        si += 1
    return f"{h}:{m:02d}:{si:02d}.{cs:02d}"


def _style_ass_chunk(words: List[str]) -> str:
    styled_parts: List[str] = []
    for w in words:
        upper_w = w.upper()
        clean = re.sub(r"[^A-Z0-9$ÁÉÍÓÚÂÊÔÃÕÇ]", "", upper_w)
        # Escapa chaves reservadas do formato ASS
        safe_w = upper_w.replace("{", "").replace("}", "").replace("\\", "")
        if clean in HIGHLIGHT_WORDS or "R$" in upper_w or any(ch.isdigit() for ch in clean):
            # Verde neon Radar (#00E676 -> BGR &H0076E600&)
            styled_parts.append(r"{\c&H0076E600&}" + safe_w + r"{\c&H00FFFFFF&}")
        else:
            styled_parts.append(safe_w)
    return " ".join(styled_parts)


def build_ass_subtitles(
    word_timings: List[Tuple[float, float, str]],
    full_text: str,
    total_duration: float,
    out_ass_path: str,
) -> None:
    """Cria legendas dinâmicas estilo Reels/TikTok (2-3 palavras por bloco, fonte negrito grande)."""
    if not word_timings:
        raw_words = full_text.split()
        if raw_words:
            step = max((total_duration - 0.3) / len(raw_words), 0.15)
            word_timings = [
                (i * step, (i + 1) * step, w)
                for i, w in enumerate(raw_words)
            ]

    chunks: List[Tuple[float, float, List[str]]] = []
    cur_words: List[str] = []
    cur_start = 0.0
    cur_end = 0.0
    cur_chars = 0

    for w_start, w_end, w_text in word_timings:
        if not cur_words:
            cur_start = w_start
        will_exceed = (len(cur_words) >= 3) or (cur_chars + len(w_text) > 17)
        if cur_words and will_exceed:
            chunks.append((cur_start, max(cur_end, w_start), cur_words))
            cur_words = [w_text]
            cur_start = w_start
            cur_end = w_end
            cur_chars = len(w_text)
        else:
            cur_words.append(w_text)
            cur_end = w_end
            cur_chars += len(w_text) + 1

        if w_text.endswith((".", "!", "?", ":")):
            chunks.append((cur_start, cur_end, cur_words))
            cur_words = []
            cur_chars = 0

    if cur_words:
        chunks.append((cur_start, min(cur_end + 0.25, total_duration), cur_words))

    header = (
        "[Script Info]\n"
        "ScriptType: v4.00+\n"
        f"PlayResX: {VIDEO_W}\n"
        f"PlayResY: {VIDEO_H}\n"
        "WrapStyle: 2\n"
        "ScaledBorderAndShadow: yes\n\n"
        "[V4+ Styles]\n"
        "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, "
        "Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, "
        "Alignment, MarginL, MarginR, MarginV, Encoding\n"
        "Style: ReelsCap,DejaVu Sans,54,&H00FFFFFF,&H0000FFFF,&H00080A0C,&H90000000,"
        "-1,0,0,0,100,100,1,0,1,6,2,2,42,42,355,1\n\n"
        "[Events]\n"
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    )

    lines = [header]
    for idx, (c_start, c_end, words) in enumerate(chunks):
        if idx + 1 < len(chunks):
            next_start = chunks[idx + 1][0]
            c_end = min(c_end + 0.08, next_start)
        if c_end <= c_start:
            c_end = c_start + 0.18
        styled = _style_ass_chunk(words)
        lines.append(
            f"Dialogue: 0,{_fmt_ass_time(c_start)},{_fmt_ass_time(c_end)},ReelsCap,,0,0,0,,{styled}\n"
        )

    with open(out_ass_path, "w", encoding="utf-8") as f:
        f.writelines(lines)


def _load_font(size: int, bold: bool = True):
    candidates = (
        [
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
            "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf",
            "/usr/share/fonts/truetype/freefont/FreeSansBold.ttf",
        ]
        if bold
        else [
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
            "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf",
        ]
    )
    for path in candidates:
        if os.path.isfile(path):
            try:
                return ImageFont.truetype(path, size=size)
            except Exception:
                continue
    return ImageFont.load_default()


def build_hud_overlay_png(script_data: Dict[str, str], out_png: str) -> None:
    """
    Desenha overlay RGBA 720x1280 nítido com:
      - Vinheta escura sutil no topo e rodapé para leitura perfeita
      - Pílula ao vivo RADAR COORDINATOR
      - Cartão flutuante tático com R$/km + badge ACEITAR (verde) ou RECUSAR (vermelho)
      - Barra de CTA segura acima dos botões do Instagram Reels
    """
    img = Image.new("RGBA", (VIDEO_W, VIDEO_H), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)

    # Gradiente superior suave (0..360)
    for y in range(0, 360):
        alpha = int(175 * (1.0 - y / 360.0) ** 1.4)
        draw.line([(0, y), (VIDEO_W, y)], fill=(5, 10, 14, alpha))

    # Gradiente inferior suave (820..1280)
    for y in range(820, VIDEO_H):
        t = (y - 820) / float(VIDEO_H - 820)
        alpha = int(195 * (t ** 1.3))
        draw.line([(0, y), (VIDEO_W, y)], fill=(5, 10, 14, alpha))

    is_accept = script_data.get("hud_verdict", "ACEITAR").upper() == "ACEITAR"
    accent = (0, 230, 118, 255) if is_accept else (255, 69, 58, 255)
    accent_soft = (0, 230, 118, 42) if is_accept else (255, 69, 58, 42)

    font_tag = _load_font(20, bold=True)
    font_rate = _load_font(48, bold=True)
    font_verdict = _load_font(22, bold=True)
    font_sub = _load_font(21, bold=False)
    font_cta = _load_font(24, bold=True)
    font_url = _load_font(20, bold=False)

    # 1. Pílula superior AO VIVO + Hook Badge
    badge_text = f"● RADAR AO VIVO  •  {script_data.get('hook_badge', 'LUCRO REAL')}"
    bbox = draw.textbbox((0, 0), badge_text, font=font_tag)
    tw = bbox[2] - bbox[0]
    pill_w = min(VIDEO_W - 64, tw + 44)
    pill_x = (VIDEO_W - pill_w) // 2
    pill_y = 66
    draw.rounded_rectangle(
        [pill_x, pill_y, pill_x + pill_w, pill_y + 42],
        radius=21,
        fill=(10, 18, 24, 215),
        outline=accent,
        width=2,
    )
    draw.text((pill_x + 22, pill_y + 9), badge_text, font=font_tag, fill=(235, 255, 245, 255))

    # 2. Cartão Flutuante Tático do Radar Coordinator (y=124..284)
    card_l, card_t, card_r, card_b = 34, 124, VIDEO_W - 34, 286
    draw.rounded_rectangle(
        [card_l, card_t, card_r, card_b],
        radius=26,
        fill=(10, 16, 22, 224),
        outline=accent,
        width=3,
    )
    # Brilho interno suave no topo do cartão
    draw.rounded_rectangle(
        [card_l + 6, card_t + 6, card_r - 6, card_t + 54],
        radius=20,
        fill=accent_soft,
    )

    # Ícone de radar minimalista à esquerda
    cx, cy = card_l + 58, card_t + 81
    for r in (36, 24, 12):
        draw.ellipse([cx - r, cy - r, cx + r, cy + r], outline=accent, width=2)
    draw.line([(cx - 38, cy), (cx + 38, cy)], fill=(accent[0], accent[1], accent[2], 130), width=1)
    draw.line([(cx, cy - 38), (cx, cy + 38)], fill=(accent[0], accent[1], accent[2], 130), width=1)
    draw.line([(cx, cy), (cx + 24, cy - 24)], fill=accent, width=3)
    draw.ellipse([cx - 4, cy - 4, cx + 4, cy + 4], fill=accent)

    # Valor R$/km + sublinha
    rate_text = script_data.get("hud_rate", "R$ 3,40 / km")
    sub_text = script_data.get("hud_subline", "Cálculo automático no fone")
    draw.text((card_l + 114, card_t + 30), rate_text, font=font_rate, fill=(255, 255, 255, 255))
    draw.text((card_l + 114, card_t + 96), sub_text, font=font_sub, fill=(200, 218, 226, 240))

    # Pílula de decisão (ACEITAR / RECUSAR) à direita
    verdict_text = script_data.get("hud_verdict", "ACEITAR").upper()
    v_box = draw.textbbox((0, 0), verdict_text, font=font_verdict)
    vw = v_box[2] - v_box[0]
    vp_w = max(126, vw + 30)
    vp_r = card_r - 20
    vp_l = vp_r - vp_w
    vp_t = card_t + 36
    vp_b = vp_t + 44
    draw.rounded_rectangle([vp_l, vp_t, vp_r, vp_b], radius=22, fill=accent)
    text_color = (6, 16, 10, 255) if is_accept else (255, 255, 255, 255)
    draw.text((vp_l + (vp_w - vw) // 2, vp_t + 9), verdict_text, font=font_verdict, fill=text_color)

    # 3. Barra de CTA segura (y=1025..1128, acima dos controles do Instagram Reels)
    cta_kw = script_data.get("cta_keyword", "MOTO")
    cta_main = f'7 DIAS GRÁTIS  •  COMENTE "{cta_kw}"'
    c_box = draw.textbbox((0, 0), cta_main, font=font_cta)
    cw = c_box[2] - c_box[0]
    cta_w = min(VIDEO_W - 60, cw + 52)
    cta_x = (VIDEO_W - cta_w) // 2
    cta_y = 1022
    draw.rounded_rectangle(
        [cta_x, cta_y, cta_x + cta_w, cta_y + 52],
        radius=26,
        fill=(0, 214, 108, 238),
    )
    draw.text((cta_x + (cta_w - cw) // 2, cta_y + 12), cta_main, font=font_cta, fill=(6, 18, 12, 255))

    domain_text = get_public_base_url().replace("https://", "").replace("http://", "")
    d_box = draw.textbbox((0, 0), domain_text, font=font_url)
    dw = d_box[2] - d_box[0]
    draw.text(((VIDEO_W - dw) // 2, cta_y + 62), domain_text, font=font_url, fill=(225, 240, 235, 230))

    img.save(out_png, "PNG")


def _render_from_video_clips(
    clips: List[str],
    total_duration: float,
    hud_png: str,
    ass_path: str,
    voice_mp3: str,
    out_mp4: str,
    work_dir: str,
) -> None:
    """Monta Reels usando vídeos reais (.mp4) da pasta assets/clips/ (pronto para evoluir com vídeos reais ou Veo)."""
    shuffled = list(clips)
    random.shuffle(shuffled)
    concat_file = os.path.join(work_dir, "clips_concat.txt")
    norm_paths: List[str] = []

    remaining = total_duration + 0.5
    idx = 0
    while remaining > 0.2 and idx < 12:
        src = shuffled[idx % len(shuffled)]
        seg_out = os.path.join(work_dir, f"seg_{idx:02d}.mp4")
        seg_dur = min(remaining, 6.0)
        cmd = [
            "ffmpeg", "-y",
            "-stream_loop", "-1",
            "-i", src,
            "-t", f"{seg_dur:.2f}",
            "-vf", (
                f"scale={VIDEO_W}:{VIDEO_H}:force_original_aspect_ratio=increase,"
                f"crop={VIDEO_W}:{VIDEO_H},fps={VIDEO_FPS},eq=brightness=-0.05:contrast=1.08"
            ),
            "-an",
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p",
            seg_out,
        ]
        subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=90)
        norm_paths.append(seg_out)
        remaining -= seg_dur
        idx += 1

    with open(concat_file, "w", encoding="utf-8") as f:
        for p in norm_paths:
            f.write(f"file '{p}'\n")

    bg_video = os.path.join(work_dir, "bg_merged.mp4")
    subprocess.run(
        [
            "ffmpeg", "-y",
            "-f", "concat", "-safe", "0", "-i", concat_file,
            "-c", "copy", bg_video,
        ],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=60,
    )

    _finalize_mux(bg_video, hud_png, ass_path, voice_mp3, total_duration, out_mp4)


def _render_from_pov_scenes(
    images: List[str],
    total_duration: float,
    hud_png: str,
    ass_path: str,
    voice_mp3: str,
    out_mp4: str,
    work_dir: str,
) -> None:
    """Anima 3-4 cenas POV realistas com cortes rápidos estilo vlog + movimento suave Ken Burns."""
    # Rotaciona a cena de abertura para cada Reels parecer inédito no feed
    offset = int(time.time() // 21600) % len(images)
    ordered = images[offset:] + images[:offset]
    selected = ordered[: min(4, len(ordered))]

    seg_dur = (total_duration + 0.45) / len(selected)
    seg_frames = max(int(round(seg_dur * VIDEO_FPS)), 30)

    # Movimentos alternados (zoom-in central, zoom-in direita, zoom-out leve, zoom-in esquerda)
    motions = [
        f"zoompan=z='min(zoom+0.0009,1.14)':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)':d={seg_frames}:s={VIDEO_W}x{VIDEO_H}:fps={VIDEO_FPS}",
        f"zoompan=z='min(zoom+0.0010,1.15)':x='iw*0.56-(iw/zoom/2)':y='ih*0.48-(ih/zoom/2)':d={seg_frames}:s={VIDEO_W}x{VIDEO_H}:fps={VIDEO_FPS}",
        f"zoompan=z='if(lte(zoom,1.0),1.13,max(1.01,zoom-0.0008))':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)':d={seg_frames}:s={VIDEO_W}x{VIDEO_H}:fps={VIDEO_FPS}",
        f"zoompan=z='min(zoom+0.0009,1.14)':x='iw*0.44-(iw/zoom/2)':y='ih*0.52-(ih/zoom/2)':d={seg_frames}:s={VIDEO_W}x{VIDEO_H}:fps={VIDEO_FPS}",
    ]

    seg_paths: List[str] = []
    for idx, img_path in enumerate(selected):
        seg_out = os.path.join(work_dir, f"scene_{idx:02d}.mp4")
        motion = motions[idx % len(motions)]
        # Pre-escala para 960x1706 (muito rápido na CPU e sem perder nitidez no zoompan)
        vf = (
            "scale=960:1706:force_original_aspect_ratio=increase,"
            "crop=960:1706,"
            f"{motion},"
            "eq=brightness=-0.05:contrast=1.07:saturation=1.08,"
            "format=yuv420p"
        )
        cmd = [
            "ffmpeg", "-y",
            "-loop", "1",
            "-i", img_path,
            "-t", f"{seg_dur:.2f}",
            "-vf", vf,
            "-r", str(VIDEO_FPS),
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p",
            "-threads", "2",
            seg_out,
        ]
        subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=120)
        seg_paths.append(seg_out)

    concat_file = os.path.join(work_dir, "scenes_concat.txt")
    with open(concat_file, "w", encoding="utf-8") as f:
        for p in seg_paths:
            f.write(f"file '{p}'\n")

    bg_video = os.path.join(work_dir, "bg_merged.mp4")
    subprocess.run(
        [
            "ffmpeg", "-y",
            "-f", "concat", "-safe", "0", "-i", concat_file,
            "-c", "copy", bg_video,
        ],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=60,
    )

    _finalize_mux(bg_video, hud_png, ass_path, voice_mp3, total_duration, out_mp4)


def _finalize_mux(
    bg_video: str,
    hud_png: str,
    ass_path: str,
    voice_mp3: str,
    total_duration: float,
    out_mp4: str,
) -> None:
    """Sobrepõe HUD + legendas .ass sincronizadas + áudio normalizado no padrão oficial Instagram Reels."""
    # Escapa apenas barras invertidas caso existam (Linux /tmp/... não tem espaços nem ':')
    safe_ass = ass_path.replace("\\", "/")
    filter_complex = (
        f"[0:v][1:v]overlay=0:0[v_hud];"
        f"[v_hud]ass={safe_ass}[v_out]"
    )
    cmd = [
        "ffmpeg", "-y",
        "-i", bg_video,
        "-i", hud_png,
        "-i", voice_mp3,
        "-filter_complex", filter_complex,
        "-map", "[v_out]",
        "-map", "2:a",
        "-af", "loudnorm=I=-14:TP=-1.5:LRA=11,apad=pad_dur=0.45",
        "-t", f"{total_duration + 0.45:.2f}",
        "-c:v", "libx264",
        "-profile:v", "main",
        "-level", "3.1",
        "-preset", "veryfast",
        "-crf", "23",
        "-pix_fmt", "yuv420p",
        "-r", str(VIDEO_FPS),
        "-c:a", "aac",
        "-ar", "44100",
        "-ac", "2",
        "-b:a", "128k",
        "-movflags", "+faststart",
        "-threads", "2",
        out_mp4,
    ]
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=180)


def cleanup_old_reels(generated_dir: str, max_age_days: int = 14) -> None:
    """Remove vídeos reels_*.mp4 antigos (> 14 dias) para manter o disco da VPS sempre limpo."""
    cutoff = time.time() - (max_age_days * 86400)
    try:
        for fname in os.listdir(generated_dir):
            if fname.startswith("reels_") and fname.endswith(".mp4"):
                fpath = os.path.join(generated_dir, fname)
                if os.path.getmtime(fpath) < cutoff:
                    os.remove(fpath)
    except Exception:
        pass


def render_reels_video(pillar: Optional[str] = None) -> Dict[str, Any]:
    """Renderiza um Reels MP4 completo e salva em /var/www/html/assets/generated/."""
    ready, reason = is_reels_factory_ready()
    if not ready:
        return {"success": False, "error": f"Fábrica de Reels não está pronta: {reason}"}

    chosen_pillar = pick_pillar(pillar)
    script_data, ai_provider = generate_vlog_script(chosen_pillar)
    clips, images = find_media_sources()

    work_dir = tempfile.mkdtemp(prefix="radar_reels_")
    try:
        voice_mp3 = os.path.join(work_dir, "voice.mp3")
        ass_path = os.path.join(work_dir, "subs.ass")
        hud_png = os.path.join(work_dir, "hud.png")

        logger.info(f"Sintetizando locução PT-BR ({chosen_pillar})...")
        word_timings, voice_used = synthesize_voiceover(script_data["spoken_script"], voice_mp3)
        audio_dur = probe_duration(voice_mp3)
        logger.info(f"Voz {voice_used} pronta ({audio_dur:.1f}s, {len(word_timings)} palavras marcadas).")

        build_ass_subtitles(word_timings, script_data["spoken_script"], audio_dur, ass_path)
        build_hud_overlay_png(script_data, hud_png)

        generated_dir = get_generated_dir()
        cleanup_old_reels(generated_dir)
        filename = f"reels_{int(time.time())}_{uuid.uuid4().hex[:6]}.mp4"
        out_mp4 = os.path.join(generated_dir, filename)

        if clips:
            logger.info(f"Renderizando Reels com {len(clips)} vídeo(s) real(is) de assets/clips/...")
            _render_from_video_clips(clips, audio_dur, hud_png, ass_path, voice_mp3, out_mp4, work_dir)
            footage_mode = "real_clips"
        else:
            logger.info(f"Renderizando Reels com {len(images)} cena(s) POV HD em Ken Burns...")
            _render_from_pov_scenes(images, audio_dur, hud_png, ass_path, voice_mp3, out_mp4, work_dir)
            footage_mode = "pov_ken_burns"

        if not os.path.isfile(out_mp4) or os.path.getsize(out_mp4) < 80_000:
            return {"success": False, "error": "Arquivo MP4 final inválido ou vazio."}

        size_mb = round(os.path.getsize(out_mp4) / (1024 * 1024), 2)
        public_url = f"{get_public_base_url()}/assets/generated/{filename}"
        logger.info(f"Reels renderizado com sucesso: {public_url} ({size_mb} MB)")

        return {
            "success": True,
            "pillar": chosen_pillar,
            "ai_provider": ai_provider,
            "voice_used": voice_used,
            "footage_mode": footage_mode,
            "duration_seconds": round(audio_dur, 1),
            "size_mb": size_mb,
            "local_path": out_mp4,
            "media_url": public_url,
            "script_data": script_data,
        }
    except Exception as exc:
        logger.exception(f"Falha ao renderizar Reels: {exc}")
        return {"success": False, "error": str(exc)}
    finally:
        shutil.rmtree(work_dir, ignore_errors=True)


def create_and_publish_reels(
    pillar: Optional[str] = None,
    channel: str = "BOTH",
    auto_publish: bool = True,
) -> Dict[str, Any]:
    """Renderiza um Reels completo e publica no Instagram Reels + Facebook Video via MetaOrganicEngine."""
    render = render_reels_video(pillar=pillar)
    if not render.get("success"):
        return render

    from meta_organic_engine import MetaOrganicEngine

    sd = render["script_data"]
    gen = MetaOrganicEngine.generate_organic_post(
        pillar=render["pillar"],
        channel=channel,
        media_url=render["media_url"],
        generate_media=False,
        media_type="video",
        auto_publish=auto_publish,
        custom_title=sd["title"],
        custom_caption=sd["caption"],
        custom_script=sd["spoken_script"],
        custom_cta_keyword=sd["cta_keyword"],
        custom_ai_provider=render["ai_provider"],
    )
    return {
        "success": True,
        "render": {
            "media_url": render["media_url"],
            "duration_seconds": render["duration_seconds"],
            "size_mb": render["size_mb"],
            "voice_used": render["voice_used"],
            "footage_mode": render["footage_mode"],
            "pillar": render["pillar"],
        },
        "post": gen.get("post"),
        "publish_result": gen.get("publish_result"),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="Radar Coordinator - Fábrica Automática de Reels Vlog")
    parser.add_argument("--pillar", default="", help="Pilar opcional (CORRIDA_PREJUIZO, AVISO_NO_FONE, etc.)")
    parser.add_argument("--channel", default="BOTH", choices=["BOTH", "INSTAGRAM", "FACEBOOK"])
    parser.add_argument("--render-only", action="store_true", help="Apenas renderiza o .mp4 sem publicar")
    parser.add_argument("--publish", action="store_true", help="Renderiza e publica agora no Instagram + Facebook")
    args = parser.parse_args()

    if args.render_only and not args.publish:
        res = render_reels_video(pillar=args.pillar or None)
    else:
        auto_pub = args.publish or (os.getenv("META_ORGANIC_AUTO_PUBLISH", "false").strip().lower() == "true")
        res = create_and_publish_reels(
            pillar=args.pillar or None,
            channel=args.channel,
            auto_publish=auto_pub,
        )

    print(json.dumps(res, ensure_ascii=False, indent=2))
    if not res.get("success"):
        sys.exit(1)


if __name__ == "__main__":
    main()
