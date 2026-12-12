#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - FÁBRICA DE REELS "EMPRESA GRANDE" (TELA DIVIDIDA + MESCLAGEM)
# ==============================================================================
# Padrão UGC Split-Screen de alta conversão (estilo agência / Reels virais):
#   - TOPO (35% - 720x448): Influencer falando (vídeo real em assets/influencers/
#     ou apresentador realista em assets/reels_presenter/) + onda de voz ao vivo
#   - DIVISÓRIA CENTRAL: Legendas dinâmicas em negrito sincronizadas palavra a palavra
#   - BASE (65% - 720x832): Demonstração animada em 4 telas com transição swipe:
#       1) Dor: corrida isolada em 1 app só (lucro travado)
#       2) Mesclagem Multi-App ao vivo (iFood + 99/Uber na mesma direção somando R$/km)
#       3) Conta na ponta do lápis (Sem Mesclagem vs Com Radar = +R$/dia no bolso)
#       4) Final Comentário -> Direct automático ("Comenta MESCLA")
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
TOP_H = 448
BOTTOM_H = VIDEO_H - TOP_H  # 832
VIDEO_FPS = 30

# Todos os pilares agora giram em torno do grande diferencial: MESCLAGEM MULTI-APP + LUCRO REAL
PILLARS = [
    "MESCLAGEM_IFOOD_99",
    "MESCLAGEM_DOBRO_LUCRO",
    "MESCLAGEM_SEM_ATRASO",
    "MESCLAGEM_CHUVA_PICO",
    "MESCLAGEM_7_DIAS_GRATIS",
]

# Vozes neurais PT-BR validadas na VPS (AntonioNeural é a mais estável e natural)
BR_VOICES = [
    "pt-BR-AntonioNeural",
    "pt-BR-FabioNeural",
]

HIGHLIGHT_WORDS = {
    "MESCLA", "MESCLAGEM", "MESCLANDO", "MESCLAR", "R$", "KM", "LUCRO",
    "DOBRO", "RADAR", "GRÁTIS", "GRATIS", "PIX", "IFOOD", "UBER", "99",
    "FONE", "BOLSO", "DIREÇÃO", "DIRECAO", "DINHEIRO", "DIRECT",
}

FALLBACK_VLOGS: Dict[str, Dict[str, str]] = {
    "MESCLAGEM_IFOOD_99": {
        "title": "Como a Mesclagem dobra seu ganho por km",
        "single_app": "iFood • 4,8 km",
        "single_val": "R$ 11,50",
        "single_rate": "R$ 2,39 / km",
        "route1_app": "iFood",
        "route1_desc": "Restaurante Centro → Pinheiros",
        "route1_val": "R$ 13,50",
        "route2_app": "99 / Uber",
        "route2_desc": "Entrega mesma rota (+600m)",
        "route2_val": "R$ 15,00",
        "merged_total": "R$ 28,50",
        "merged_km": "5,2 km totais",
        "merged_rate": "R$ 5,48 / km",
        "without_day": "R$ 145 / turno",
        "with_day": "R$ 295 / turno",
        "extra_gain": "+R$ 150 A MAIS / DIA",
        "spoken_script": (
            "Enquanto a maioria dos motoboys roda um aplicativo só ganhando dois reais o quilômetro, "
            "quem faz trezentos reais no dia usa mesclagem inteligente. "
            "Olha isso na prática: tocou treze e cinquenta no iFood e quinze reais na 99 indo pro mesmo bairro. "
            "O Radar Coordinator cruza as duas rotas em um segundo e avisa no seu fone: vinte e oito e cinquenta em cinco quilômetros, mais de cinco reais o km! "
            "Quer testar sete dias grátis na sua moto? Comenta MESCLA aqui embaixo que o link cai no seu Direct."
        ),
        "cta_keyword": "MESCLA",
        "caption_hook": "Rodar 1 app só trava seu lucro. Olha o que a Mesclagem faz em 5 km:",
    },
    "MESCLAGEM_DOBRO_LUCRO": {
        "title": "Mesma gasolina, o dobro de dinheiro no bolso",
        "single_app": "Uber Flash • 5,4 km",
        "single_val": "R$ 12,00",
        "single_rate": "R$ 2,22 / km",
        "route1_app": "Uber",
        "route1_desc": "Coleta Paulista → Vila Mariana",
        "route1_val": "R$ 14,00",
        "route2_app": "iFood",
        "route2_desc": "Pedido na mesma avenida (+500m)",
        "route2_val": "R$ 16,50",
        "merged_total": "R$ 30,50",
        "merged_km": "5,9 km totais",
        "merged_rate": "R$ 5,17 / km",
        "without_day": "R$ 150 / turno",
        "with_day": "R$ 310 / turno",
        "extra_gain": "+R$ 160 A MAIS / DIA",
        "spoken_script": (
            "Você gasta a mesma gasolina e o mesmo tempo na rua, mas pode botar o dobro no bolso hoje mesmo. "
            "O segredo não é correr mais, é mesclar duas entregas na mesma avenida sem desviar rota. "
            "O Radar Coordinator lê iFood, 99 e Uber ao mesmo tempo e fala no seu fone quando a segunda corrida encaixa perfeita: trinta reais em menos de seis quilômetros! "
            "Sem clique automático, sem risco de bloqueio. Comenta MESCLA que eu te mando sete dias grátis no Direct."
        ),
        "cta_keyword": "MESCLA",
        "caption_hook": "Mesma moto, mesma gasolina, o dobro de lucro com Mesclagem Multi-App.",
    },
    "MESCLAGEM_SEM_ATRASO": {
        "title": "Mesclagem segura sem atrasar e sem cair nota",
        "single_app": "99 Entrega • 4,5 km",
        "single_val": "R$ 10,80",
        "single_rate": "R$ 2,40 / km",
        "route1_app": "99",
        "route1_desc": "Coleta Moema → Brooklin",
        "route1_val": "R$ 12,50",
        "route2_app": "iFood",
        "route2_desc": "Mesmo corredor (+450m desvio)",
        "route2_val": "R$ 14,50",
        "merged_total": "R$ 27,00",
        "merged_km": "4,9 km totais",
        "merged_rate": "R$ 5,51 / km",
        "without_day": "R$ 140 / turno",
        "with_day": "R$ 285 / turno",
        "extra_gain": "+R$ 145 A MAIS / DIA",
        "spoken_script": (
            "Muita gente tem medo de mesclar entrega e tomar atraso no aplicativo. "
            "O problema é fazer conta de cabeça no meio do trânsito. "
            "O Radar Coordinator calcula o desvio real em metros e só libera no seu fone quando as duas entregas vão pro mesmo corredor, pagando mais de cinco reais o quilômetro. "
            "Duas entregas em cinco quilômetros, vinte e sete reais no bolso sem estresse. Comenta RADAR pra liberar sete dias grátis."
        ),
        "cta_keyword": "RADAR",
        "caption_hook": "Mesclar no chutômetro dá atraso. Com cálculo em metros no fone, dá lucro limpo.",
    },
    "MESCLAGEM_CHUVA_PICO": {
        "title": "Horário de pico + Mesclagem = R$ 6 por km",
        "single_app": "iFood Pico • 5,0 km",
        "single_val": "R$ 14,00",
        "single_rate": "R$ 2,80 / km",
        "route1_app": "iFood",
        "route1_desc": "Almoço Centro → Bela Vista",
        "route1_val": "R$ 16,00",
        "route2_app": "Uber",
        "route2_desc": "Pacote na mesma rua (+550m)",
        "route2_val": "R$ 17,00",
        "merged_total": "R$ 33,00",
        "merged_km": "5,4 km totais",
        "merged_rate": "R$ 6,11 / km",
        "without_day": "R$ 165 / turno",
        "with_day": "R$ 340 / turno",
        "extra_gain": "+R$ 175 A MAIS / DIA",
        "spoken_script": (
            "No horário de pico e na chuva é onde você faz o dinheiro da semana inteira, mas só se souber filtrar. "
            "Olha essa combinação que o Radar Coordinator pegou: dezesseis reais no iFood mais dezessete na Uber indo pro mesmo destino. "
            "Trinta e três reais em cinco quilômetros, passando de seis reais o quilômetro direto no aviso do fone! "
            "Quer testar sete dias grátis hoje? Comenta CHUVA aqui embaixo que eu mando o link no Direct."
        ),
        "cta_keyword": "CHUVA",
        "caption_hook": "No pico e na chuva, 1 mesclagem certa paga mais que 3 corridas comuns.",
    },
    "MESCLAGEM_7_DIAS_GRATIS": {
        "title": "1 única mesclagem já paga o app da semana toda",
        "single_app": "Corrida comum • 5,1 km",
        "single_val": "R$ 11,20",
        "single_rate": "R$ 2,19 / km",
        "route1_app": "iFood",
        "route1_desc": "Entrega 1 → Zona Sul",
        "route1_val": "R$ 15,00",
        "route2_app": "99",
        "route2_desc": "Entrega 2 mesma via (+400m)",
        "route2_val": "R$ 14,00",
        "merged_total": "R$ 29,00",
        "merged_km": "5,3 km totais",
        "merged_rate": "R$ 5,47 / km",
        "without_day": "R$ 140 / turno",
        "with_day": "R$ 290 / turno",
        "extra_gain": "+R$ 150 A MAIS / DIA",
        "spoken_script": (
            "Faz essa conta rápida comigo: o plano semanal do Radar Coordinator custa vinte e cinco reais no PIX. "
            "Em uma única mesclagem de duas rotas na mesma direção que ele avisa no seu fone, você já tira vinte e nove reais em cinco quilômetros. "
            "O app se paga na primeira hora do turno e ainda te dá sete dias grátis pra testar na rua antes de pagar um centavo. "
            "Comenta QUERO aqui embaixo que eu te mando o acesso agora no Direct!"
        ),
        "cta_keyword": "QUERO",
        "caption_hook": "1 mesclagem inteligente já paga a semana inteira do app. Teste 7 dias grátis:",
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


def find_top_media_sources() -> Tuple[List[str], List[str]]:
    """
    Busca vídeos reais de influencer (assets/influencers/) com prioridade máxima.
    Caso não existam ainda, usa os apresentadores realistas (assets/reels_presenter/)
    ou cenas POV (assets/reels_bg/).
    """
    inf_dirs = [
        "/var/www/html/assets/influencers",
        "/root/jarvis_backend/assets/influencers",
        os.path.join(BASE_DIR, "assets", "influencers"),
    ]
    pres_dirs = [
        "/var/www/html/assets/reels_presenter",
        "/root/jarvis_backend/assets/reels_presenter",
        os.path.join(BASE_DIR, "assets", "reels_presenter"),
        "/var/www/html/assets/reels_bg",
        "/root/jarvis_backend/assets/reels_bg",
        os.path.join(BASE_DIR, "assets", "reels_bg"),
    ]

    influencer_videos: List[str] = []
    seen_v = set()
    for d in inf_dirs:
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                low = f.lower()
                if low.endswith((".mp4", ".mov", ".mkv")) and f not in seen_v:
                    full = os.path.join(d, f)
                    if os.path.getsize(full) > 50_000:
                        influencer_videos.append(full)
                        seen_v.add(f)

    presenter_images: List[str] = []
    seen_i = set()
    for d in pres_dirs:
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                low = f.lower()
                if low.endswith((".jpg", ".jpeg", ".png")) and f not in seen_i:
                    full = os.path.join(d, f)
                    if os.path.getsize(full) > 20_000:
                        presenter_images.append(full)
                        seen_i.add(f)

    return influencer_videos, presenter_images


def is_reels_factory_ready() -> Tuple[bool, str]:
    if not shutil.which("ffmpeg"):
        return False, "ffmpeg não instalado"
    if not shutil.which("ffprobe"):
        return False, "ffprobe não instalado"
    if Image is None:
        return False, "Pillow não instalado"
    if edge_tts is None:
        return False, "edge-tts não instalado"
    inf_vids, pres_imgs = find_top_media_sources()
    if not inf_vids and not pres_imgs:
        return False, "nenhuma mídia de apresentador encontrada em assets/reels_presenter ou assets/influencers"
    return True, "ok"


def pick_pillar(preferred: Optional[str] = None) -> str:
    if preferred and preferred.upper() in PILLARS:
        return preferred.upper()
    slot = int(time.time() // 21600)
    return PILLARS[slot % len(PILLARS)]


def generate_mesclagem_script(
    pillar: str,
    intelligence_brief: str = "",
) -> Tuple[Dict[str, str], str]:
    """Gera roteiro inédito estilo Influencer UGC focado 100% em Mesclagem Multi-App orientado por dados reais."""
    fallback = dict(FALLBACK_VLOGS.get(pillar, FALLBACK_VLOGS["MESCLAGEM_IFOOD_99"]))
    plans_url = f"{get_public_base_url()}/#planos"

    def _build_caption(hook: str, kw: str, merged_total: str, merged_rate: str) -> str:
        return (
            f"{hook}\n\n"
            f"Com a Mesclagem Inteligente do Radar Coordinator você combina rotas do iFood, 99 e Uber na mesma direção "
            f"(ex.: {merged_total} = {merged_rate}) com aviso direto no fone — sem clique automático e sem risco de bloqueio.\n\n"
            f"Comenta \"{kw}\" aqui embaixo que eu te mando o link dos 7 dias grátis no Direct agora!\n"
            f"Ou acesse direto: {plans_url}\n\n"
            "#motoboy #entregador #ifood #ubermoto #99moto #mesclagem #radarcoordinator"
        )

    fallback["caption"] = _build_caption(
        fallback["caption_hook"],
        fallback["cta_keyword"],
        fallback["merged_total"],
        fallback["merged_rate"],
    )

    if ai_generate_text is None or _extract_json_payload is None:
        return fallback, "fallback"

    system_prompt = (
        "Você é um diretor de growth e criador de conteúdo brasileiro top de marketing de performance (estilo Reels com microfone de lapela). "
        "Você divulga o aplicativo Android Radar Coordinator focado no seu maior diferencial de lucro: "
        "MESCLAGEM INTELIGENTE MULTI-APP (combinar entregas do iFood, 99 e Uber na mesma direção com aviso no fone de ouvido, "
        "calculando o desvio em metros e o R$/km combinado sem clique automático, 7 dias grátis, Semanal R$ 25 no PIX). "
        "Ritmo ágil, prova numérica real, gancho nos 2 primeiros segundos, zero clichê. "
        "Use sempre os dados reais de performance informados para melhorar retenção e comentários. "
        "Responda EXCLUSIVAMENTE com um objeto JSON válido."
    )
    brief_block = f"\nINTELIGÊNCIA DE MERCADO E MÉTRICAS REAIS DA CONTA:\n{intelligence_brief}\n" if intelligence_brief else ""
    user_prompt = (
        f"Crie 1 roteiro inédito de Reels focado no tema: {pillar}.\n"
        f"{brief_block}\n"
        "Retorne JSON com exatamente estas chaves:\n"
        "{\n"
        '  "title": "título curto até 46 chars",\n'
        '  "single_app": "ex: iFood • 4,8 km",\n'
        '  "single_val": "ex: R$ 11,50",\n'
        '  "single_rate": "ex: R$ 2,39 / km",\n'
        '  "route1_app": "iFood ou Uber ou 99",\n'
        '  "route1_desc": "ex: Centro → Pinheiros",\n'
        '  "route1_val": "ex: R$ 13,50",\n'
        '  "route2_app": "99 ou Uber ou iFood (diferente da rota 1)",\n'
        '  "route2_desc": "ex: Mesma direção (+550m)",\n'
        '  "route2_val": "ex: R$ 15,00",\n'
        '  "merged_total": "soma exata de route1_val + route2_val, ex: R$ 28,50",\n'
        '  "merged_km": "ex: 5,2 km totais",\n'
        '  "merged_rate": "ex: R$ 5,48 / km",\n'
        '  "without_day": "ex: R$ 145 / turno",\n'
        '  "with_day": "ex: R$ 295 / turno",\n'
        '  "extra_gain": "ex: +R$ 150 A MAIS / DIA",\n'
        '  "spoken_script": "narração de 46 a 64 palavras (18 a 25 segundos), tom de influenciador falando direto pra câmera, citando os valores reais da mesclagem por extenso natural, SEM emojis, SEM hashtags, SEM URLs, fechando chamando para comentar a palavra-chave",\n'
        '  "caption_hook": "primeira frase forte da legenda até 105 chars",\n'
        '  "cta_keyword": "uma palavra entre MESCLA, MOTO, RADAR, CHUVA, QUERO"\n'
        "}"
    )

    res = ai_generate_text(
        system_prompt=system_prompt,
        user_prompt=user_prompt,
        fast=False,
        json_mode=True,
        temperature=0.78,
    )
    if not res.get("ok") or not res.get("text"):
        logger.warning(f"IA indisponível ({res.get('error')}), usando roteiro fallback de Mesclagem.")
        return fallback, "fallback"

    try:
        parsed = _extract_json_payload(res["text"])
        if not isinstance(parsed, dict):
            raise ValueError("JSON inválido")

        spoken = re.sub(r"\s+", " ", str(parsed.get("spoken_script") or "")).strip()
        spoken = re.sub(r"[#@]\w+", "", spoken).strip()
        if len(spoken.split()) < 26:
            raise ValueError("spoken_script curto demais")

        cta_kw = re.sub(r"[^A-Z0-9]", "", str(parsed.get("cta_keyword") or fallback["cta_keyword"]).upper())
        if cta_kw not in ("MESCLA", "MOTO", "RADAR", "CHUVA", "QUERO", "LINK"):
            cta_kw = fallback["cta_keyword"]

        merged = dict(fallback)
        for k in (
            "title", "single_app", "single_val", "single_rate",
            "route1_app", "route1_desc", "route1_val",
            "route2_app", "route2_desc", "route2_val",
            "merged_total", "merged_km", "merged_rate",
            "without_day", "with_day", "extra_gain", "caption_hook",
        ):
            val = str(parsed.get(k) or "").strip()
            if val:
                merged[k] = val[:44]

        merged["spoken_script"] = spoken
        merged["cta_keyword"] = cta_kw
        merged["caption"] = _build_caption(
            merged["caption_hook"],
            cta_kw,
            merged["merged_total"],
            merged["merged_rate"],
        )
        return merged, str(res.get("provider") or "gemini")
    except Exception as exc:
        logger.warning(f"Erro ao interpretar roteiro ({exc}), usando fallback.")
        return fallback, "fallback"


async def _synthesize_edge_tts(
    text: str,
    out_mp3: str,
    voice: str,
    rate: str = "+9%",
) -> List[Tuple[float, float, str]]:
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
    last_err = None
    for voice in BR_VOICES:
        try:
            words = asyncio.run(_synthesize_edge_tts(text, out_mp3, voice=voice, rate="+9%"))
            if os.path.isfile(out_mp3) and os.path.getsize(out_mp3) > 5_000:
                return words, voice
        except Exception as exc:
            last_err = exc
            logger.warning(f"Falha na voz {voice}: {exc}")
    raise RuntimeError(f"Falha ao sintetizar voz brasileira via edge-tts: {last_err}")


def probe_duration(media_path: str) -> float:
    cmd = [
        "ffprobe", "-v", "error",
        "-show_entries", "format=duration",
        "-of", "default=noprint_wrappers=1:nokey=1",
        media_path,
    ]
    out = subprocess.check_output(cmd, text=True, timeout=15).strip()
    return max(float(out), 1.0)


def has_audio_stream(media_path: str) -> bool:
    cmd = [
        "ffprobe", "-v", "error",
        "-select_streams", "a",
        "-show_entries", "stream=codec_type",
        "-of", "default=noprint_wrappers=1:nokey=1",
        media_path,
    ]
    try:
        out = subprocess.check_output(cmd, text=True, timeout=10).strip()
        return bool(out)
    except Exception:
        return False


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


def _style_split_caption(words: List[str]) -> str:
    """Estilo limpo de empresa grande: texto preto forte na barra branca + destaque verde escuro em valores."""
    styled: List[str] = []
    for w in words:
        safe = w.replace("{", "").replace("}", "").replace("\\", "")
        clean = re.sub(r"[^A-Z0-9$ÁÉÍÓÚÂÊÔÃÕÇ]", "", safe.upper())
        if clean in HIGHLIGHT_WORDS or "R$" in safe.upper() or any(ch.isdigit() for ch in clean):
            # Verde esmeralda forte para contraste alto no fundo branco (#008A45 -> BGR &H00458A00&)
            styled.append(r"{\c&H00458A00&}" + safe + r"{\c&H00121619&}")
        else:
            styled.append(safe)
    return " ".join(styled)


def build_ass_subtitles(
    word_timings: List[Tuple[float, float, str]],
    full_text: str,
    total_duration: float,
    out_ass_path: str,
) -> None:
    """Legendas limpas centralizadas logo abaixo do apresentador (faixa branca y=462..526, padrão Vídeo 2)."""
    if not word_timings:
        raw_words = full_text.split()
        if raw_words:
            step = max((total_duration - 0.3) / len(raw_words), 0.16)
            word_timings = [(i * step, (i + 1) * step, w) for i, w in enumerate(raw_words)]

    chunks: List[Tuple[float, float, List[str]]] = []
    cur_words: List[str] = []
    cur_start = 0.0
    cur_end = 0.0
    cur_chars = 0

    for w_start, w_end, w_text in word_timings:
        if not cur_words:
            cur_start = w_start
        will_exceed = (len(cur_words) >= 3) or (cur_chars + len(w_text) > 19)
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

    # Alignment=8 (topo-centro), MarginV=464 -> posiciona exatamente na faixa limpa abaixo da divisória!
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
        "Style: SplitCap,DejaVu Sans,46,&H00121619,&H00458A00,&H00FFFFFF,&H00000000,"
        "-1,0,0,0,100,100,0,0,1,3,0,8,36,36,464,1\n\n"
        "[Events]\n"
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    )

    lines = [header]
    for idx, (c_start, c_end, words) in enumerate(chunks):
        if idx + 1 < len(chunks):
            c_end = min(c_end + 0.08, chunks[idx + 1][0])
        if c_end <= c_start:
            c_end = c_start + 0.18
        styled = _style_split_caption(words)
        lines.append(
            f"Dialogue: 0,{_fmt_ass_time(c_start)},{_fmt_ass_time(c_end)},SplitCap,,0,0,0,,{styled}\n"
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


def _new_clean_canvas() -> Tuple[Any, Any]:
    """Cria fundo branco moderno estilo empresa grande (#F5F7FA) com leve grid de pontos e barra superior verde."""
    img = Image.new("RGB", (VIDEO_W, BOTTOM_H), (245, 247, 250))
    draw = ImageDraw.Draw(img)
    # Linha fina esmeralda separando o apresentador da área de prova
    draw.rectangle([0, 0, VIDEO_W, 5], fill=(0, 214, 108))
    # Pontilhado sutil fintech
    for x in range(28, VIDEO_W, 36):
        for y in range(110, BOTTOM_H - 90, 36):
            draw.ellipse([x - 1, y - 1, x + 1, y + 1], fill=(224, 230, 238))
    # Rodapé discreto na zona segura acima dos botões do Reels
    domain = get_public_base_url().replace("https://", "").replace("http://", "")
    f_foot = _load_font(19, bold=True)
    bbox = draw.textbbox((0, 0), f"RADAR COORDINATOR  •  {domain}", font=f_foot)
    tw = bbox[2] - bbox[0]
    draw.text(((VIDEO_W - tw) // 2, 650), f"RADAR COORDINATOR  •  {domain}", font=f_foot, fill=(112, 126, 140))
    return img, draw


def _draw_centered_text(draw, text: str, y: int, font, fill, x_left: int = 0, x_right: int = VIDEO_W) -> int:
    bbox = draw.textbbox((0, 0), text, font=font)
    tw = bbox[2] - bbox[0]
    th = bbox[3] - bbox[1]
    x = x_left + ((x_right - x_left) - tw) // 2
    draw.text((x, y), text, font=font, fill=fill)
    return th


def build_mesclagem_storyboard_slides(sd: Dict[str, str], work_dir: str) -> List[str]:
    """
    Gera 4 telas estilo agência grande (720x832) para a metade inferior da tela dividida:
      Slide 1: Dor — corrida isolada em 1 app só
      Slide 2: Mesclagem Multi-App Radar Coordinator (Rota 1 + Rota 2 = R$/km dobrado!)
      Slide 3: Conta na ponta do lápis (+R$/dia em destaque neon lime igual Vídeo 2)
      Slide 4: Prova social Comentário -> Direct automático ("MESCLA")
    """
    slides: List[str] = []

    # ------------------------------------------------------------------
    # SLIDE 1: DOR — 1 APP SÓ (LUCRO TRAVADO)
    # ------------------------------------------------------------------
    img1, d1 = _new_clean_canvas()
    # Cartão escuro centralizado (y=115..595) deixando y=0..100 livre para as legendas
    d1.rounded_rectangle([46, 118, 674, 590], radius=30, fill=(15, 20, 28), outline=(235, 77, 75), width=3)
    # Pill vermelha superior
    d1.rounded_rectangle([146, 146, 574, 192], radius=23, fill=(65, 20, 26), outline=(255, 82, 82), width=2)
    _draw_centered_text(d1, "RODANDO 1 APP SÓ (SEM MESCLAR)", 159, _load_font(19, True), (255, 130, 130), 146, 574)

    _draw_centered_text(d1, sd["single_app"], 226, _load_font(26, False), (185, 198, 212), 46, 674)
    _draw_centered_text(d1, sd["single_val"], 276, _load_font(66, True), (255, 255, 255), 46, 674)

    d1.line([(96, 376), (624, 376)], fill=(42, 52, 66), width=2)
    d1.rounded_rectangle([118, 404, 602, 476], radius=24, fill=(235, 64, 52))
    _draw_centered_text(d1, f"{sd['single_rate']}  •  LUCRO TRAVADO", 425, _load_font(26, True), (255, 255, 255), 118, 602)

    _draw_centered_text(d1, "Mesmo trânsito, mesma gasolina...", 508, _load_font(22, False), (170, 184, 198), 46, 674)
    _draw_centered_text(d1, "deixando dinheiro na mesa todo turno.", 538, _load_font(22, True), (255, 195, 113), 46, 674)

    p1 = os.path.join(work_dir, "slide_01_pain.png")
    img1.save(p1, "PNG")
    slides.append(p1)

    # ------------------------------------------------------------------
    # SLIDE 2: A MÁGICA DA MESCLAGEM MULTI-APP (TELA PRINCIPAL DO APP)
    # ------------------------------------------------------------------
    img2, d2 = _new_clean_canvas()
    d2.rounded_rectangle([38, 108, 682, 622], radius=30, fill=(11, 17, 24), outline=(0, 230, 118), width=3)

    # Cabeçalho do Radar Coordinator
    d2.rounded_rectangle([58, 126, 662, 174], radius=16, fill=(16, 36, 32))
    # Bolinha radar verde
    d2.ellipse([76, 140, 96, 160], fill=(0, 230, 118))
    d2.text((108, 138), "RADAR MESCLAGEM MULTI-APP", font=_load_font(20, True), fill=(0, 230, 118))
    d2.rounded_rectangle([534, 134, 648, 166], radius=14, fill=(0, 230, 118))
    _draw_centered_text(d2, "98% MATCH", 141, _load_font(16, True), (8, 20, 14), 534, 648)

    # Cartão Rota 1
    d2.rounded_rectangle([58, 190, 662, 276], radius=18, fill=(22, 31, 43), outline=(48, 64, 82), width=2)
    d2.rounded_rectangle([74, 210, 178, 254], radius=12, fill=(234, 29, 44))
    _draw_centered_text(d2, sd["route1_app"], 221, _load_font(20, True), (255, 255, 255), 74, 178)
    d2.text((194, 206), "ROTA 1 ATIVA", font=_load_font(15, True), fill=(130, 150, 170))
    d2.text((194, 229), sd["route1_desc"][:24], font=_load_font(21, False), fill=(235, 242, 248))
    d2.text((528, 216), sd["route1_val"], font=_load_font(28, True), fill=(255, 255, 255))

    # Conector + MESCLAGEM NA MESMA DIREÇÃO
    d2.rounded_rectangle([144, 286, 576, 324], radius=19, fill=(208, 255, 36))
    _draw_centered_text(d2, "+  MESCLA NA MESMA DIREÇÃO  +", 295, _load_font(18, True), (10, 18, 12), 144, 576)

    # Cartão Rota 2
    d2.rounded_rectangle([58, 334, 662, 420], radius=18, fill=(22, 31, 43), outline=(0, 230, 118), width=2)
    d2.rounded_rectangle([74, 354, 178, 398], radius=12, fill=(255, 196, 0))
    _draw_centered_text(d2, sd["route2_app"][:9], 365, _load_font(19, True), (15, 20, 25), 74, 178)
    d2.text((194, 350), "ROTA 2 COMBINADA", font=_load_font(15, True), fill=(0, 230, 118))
    d2.text((194, 373), sd["route2_desc"][:24], font=_load_font(21, False), fill=(235, 242, 248))
    d2.text((528, 360), sd["route2_val"], font=_load_font(28, True), fill=(0, 230, 118))

    # Bloco TOTAL COMBINADO (Neon Emerald)
    d2.rounded_rectangle([58, 438, 662, 548], radius=22, fill=(0, 220, 112))
    d2.text((84, 452), "TOTAL DA MESCLAGEM", font=_load_font(17, True), fill=(10, 42, 24))
    d2.text((84, 476), sd["merged_total"], font=_load_font(44, True), fill=(6, 18, 12))
    d2.rounded_rectangle([388, 456, 642, 530], radius=18, fill=(10, 20, 16))
    _draw_centered_text(d2, sd["merged_rate"], 466, _load_font(31, True), (0, 245, 130), 388, 642)
    _draw_centered_text(d2, sd["merged_km"], 502, _load_font(17, False), (190, 220, 205), 388, 642)

    # Rodapé aviso por voz no fone
    _draw_centered_text(
        d2,
        'Aviso no fone: "Mesclagem top! Pode aceitar!"',
        568,
        _load_font(21, True),
        (210, 248, 226),
        58,
        662,
    )

    p2 = os.path.join(work_dir, "slide_02_mesclagem.png")
    img2.save(p2, "PNG")
    slides.append(p2)

    # ------------------------------------------------------------------
    # SLIDE 3: CONTA NA PONTA DO LÁPIS (ESTILO INFOGRAFICO VÍDEO 2)
    # ------------------------------------------------------------------
    img3, d3 = _new_clean_canvas()
    _draw_centered_text(d3, "NA PONTA DO LÁPIS (MESMO TURNO)", 122, _load_font(22, True), (95, 110, 126))

    # Card cinza claro: Sem Mesclagem
    d3.rounded_rectangle([52, 168, 668, 258], radius=22, fill=(230, 235, 242), outline=(200, 208, 218), width=2)
    d3.text((82, 198), "Sem Mesclagem (1 app)", font=_load_font(24, False), fill=(85, 96, 110))
    d3.text((430, 194), sd["without_day"], font=_load_font(30, True), fill=(100, 110, 122))

    # Card escuro: Com Radar Mesclagem
    d3.rounded_rectangle([52, 276, 668, 376], radius=22, fill=(14, 20, 28), outline=(0, 220, 112), width=3)
    d3.text((82, 308), "Com Radar Mesclagem", font=_load_font(25, True), fill=(245, 250, 255))
    d3.text((414, 304), sd["with_day"], font=_load_font(32, True), fill=(0, 235, 122))

    # Faixa gigante Neon Lime (impacto visual igual ao "US$ 5.000" do Vídeo 2!)
    d3.rounded_rectangle([52, 404, 668, 516], radius=26, fill=(208, 255, 28))
    _draw_centered_text(d3, sd["extra_gain"], 434, _load_font(44, True), (10, 16, 12), 52, 668)

    # Garantia 7 dias grátis + preço PIX
    d3.rounded_rectangle([76, 540, 644, 608], radius=20, fill=(255, 255, 255), outline=(212, 220, 230), width=2)
    _draw_centered_text(
        d3,
        "7 DIAS GRÁTIS  •  DEPOIS R$ 25/SEMANA NO PIX",
        562,
        _load_font(21, True),
        (18, 26, 36),
        76,
        644,
    )

    p3 = os.path.join(work_dir, "slide_03_math.png")
    img3.save(p3, "PNG")
    slides.append(p3)

    # ------------------------------------------------------------------
    # SLIDE 4: FINAL COMENTÁRIO -> DIRECT AUTOMÁTICO (IGUAL VÍDEO 2)
    # ------------------------------------------------------------------
    img4, d4 = _new_clean_canvas()
    cta_kw = sd.get("cta_keyword", "MESCLA")

    # Banner notificação Direct chegando no topo do card
    d4.rounded_rectangle([52, 118, 668, 218], radius=24, fill=(255, 255, 255), outline=(0, 214, 108), width=3)
    d4.ellipse([76, 140, 132, 196], fill=(10, 22, 20), outline=(0, 230, 118), width=3)
    d4.ellipse([90, 154, 118, 182], outline=(0, 230, 118), width=2)
    d4.ellipse([101, 165, 107, 171], fill=(0, 230, 118))
    d4.text((150, 138), "copiloto_tatico_para_motoboys  •  agora", font=_load_font(19, True), fill=(18, 24, 32))
    d4.text((150, 168), "Te mandei o link dos 7 dias grátis no Direct!", font=_load_font(20, False), fill=(0, 145, 72))

    # Modal de Comentários do Instagram
    d4.rounded_rectangle([52, 240, 668, 608], radius=28, fill=(255, 255, 255), outline=(218, 224, 232), width=2)
    d4.rounded_rectangle([322, 256, 398, 263], radius=3, fill=(205, 212, 220))
    _draw_centered_text(d4, "Comentários", 276, _load_font(22, True), (24, 30, 38), 52, 668)
    d4.line([(52, 314), (668, 314)], fill=(232, 236, 242), width=2)

    # Comentário 1 (usuário comentando a palavra-chave)
    d4.ellipse([78, 338, 128, 388], fill=(30, 41, 59))
    _draw_centered_text(d4, "JM", 352, _load_font(19, True), (255, 255, 255), 78, 128)
    d4.text((146, 338), "joao.motoboy  •  agora", font=_load_font(19, True), fill=(24, 30, 38))
    d4.text((146, 366), cta_kw, font=_load_font(28, True), fill=(0, 155, 78))

    # Comentário 2 (prova social natural)
    d4.ellipse([78, 424, 128, 474], fill=(100, 116, 139))
    _draw_centered_text(d4, "RF", 438, _load_font(19, True), (255, 255, 255), 78, 128)
    d4.text((146, 424), "rafa.entregas  •  3 min", font=_load_font(19, True), fill=(65, 76, 88))
    d4.text((146, 452), "mesclei 2 hoje e deu R$ 31 em 5 km!", font=_load_font(20, False), fill=(85, 96, 110))

    # Caixa de input simulada embaixo
    d4.rounded_rectangle([76, 518, 644, 582], radius=32, fill=(244, 247, 250), outline=(210, 218, 228), width=2)
    d4.text((104, 537), f'Comente "{cta_kw}" para receber o link...', font=_load_font(20, True), fill=(35, 45, 58))
    d4.ellipse([584, 526, 636, 574], fill=(0, 149, 246))
    _draw_centered_text(d4, "↑", 533, _load_font(28, True), (255, 255, 255), 584, 636)

    p4 = os.path.join(work_dir, "slide_04_dm.png")
    img4.save(p4, "PNG")
    slides.append(p4)

    return slides


def _render_top_panel(
    total_duration: float,
    work_dir: str,
    influencer_video_path: Optional[str] = None,
) -> Tuple[str, str]:
    """Renderiza a metade superior (720x448): vídeo real do influencer OU apresentador HD com micro-movimento."""
    out_top = os.path.join(work_dir, "top_panel.mp4")

    if influencer_video_path and os.path.isfile(influencer_video_path):
        src_vid = influencer_video_path
        mode = "custom_influencer_video"
    else:
        inf_vids, pres_imgs = find_top_media_sources()
        if inf_vids:
            slot = int(time.time() // 21600) % len(inf_vids)
            src_vid = inf_vids[slot]
            mode = "influencer_video"
        else:
            src_vid = ""
            slot = int(time.time() // 21600) % len(pres_imgs)
            src_img = pres_imgs[slot]
            mode = "presenter_studio"

    dur_pad = total_duration + 0.55

    if src_vid:
        cmd = [
            "ffmpeg", "-y",
            "-stream_loop", "-1",
            "-i", src_vid,
            "-t", f"{dur_pad:.2f}",
            "-vf", (
                f"scale={VIDEO_W}:{TOP_H}:force_original_aspect_ratio=increase,"
                f"crop={VIDEO_W}:{TOP_H}:(iw-{VIDEO_W})/2:(ih-{TOP_H})*0.25,"
                f"fps={VIDEO_FPS},eq=contrast=1.04:saturation=1.05,format=yuv420p"
            ),
            "-an",
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p",
            "-threads", "2",
            out_top,
        ]
        subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=120)
        return out_top, mode

    # Apresentador foto-realista com zoom suave de câmera + micro movimento orgânico
    frames = max(int(round(dur_pad * VIDEO_FPS)), 60)
    vf = (
        "scale=864:538:force_original_aspect_ratio=increase,"
        "crop=864:538,"
        f"zoompan=z='min(zoom+0.00028,1.10)':x='iw/2-(iw/zoom/2)':y='ih*0.44-(ih/zoom/2)':d={frames}:s={VIDEO_W}x{TOP_H}:fps={VIDEO_FPS},"
        "eq=contrast=1.04:saturation=1.05,format=yuv420p"
    )
    cmd = [
        "ffmpeg", "-y",
        "-loop", "1",
        "-i", src_img,
        "-t", f"{dur_pad:.2f}",
        "-vf", vf,
        "-r", str(VIDEO_FPS),
        "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p",
        "-threads", "2",
        out_top,
    ]
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=120)
    return out_top, mode


def _render_bottom_storyboard(
    slides: List[str],
    total_duration: float,
    work_dir: str,
) -> str:
    """Anima os 4 slides de Mesclagem na parte inferior (720x832) com transição swipe suave."""
    out_bottom = os.path.join(work_dir, "bottom_panel.mp4")
    fade = 0.28
    # Proporções sincronizadas com o ritmo do roteiro: Dor (22%), Mesclagem (36%), Conta (22%), Comentário->DM (20%)
    t1 = max(2.2, total_duration * 0.22)
    t2 = max(3.5, total_duration * 0.36)
    t3 = max(2.2, total_duration * 0.22)
    t4 = max(2.2, total_duration - (t1 + t2 + t3) + 0.65)

    d1 = t1 + fade
    d2 = t2 + fade
    d3 = t3 + fade
    d4 = t4

    off1 = t1
    off2 = t1 + t2
    off3 = t1 + t2 + t3

    filter_complex = (
        f"[0:v]fps={VIDEO_FPS},format=yuv420p,settb=AVTB[v0];"
        f"[1:v]fps={VIDEO_FPS},format=yuv420p,settb=AVTB[v1];"
        f"[2:v]fps={VIDEO_FPS},format=yuv420p,settb=AVTB[v2];"
        f"[3:v]fps={VIDEO_FPS},format=yuv420p,settb=AVTB[v3];"
        f"[v0][v1]xfade=transition=slideup:duration={fade:.2f}:offset={off1:.2f}[x1];"
        f"[x1][v2]xfade=transition=slideup:duration={fade:.2f}:offset={off2:.2f}[x2];"
        f"[x2][v3]xfade=transition=slideup:duration={fade:.2f}:offset={off3:.2f}[vout]"
    )

    cmd = [
        "ffmpeg", "-y",
        "-loop", "1", "-framerate", str(VIDEO_FPS), "-t", f"{d1:.2f}", "-i", slides[0],
        "-loop", "1", "-framerate", str(VIDEO_FPS), "-t", f"{d2:.2f}", "-i", slides[1],
        "-loop", "1", "-framerate", str(VIDEO_FPS), "-t", f"{d3:.2f}", "-i", slides[2],
        "-loop", "1", "-framerate", str(VIDEO_FPS), "-t", f"{d4:.2f}", "-i", slides[3],
        "-filter_complex", filter_complex,
        "-map", "[vout]",
        "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p",
        "-r", str(VIDEO_FPS),
        "-threads", "2",
        out_bottom,
    ]
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=120)
    return out_bottom


def _compose_final_split_screen(
    top_mp4: str,
    bottom_mp4: str,
    audio_path: str,
    ass_path: Optional[str],
    total_duration: float,
    out_mp4: str,
) -> None:
    """Empilha topo + base, adiciona onda de voz em tempo real + legendas sincronizadas + áudio broadcast."""
    ass_filter = ""
    if ass_path and os.path.isfile(ass_path):
        safe_ass = ass_path.replace("\\", "/")
        ass_filter = f",ass={safe_ass}"

    # Onda sonora verde esmeralda transparente ao vivo no canto inferior esquerdo do apresentador
    filter_complex = (
        "[0:v][1:v]vstack=inputs=2[v_stack];"
        "[2:a]asplit=2[a_norm][a_wave];"
        f"[a_wave]showwaves=s=168x28:mode=cline:rate={VIDEO_FPS}:colors=0x00E676,format=rgba,colorkey=0x000000:0.12:0.12[wave];"
        f"[v_stack][wave]overlay=x=24:y={TOP_H - 42}:eof_action=pass{ass_filter}[v_final];"
        "[a_norm]loudnorm=I=-14:TP=-1.5:LRA=11,apad=pad_dur=0.45[a_final]"
    )

    cmd = [
        "ffmpeg", "-y",
        "-i", top_mp4,
        "-i", bottom_mp4,
        "-i", audio_path,
        "-filter_complex", filter_complex,
        "-map", "[v_final]",
        "-map", "[a_final]",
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
    cutoff = time.time() - (max_age_days * 86400)
    try:
        for fname in os.listdir(generated_dir):
            if fname.startswith("reels_") and fname.endswith(".mp4"):
                fpath = os.path.join(generated_dir, fname)
                if os.path.getmtime(fpath) < cutoff:
                    os.remove(fpath)
    except Exception:
        pass


def render_reels_video(
    pillar: Optional[str] = None,
    influencer_video: Optional[str] = None,
    keep_influencer_audio: bool = False,
    output_prefix: str = "reels",
    allow_fal_avatar: bool = True,
) -> Dict[str, Any]:
    """
    Renderiza um Reels 9:16 inteligente focado em MESCLAGEM MULTI-APP:
      1) Consulta o Cérebro de Inteligência (Instagram Insights + Asaas PIX) para escolher o pilar vencedor
      2) Gera roteiro otimizado pelo Gemini + locução PT-BR sincronizada
      3) Se FAL_KEY estiver configurada (e dentro do limite diário), gera VÍDEO REAL DE INFLUENCER
         falando com boca, expressões e gestos sincronizados via fal.ai Kling Avatar v2!
      4) Monta o vídeo final com as 4 telas animadas de Mesclagem + legendas + onda de voz.
    """
    ready, reason = is_reels_factory_ready()
    if not ready and not (influencer_video and os.path.isfile(influencer_video)):
        return {"success": False, "error": f"Fábrica de Reels não está pronta: {reason}"}

    # 1. Cérebro de Inteligência de Marketing (métricas reais Instagram + Asaas)
    strategy_mode = "ROTATION"
    intelligence_brief = ""
    chosen_pillar = pick_pillar(pillar)
    try:
        from marketing_intelligence import choose_next_strategic_brief

        strat = choose_next_strategic_brief(preferred_pillar=pillar)
        chosen_pillar = strat["chosen_pillar"]
        strategy_mode = strat["strategy_mode"]
        intelligence_brief = strat["intelligence_brief"]
        logger.info(f"Cérebro de Marketing escolheu {chosen_pillar} ({strategy_mode}).")
    except Exception as exc:
        logger.warning(f"Cérebro de Marketing em fallback ({exc}).")

    script_data, ai_provider = generate_mesclagem_script(
        chosen_pillar,
        intelligence_brief=intelligence_brief,
    )

    work_dir = tempfile.mkdtemp(prefix="radar_split_reels_")
    try:
        ass_path: Optional[str] = None
        voice_used = "real_human_voice"
        generated_dir = get_generated_dir()

        if influencer_video and os.path.isfile(influencer_video) and keep_influencer_audio and has_audio_stream(influencer_video):
            audio_src = os.path.join(work_dir, "real_voice.wav")
            subprocess.run(
                ["ffmpeg", "-y", "-i", influencer_video, "-vn", "-acodec", "pcm_s16le", "-ar", "44100", "-ac", "2", audio_src],
                check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=60,
            )
            audio_dur = min(probe_duration(audio_src), 45.0)
            logger.info(f"Usando áudio REAL do vídeo do influencer ({audio_dur:.1f}s).")
        else:
            audio_src = os.path.join(work_dir, "voice.mp3")
            ass_path = os.path.join(work_dir, "subs.ass")
            logger.info(f"Sintetizando locução PT-BR de Mesclagem ({chosen_pillar})...")
            word_timings, voice_used = synthesize_voiceover(script_data["spoken_script"], audio_src)
            audio_dur = probe_duration(audio_src)
            logger.info(f"Voz {voice_used} pronta ({audio_dur:.1f}s, {len(word_timings)} palavras marcadas).")
            build_ass_subtitles(word_timings, script_data["spoken_script"], audio_dur, ass_path)

        # 2. Motor Influencer Real (fal.ai Kling Avatar v2) quando FAL_KEY ativa e dentro do limite diário
        resolved_influencer_vid = influencer_video
        fal_meta: Dict[str, Any] = {"used": False, "reason": "não solicitado"}
        if not resolved_influencer_vid and allow_fal_avatar and audio_src.endswith(".mp3"):
            try:
                from fal_avatar_engine import generate_talking_influencer_video
                from marketing_intelligence import can_use_fal_avatar_today, record_fal_generation

                can_fal, fal_reason = can_use_fal_avatar_today()
                fal_meta = {"used": False, "reason": fal_reason}
                if can_fal:
                    _, pres_imgs = find_top_media_sources()
                    if pres_imgs:
                        slot = int(time.time() // 21600) % len(pres_imgs)
                        chosen_presenter = pres_imgs[slot]
                        fal_mp4 = os.path.join(work_dir, "fal_talking_influencer.mp4")
                        fal_res = generate_talking_influencer_video(
                            presenter_image_path=chosen_presenter,
                            voice_mp3_path=audio_src,
                            out_mp4_path=fal_mp4,
                            public_base_url=get_public_base_url(),
                            generated_dir=generated_dir,
                            duration_seconds=audio_dur,
                        )
                        if fal_res.get("ok") and os.path.isfile(fal_mp4):
                            resolved_influencer_vid = fal_mp4
                            record_fal_generation(fal_res.get("model", "kling-avatar-v2"), audio_dur, status="OK")
                            fal_meta = {
                                "used": True,
                                "model": fal_res.get("model"),
                                "elapsed_seconds": fal_res.get("elapsed_seconds"),
                            }
                            logger.info(f"Influencer REAL fal.ai gerado em {fal_res.get('elapsed_seconds')}s!")
                        else:
                            record_fal_generation(fal_res.get("model", "kling-avatar-v2"), 0.0, status="FAILED")
                            fal_meta = {"used": False, "reason": fal_res.get("error", "falha fal.ai")}
                            logger.warning(f"fal.ai indisponível ({fal_meta['reason']}); seguindo com apresentador local.")
            except Exception as exc:
                fal_meta = {"used": False, "reason": str(exc)}
                logger.warning(f"Fallback apresentador local após erro fal.ai: {exc}")

        slides = build_mesclagem_storyboard_slides(script_data, work_dir)
        top_mp4, footage_mode = _render_top_panel(audio_dur, work_dir, influencer_video_path=resolved_influencer_vid)
        if fal_meta.get("used"):
            footage_mode = "fal_kling_avatar_v2_real"
        bottom_mp4 = _render_bottom_storyboard(slides, audio_dur, work_dir)

        cleanup_old_reels(generated_dir)
        filename = f"{output_prefix}_{int(time.time())}_{uuid.uuid4().hex[:6]}.mp4"
        out_mp4 = os.path.join(generated_dir, filename)

        logger.info(f"Compondo Reels final ({footage_mode} + 4 telas de Mesclagem)...")
        _compose_final_split_screen(top_mp4, bottom_mp4, audio_src, ass_path, audio_dur, out_mp4)

        if not os.path.isfile(out_mp4) or os.path.getsize(out_mp4) < 80_000:
            return {"success": False, "error": "Arquivo MP4 final inválido ou vazio."}

        size_mb = round(os.path.getsize(out_mp4) / (1024 * 1024), 2)
        public_url = f"{get_public_base_url()}/assets/generated/{filename}"
        logger.info(f"Reels renderizado com sucesso: {public_url} ({size_mb} MB)")

        return {
            "success": True,
            "pillar": chosen_pillar,
            "strategy_mode": strategy_mode,
            "ai_provider": ai_provider,
            "voice_used": voice_used,
            "footage_mode": footage_mode,
            "fal_ai": fal_meta,
            "duration_seconds": round(audio_dur, 1),
            "size_mb": size_mb,
            "local_path": out_mp4,
            "media_url": public_url,
            "script_data": script_data,
        }
    except Exception as exc:
        logger.exception(f"Falha ao renderizar Reels Tela Dividida: {exc}")
        return {"success": False, "error": str(exc)}
    finally:
        shutil.rmtree(work_dir, ignore_errors=True)


def create_and_publish_reels(
    pillar: Optional[str] = None,
    channel: str = "BOTH",
    auto_publish: bool = True,
    influencer_video: Optional[str] = None,
    keep_influencer_audio: bool = False,
    allow_fal_avatar: bool = True,
) -> Dict[str, Any]:
    render = render_reels_video(
        pillar=pillar,
        influencer_video=influencer_video,
        keep_influencer_audio=keep_influencer_audio,
        allow_fal_avatar=allow_fal_avatar,
    )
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
            "strategy_mode": render.get("strategy_mode"),
            "fal_ai": render.get("fal_ai"),
        },
        "post": gen.get("post"),
        "publish_result": gen.get("publish_result"),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="Radar Coordinator - Fábrica Inteligente de Reels (Mesclagem + fal.ai)")
    parser.add_argument("--pillar", default="", help="Pilar opcional (MESCLAGEM_IFOOD_99, etc.)")
    parser.add_argument("--channel", default="BOTH", choices=["BOTH", "INSTAGRAM", "FACEBOOK"])
    parser.add_argument("--influencer", default="", help="Caminho de um vídeo .mp4 real de influencer para o topo")
    parser.add_argument("--keep-audio", action="store_true", help="Mantém a voz real do vídeo do influencer")
    parser.add_argument("--no-fal", action="store_true", help="Desliga fal.ai neste teste (usa apresentador local grátis)")
    parser.add_argument("--render-only", action="store_true", help="Apenas renderiza o .mp4 sem publicar")
    parser.add_argument("--publish", action="store_true", help="Renderiza e publica agora no Instagram + Facebook")
    args = parser.parse_args()

    inf_path = args.influencer.strip() or None
    if args.render_only and not args.publish:
        res = render_reels_video(
            pillar=args.pillar or None,
            influencer_video=inf_path,
            keep_influencer_audio=args.keep_audio,
            allow_fal_avatar=not args.no_fal,
        )
    else:
        auto_pub = args.publish or (os.getenv("META_ORGANIC_AUTO_PUBLISH", "false").strip().lower() == "true")
        res = create_and_publish_reels(
            pillar=args.pillar or None,
            channel=args.channel,
            auto_publish=auto_pub,
            influencer_video=inf_path,
            keep_influencer_audio=args.keep_audio,
            allow_fal_avatar=not args.no_fal,
        )

    print(json.dumps(res, ensure_ascii=False, indent=2))
    if not res.get("success"):
        sys.exit(1)


if __name__ == "__main__":
    main()
