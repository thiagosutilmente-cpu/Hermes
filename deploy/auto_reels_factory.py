#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - ESTÚDIO V3 (PESQUISA + ELEVENLABS + B-ROLL + CORTES VIVOS)
# ==============================================================================
# Padrão agência profissional 100% automatizado na VPS usando 1 única FAL_KEY:
#   1) Pesquisa + Torneio de 3 Ganchos (CreativeDirectorV3 + Instagram/Asaas Insights)
#   2) Voz Humana Expressiva (ElevenLabs Multilingual v2 via fal.ai, fallback edge-tts)
#   3) Influencer Real Falando (Kling Avatar v2 via fal.ai) + Biblioteca Cinema B-Roll
#   4) Edição Dinâmica em 5 Cortes sincronizados com o áudio:
#        Cut 1: B-Roll em movimento TOPO + Influencer BASE + Banner Amarelo/Preto
#        Cut 2: Influencer TELA CHEIA (jump cut dinâmico) + Legendas amarelas
#        Cut 3: B-Roll escuro em movimento + Cartão translúcido Mesclagem Multi-App
#        Cut 4: Preço antigo RISCADO EM VERMELHO -> R$/km Mesclado + Selo Multiplicador
#        Cut 5: Influencer TELA CHEIA + CTA Amarelo "COMENTE MESCLA" + Seguir perfil
#   5) Trilha sonora sutil de estúdio (112 BPM) + áudio normalizado + Reels Publish
# ==============================================================================

import argparse
import asyncio
import inspect
import json
import logging
import os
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
logger = logging.getLogger("AutoReelsFactoryV3")


def load_env_file() -> None:
    """Carrega variáveis do .env da VPS sem sobrescrever variáveis já exportadas."""
    for path in ("/root/jarvis_backend/.env", os.path.join(BASE_DIR, ".env")):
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

VIDEO_W = 720
VIDEO_H = 1280
VIDEO_FPS = 30

PILLARS = [
    "MESCLAGEM_IFOOD_99",
    "MESCLAGEM_DOBRO_LUCRO",
    "MESCLAGEM_SEM_ATRASO",
    "MESCLAGEM_CHUVA_PICO",
    "MESCLAGEM_7_DIAS_GRATIS",
]

BR_FALLBACK_VOICES = ["pt-BR-AntonioNeural", "pt-BR-FabioNeural"]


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


def get_broll_library_dir() -> str:
    preferred = "/var/www/html/assets/broll_library"
    if os.path.isdir("/var/www/html") and os.access("/var/www/html", os.W_OK):
        os.makedirs(preferred, exist_ok=True)
        return preferred
    local = os.path.join(BASE_DIR, "assets", "broll_library")
    os.makedirs(local, exist_ok=True)
    return local


def find_top_media_sources() -> Tuple[List[str], List[str]]:
    """Retorna (influencer_videos, presenter_images)."""
    inf_dirs = [
        "/var/www/html/assets/influencers",
        "/root/jarvis_backend/assets/influencers",
        os.path.join(BASE_DIR, "assets", "influencers"),
    ]
    pres_dirs = [
        "/var/www/html/assets/reels_presenter",
        "/root/jarvis_backend/assets/reels_presenter",
        os.path.join(BASE_DIR, "assets", "reels_presenter"),
    ]
    videos: List[str] = []
    seen_v = set()
    for d in inf_dirs:
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                if f.lower().endswith((".mp4", ".mov", ".mkv")) and f not in seen_v:
                    full = os.path.join(d, f)
                    if os.path.getsize(full) > 50_000:
                        videos.append(full)
                        seen_v.add(f)

    images: List[str] = []
    seen_i = set()
    for d in pres_dirs:
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                if f.lower().endswith((".jpg", ".jpeg", ".png")) and f not in seen_i:
                    full = os.path.join(d, f)
                    if os.path.getsize(full) > 20_000:
                        images.append(full)
                        seen_i.add(f)
    return videos, images


def find_street_bg_images() -> List[str]:
    bg_dirs = [
        "/var/www/html/assets/reels_bg",
        "/root/jarvis_backend/assets/reels_bg",
        os.path.join(BASE_DIR, "assets", "reels_bg"),
    ]
    images: List[str] = []
    seen = set()
    for d in bg_dirs:
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                if f.lower().endswith((".jpg", ".jpeg", ".png")) and f not in seen:
                    full = os.path.join(d, f)
                    if os.path.getsize(full) > 20_000:
                        images.append(full)
                        seen.add(f)
    return images


def is_reels_factory_ready() -> Tuple[bool, str]:
    if not shutil.which("ffmpeg") or not shutil.which("ffprobe"):
        return False, "ffmpeg/ffprobe não instalado"
    if Image is None:
        return False, "Pillow não instalado"
    inf_vids, pres_imgs = find_top_media_sources()
    bg_imgs = find_street_bg_images()
    if not inf_vids and not pres_imgs and not bg_imgs:
        return False, "nenhuma mídia encontrada em assets/reels_presenter ou assets/reels_bg"
    return True, "ok"


def probe_duration(media_path: str) -> float:
    out = subprocess.check_output(
        [
            "ffprobe", "-v", "error",
            "-show_entries", "format=duration",
            "-of", "default=noprint_wrappers=1:nokey=1",
            media_path,
        ],
        text=True,
        timeout=15,
    ).strip()
    return max(float(out), 1.0)


def has_audio_stream(media_path: str) -> bool:
    try:
        out = subprocess.check_output(
            [
                "ffprobe", "-v", "error",
                "-select_streams", "a",
                "-show_entries", "stream=codec_type",
                "-of", "default=noprint_wrappers=1:nokey=1",
                media_path,
            ],
            text=True,
            timeout=10,
        ).strip()
        return bool(out)
    except Exception:
        return False


async def _synthesize_edge_tts(text: str, out_mp3: str, voice: str) -> List[Tuple[float, float, str]]:
    sig = inspect.signature(edge_tts.Communicate.__init__)
    kwargs: Dict[str, Any] = {"text": text, "voice": voice, "rate": "+10%"}
    if "boundary" in sig.parameters:
        kwargs["boundary"] = "WordBoundary"
    comm = edge_tts.Communicate(**kwargs)
    words: List[Tuple[float, float, str]] = []
    with open(out_mp3, "wb") as f:
        async for chunk in comm.stream():
            ctype = chunk.get("type")
            if ctype == "audio":
                f.write(chunk["data"])
            elif ctype == "WordBoundary":
                st = float(chunk.get("offset", 0)) / 10_000_000.0
                du = float(chunk.get("duration", 0)) / 10_000_000.0
                wt = str(chunk.get("text") or "").strip()
                if wt:
                    words.append((st, st + max(du, 0.12), wt))
    return words


def synthesize_studio_voice(
    text: str,
    out_mp3: str,
    allow_fal: bool = True,
) -> Tuple[List[Tuple[float, float, str]], str]:
    """
    Prioriza voz humana expressiva ElevenLabs via fal.ai (~R$ 0,18/vídeo).
    Faz fallback automático para edge-tts PT-BR se FAL_KEY ausente ou falhar.
    """
    if allow_fal and os.getenv("FAL_KEY", "").strip():
        try:
            from fal_avatar_engine import generate_elevenlabs_voice

            el_res = generate_elevenlabs_voice(text=text, out_mp3_path=out_mp3)
            if el_res.get("ok") and os.path.isfile(out_mp3):
                logger.info(f"Voz humana {el_res.get('voice')} gerada em {el_res.get('elapsed_seconds')}s!")
                return [], str(el_res.get("voice") or "ElevenLabs")
            logger.warning(f"ElevenLabs indisponível ({el_res.get('error')}); usando edge-tts PT-BR.")
        except Exception as exc:
            logger.warning(f"Fallback edge-tts após erro ElevenLabs: {exc}")

    if edge_tts is None:
        raise RuntimeError("Nem ElevenLabs nem edge-tts disponíveis para gerar áudio.")

    last_err = None
    for voice in BR_FALLBACK_VOICES:
        try:
            words = asyncio.run(_synthesize_edge_tts(text, out_mp3, voice))
            if os.path.isfile(out_mp3) and os.path.getsize(out_mp3) > 5_000:
                return words, voice
        except Exception as exc:
            last_err = exc
    raise RuntimeError(f"Falha ao sintetizar voz: {last_err}")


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


def build_viral_yellow_subtitles(
    word_timings: List[Tuple[float, float, str]],
    full_text: str,
    total_duration: float,
    out_ass_path: str,
) -> None:
    """Legendas virais amarelas grandes (#FFE600) com contorno preto grosso estilo Vídeo 2."""
    if not word_timings:
        raw_words = full_text.split()
        if raw_words:
            # Distribuição ponderada por tamanho de palavra + pausas de pontuação (sincronia natural para ElevenLabs)
            weights = []
            for w in raw_words:
                base_w = max(len(w), 2.5)
                if w.endswith((".", "!", "?", ":")):
                    base_w += 4.5
                elif w.endswith((",", ";")):
                    base_w += 2.2
                weights.append(base_w)
            total_w = sum(weights) or 1.0
            usable = max(total_duration - 0.35, 1.0)
            cur = 0.08
            word_timings = []
            for w, wt in zip(raw_words, weights):
                dur = usable * (wt / total_w)
                word_timings.append((cur, cur + dur, w))
                cur += dur

    chunks: List[Tuple[float, float, List[str]]] = []
    cur_words: List[str] = []
    cur_start = 0.0
    cur_end = 0.0
    cur_chars = 0

    for w_start, w_end, w_text in word_timings:
        if not cur_words:
            cur_start = w_start
        will_exceed = (len(cur_words) >= 2 and cur_chars + len(w_text) > 13) or (len(cur_words) >= 3)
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
        chunks.append((cur_start, min(cur_end + 0.2, total_duration), cur_words))

    # Amarelo vibrante (#FFE600 -> BGR &H0000E6FF&) com contorno preto espesso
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
        "Style: ViralCap,DejaVu Sans,54,&H0000E6FF,&H00FFFFFF,&H00060606,&H90000000,"
        "-1,0,0,0,100,100,0,0,1,7,3,2,36,36,415,1\n\n"
        "[Events]\n"
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    )

    lines = [header]
    for idx, (c_start, c_end, words) in enumerate(chunks):
        if idx + 1 < len(chunks):
            c_end = min(c_end + 0.05, chunks[idx + 1][0])
        if c_end <= c_start:
            c_end = c_start + 0.16
        text_up = " ".join(words).upper().replace("{", "").replace("}", "").replace("\\", "")
        lines.append(
            f"Dialogue: 0,{_fmt_ass_time(c_start)},{_fmt_ass_time(c_end)},ViralCap,,0,0,0,,{text_up}\n"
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


def _draw_centered_text(draw, text: str, y: int, font, fill, x_left: int = 0, x_right: int = VIDEO_W) -> None:
    bbox = draw.textbbox((0, 0), text, font=font)
    tw = bbox[2] - bbox[0]
    x = x_left + ((x_right - x_left) - tw) // 2
    draw.text((x, y), text, font=font, fill=fill)


def build_v3_transparent_overlays(sd: Dict[str, str], work_dir: str) -> Dict[str, str]:
    """Cria overlays RGBA transparentes estilo Vídeo 2 (banner amarelo/preto, Mesclagem, preço riscado, CTA)."""
    overlays: Dict[str, str] = {}

    # 1. Cut 1: Banner Amarelo/Preto estilo Gabriel Adamuchi na divisória (y=465..588)
    ov1 = Image.new("RGBA", (VIDEO_W, VIDEO_H), (0, 0, 0, 0))
    d1 = ImageDraw.Draw(ov1)
    # Tag discreta @RadarCoordinator no canto superior esquerdo
    d1.rounded_rectangle([26, 48, 266, 86], radius=12, fill=(10, 14, 18, 195))
    d1.text((42, 57), "@RadarCoordinator", font=_load_font(20, True), fill=(255, 255, 255, 245))
    # Faixa 1 Amarela
    d1.rounded_rectangle([46, 466, 674, 526], radius=10, fill=(255, 224, 0, 255))
    _draw_centered_text(d1, sd["headline_top"], 479, _load_font(31, True), (10, 12, 14, 255), 46, 674)
    # Faixa 2 Preta
    d1.rounded_rectangle([36, 526, 684, 588], radius=10, fill=(12, 14, 18, 248), outline=(255, 224, 0, 220), width=2)
    _draw_centered_text(d1, sd["headline_bottom"], 541, _load_font(30, True), (255, 255, 255, 255), 36, 684)
    p1 = os.path.join(work_dir, "ov_cut1.png")
    ov1.save(p1, "PNG")
    overlays["cut1"] = p1

    # 2. Cut 3: Cartão flutuante translúcido da Mesclagem Multi-App sobre o B-Roll em movimento
    ov3 = Image.new("RGBA", (VIDEO_W, VIDEO_H), (0, 0, 0, 0))
    d3 = ImageDraw.Draw(ov3)
    d3.rounded_rectangle([38, 175, 682, 695], radius=30, fill=(10, 15, 22, 226), outline=(0, 230, 118, 255), width=3)
    d3.rounded_rectangle([60, 198, 660, 248], radius=16, fill=(16, 42, 34, 240))
    d3.ellipse([78, 213, 98, 233], fill=(0, 230, 118, 255))
    d3.text((110, 211), "MESCLAGEM MULTI-APP AO VIVO", font=_load_font(21, True), fill=(0, 240, 130, 255))

    # Rota 1
    d3.rounded_rectangle([60, 268, 660, 356], radius=18, fill=(22, 30, 42, 238), outline=(65, 80, 98, 220), width=2)
    d3.rounded_rectangle([76, 289, 176, 335], radius=12, fill=(234, 29, 44, 255))
    _draw_centered_text(d3, sd["route1_app"][:8], 300, _load_font(21, True), (255, 255, 255, 255), 76, 176)
    d3.text((194, 284), "ROTA 1 ATIVA", font=_load_font(15, True), fill=(160, 178, 196, 255))
    d3.text((194, 309), sd["route1_desc"][:23], font=_load_font(22, False), fill=(242, 248, 255, 255))
    d3.text((524, 296), sd["route1_val"], font=_load_font(28, True), fill=(255, 255, 255, 255))

    # Conector amarelo/verde
    d3.rounded_rectangle([144, 368, 576, 408], radius=20, fill=(255, 224, 0, 255))
    _draw_centered_text(d3, "+  MESMA DIREÇÃO NO FONE  +", 378, _load_font(19, True), (10, 14, 12, 255), 144, 576)

    # Rota 2
    d3.rounded_rectangle([60, 420, 660, 508], radius=18, fill=(22, 30, 42, 238), outline=(0, 230, 118, 255), width=2)
    d3.rounded_rectangle([76, 441, 176, 487], radius=12, fill=(255, 196, 0, 255))
    _draw_centered_text(d3, sd["route2_app"][:8], 452, _load_font(21, True), (12, 16, 20, 255), 76, 176)
    d3.text((194, 436), "ROTA 2 COMBINADA", font=_load_font(15, True), fill=(0, 235, 125, 255))
    d3.text((194, 461), sd["route2_desc"][:23], font=_load_font(22, False), fill=(242, 248, 255, 255))
    d3.text((524, 448), sd["route2_val"], font=_load_font(28, True), fill=(0, 240, 130, 255))

    # Total combinado
    d3.rounded_rectangle([60, 528, 660, 650], radius=22, fill=(0, 225, 118, 255))
    d3.text((86, 545), "TOTAL DA MESCLAGEM", font=_load_font(18, True), fill=(8, 42, 22, 255))
    d3.text((86, 572), sd["merged_total"], font=_load_font(48, True), fill=(6, 18, 12, 255))
    d3.rounded_rectangle([392, 548, 642, 628], radius=18, fill=(10, 18, 16, 255))
    _draw_centered_text(d3, sd["new_rate"], 560, _load_font(31, True), (0, 245, 130, 255), 392, 642)
    _draw_centered_text(d3, sd["merged_km"], 598, _load_font(18, False), (200, 226, 212, 255), 392, 642)

    p3 = os.path.join(work_dir, "ov_cut3.png")
    ov3.save(p3, "PNG")
    overlays["cut3"] = p3

    # 3. Cut 4: Comparativo de impacto com PREÇO RISCADO EM VERMELHO (igual ao Vídeo 2!)
    ov4 = Image.new("RGBA", (VIDEO_W, VIDEO_H), (0, 0, 0, 0))
    d4 = ImageDraw.Draw(ov4)
    d4.rounded_rectangle([44, 215, 676, 680], radius=30, fill=(8, 12, 18, 215), outline=(255, 255, 255, 60), width=2)
    _draw_centered_text(d4, "GANHO POR KM NA MESMA RUA", 248, _load_font(23, True), (205, 216, 228, 255), 44, 676)

    # Preço antigo (cinza claro) com risco diagonal VERMELHO grosso!
    _draw_centered_text(d4, sd["old_rate"], 302, _load_font(62, True), (190, 198, 208, 235), 44, 676)
    d4.line([(135, 360), (585, 310)], fill=(255, 59, 48, 255), width=11)

    # Preço novo gigante (branco puro / neon)
    _draw_centered_text(d4, sd["new_rate"], 408, _load_font(78, True), (255, 255, 255, 255), 44, 676)

    # Faixa vibrante de multiplicador
    d4.rounded_rectangle([88, 535, 632, 610], radius=16, fill=(255, 92, 24, 255))
    _draw_centered_text(d4, sd["multiplier_badge"], 556, _load_font(26, True), (255, 255, 255, 255), 88, 632)
    _draw_centered_text(d4, "7 DIAS GRÁTIS  •  R$ 25/SEMANA NO PIX", 630, _load_font(20, True), (210, 230, 220, 240), 44, 676)

    p4 = os.path.join(work_dir, "ov_cut4.png")
    ov4.save(p4, "PNG")
    overlays["cut4"] = p4

    # 4. Cut 5: Fechamento Influencer + CTA Amarelo + Selo Seguir (igual ao final do Vídeo 2!)
    ov5 = Image.new("RGBA", (VIDEO_W, VIDEO_H), (0, 0, 0, 0))
    d5 = ImageDraw.Draw(ov5)
    cta_kw = sd.get("cta_keyword", "MESCLA")
    # Faixa amarela chamativa de comentário
    d5.rounded_rectangle([96, 895, 624, 968], radius=14, fill=(255, 224, 0, 255))
    _draw_centered_text(d5, f'COMENTE "{cta_kw}"', 913, _load_font(36, True), (10, 12, 14, 255), 96, 624)

    # Selo estilo perfil Instagram (SEGUIR @copiloto_tatico_para_motoboys)
    d5.rounded_rectangle([82, 990, 638, 1068], radius=39, fill=(10, 14, 18, 228), outline=(0, 230, 118, 230), width=2)
    d5.ellipse([98, 1004, 148, 1054], fill=(10, 24, 20, 255), outline=(0, 230, 118, 255), width=3)
    d5.ellipse([113, 1019, 133, 1039], fill=(0, 230, 118, 255))
    d5.text((166, 1004), "SEGUIR  •  7 DIAS GRÁTIS", font=_load_font(17, True), fill=(0, 235, 125, 255))
    d5.text((166, 1028), "@copiloto_tatico_para_motoboys", font=_load_font(21, True), fill=(255, 255, 255, 255))

    p5 = os.path.join(work_dir, "ov_cut5.png")
    ov5.save(p5, "PNG")
    overlays["cut5"] = p5

    return overlays


def _build_master_influencer_track(
    total_duration: float,
    work_dir: str,
    influencer_video_path: Optional[str],
    presenter_img_path: Optional[str],
) -> str:
    """Normaliza o vídeo do Influencer Real (ou apresentador local) em 720x1280 @ 30fps."""
    out_inf = os.path.join(work_dir, "master_influencer.mp4")
    dur = total_duration + 0.5
    if influencer_video_path and os.path.isfile(influencer_video_path):
        subprocess.run(
            [
                "ffmpeg", "-y",
                "-stream_loop", "-1", "-i", influencer_video_path,
                "-t", f"{dur:.2f}",
                "-vf", (
                    f"scale={VIDEO_W}:{VIDEO_H}:force_original_aspect_ratio=increase,"
                    f"crop={VIDEO_W}:{VIDEO_H}:(iw-{VIDEO_W})/2:(ih-{VIDEO_H})*0.22,"
                    f"fps={VIDEO_FPS},eq=contrast=1.05:saturation=1.06,format=yuv420p"
                ),
                "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-pix_fmt", "yuv420p",
                "-threads", "2", out_inf,
            ],
            check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=120,
        )
        return out_inf

    # Fallback apresentador HD com zoom suave
    frames = max(int(round(dur * VIDEO_FPS)), 60)
    subprocess.run(
        [
            "ffmpeg", "-y",
            "-loop", "1", "-i", presenter_img_path,
            "-t", f"{dur:.2f}",
            "-vf", (
                "scale=864:1536:force_original_aspect_ratio=increase,crop=864:1536,"
                f"zoompan=z='min(zoom+0.00035,1.10)':x='iw/2-(iw/zoom/2)':y='ih*0.35-(ih/zoom/2)':d={frames}:s={VIDEO_W}x{VIDEO_H}:fps={VIDEO_FPS},"
                "eq=contrast=1.05:saturation=1.06,format=yuv420p"
            ),
            "-r", str(VIDEO_FPS),
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p",
            "-threads", "2", out_inf,
        ],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=120,
    )
    return out_inf


def _build_master_broll_track(
    total_duration: float,
    work_dir: str,
    broll_clips: List[str],
    street_images: List[str],
) -> str:
    """Monta trilha B-Roll 720x1280 @ 30fps usando vídeos reais em movimento (ou Ken Burns nas fotos POV)."""
    out_broll = os.path.join(work_dir, "master_broll.mp4")
    dur = total_duration + 0.5

    if broll_clips:
        slot = int(time.time() // 21600) % len(broll_clips)
        ordered = broll_clips[slot:] + broll_clips[:slot]
        concat_txt = os.path.join(work_dir, "broll_concat.txt")
        segs: List[str] = []
        rem = dur
        idx = 0
        while rem > 0.1 and idx < 8:
            src = ordered[idx % len(ordered)]
            seg_d = min(rem, 5.0)
            seg_p = os.path.join(work_dir, f"broll_seg_{idx:02d}.mp4")
            subprocess.run(
                [
                    "ffmpeg", "-y",
                    "-stream_loop", "-1", "-i", src,
                    "-t", f"{seg_d:.2f}",
                    "-vf", (
                        f"scale={VIDEO_W}:{VIDEO_H}:force_original_aspect_ratio=increase,"
                        f"crop={VIDEO_W}:{VIDEO_H},fps={VIDEO_FPS},eq=contrast=1.08:saturation=1.10,format=yuv420p"
                    ),
                    "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-pix_fmt", "yuv420p",
                    "-threads", "2", seg_p,
                ],
                check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=90,
            )
            segs.append(seg_p)
            rem -= seg_d
            idx += 1

        with open(concat_txt, "w", encoding="utf-8") as f:
            for s in segs:
                f.write(f"file '{s}'\n")
        subprocess.run(
            ["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", concat_txt, "-c", "copy", out_broll],
            check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=60,
        )
        return out_broll

    # Fallback Ken Burns rápido nas 4 cenas reais POV de rua
    selected = street_images[: min(3, len(street_images))]
    seg_d = dur / max(len(selected), 1)
    seg_frames = max(int(round(seg_d * VIDEO_FPS)), 30)
    segs = []
    for idx, img in enumerate(selected):
        seg_p = os.path.join(work_dir, f"kb_seg_{idx:02d}.mp4")
        subprocess.run(
            [
                "ffmpeg", "-y", "-loop", "1", "-i", img, "-t", f"{seg_d:.2f}",
                "-vf", (
                    "scale=960:1706:force_original_aspect_ratio=increase,crop=960:1706,"
                    f"zoompan=z='min(zoom+0.0010,1.14)':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)':d={seg_frames}:s={VIDEO_W}x{VIDEO_H}:fps={VIDEO_FPS},"
                    "eq=contrast=1.08:saturation=1.10,format=yuv420p"
                ),
                "-r", str(VIDEO_FPS), "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p",
                "-threads", "2", seg_p,
            ],
            check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=120,
        )
        segs.append(seg_p)

    concat_txt = os.path.join(work_dir, "kb_concat.txt")
    with open(concat_txt, "w", encoding="utf-8") as f:
        for s in segs:
            f.write(f"file '{s}'\n")
    subprocess.run(
        ["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", concat_txt, "-c", "copy", out_broll],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=60,
    )
    return out_broll


def _render_v3_dynamic_5cuts(
    inf_master: str,
    broll_master: str,
    overlays: Dict[str, str],
    audio_src: str,
    ass_path: Optional[str],
    total_duration: float,
    out_mp4: str,
    work_dir: str,
) -> None:
    """
    Monta os 5 cortes dinâmicos mantendo 100% de sincronia labial do influencer +
    trilha sonora moderna de estúdio (112 BPM) + legendas amarelas virais!
    """
    dur = total_duration + 0.45
    t1 = round(dur * 0.24, 2)
    t2 = round(dur * 0.44, 2)
    t3 = round(dur * 0.66, 2)
    t4 = round(dur * 0.82, 2)

    cuts: List[str] = []

    # CUT 1 (0..t1): Split-screen B-Roll TOPO (720x520) + Influencer BASE (720x760) + Banner Amarelo/Preto
    c1 = os.path.join(work_dir, "cut_01.mp4")
    subprocess.run(
        [
            "ffmpeg", "-y",
            "-ss", "0", "-t", f"{t1:.2f}", "-i", broll_master,
            "-ss", "0", "-t", f"{t1:.2f}", "-i", inf_master,
            "-i", overlays["cut1"],
            "-filter_complex", (
                "[0:v]scale=720:520:force_original_aspect_ratio=increase,crop=720:520[top];"
                "[1:v]scale=720:760:force_original_aspect_ratio=increase,crop=720:760:0:0[bot];"
                "[top][bot]vstack=inputs=2[st];"
                "[st][2:v]overlay=0:0,format=yuv420p[v]"
            ),
            "-map", "[v]", "-r", str(VIDEO_FPS),
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-pix_fmt", "yuv420p", "-threads", "2", c1,
        ],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=90,
    )
    cuts.append(c1)

    # CUT 2 (t1..t2): Influencer TELA CHEIA com jump-cut leve (1.07x)
    c2 = os.path.join(work_dir, "cut_02.mp4")
    subprocess.run(
        [
            "ffmpeg", "-y",
            "-ss", f"{t1:.2f}", "-t", f"{t2 - t1:.2f}", "-i", inf_master,
            "-vf", (
                "scale=770:1370,crop=720:1280:25:20,format=yuv420p"
            ),
            "-r", str(VIDEO_FPS),
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-pix_fmt", "yuv420p", "-threads", "2", c2,
        ],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=90,
    )
    cuts.append(c2)

    # CUT 3 (t2..t3): B-Roll escuro em movimento + Cartão translúcido Mesclagem Multi-App
    c3 = os.path.join(work_dir, "cut_03.mp4")
    subprocess.run(
        [
            "ffmpeg", "-y",
            "-ss", f"{t2:.2f}", "-t", f"{t3 - t2:.2f}", "-i", broll_master,
            "-i", overlays["cut3"],
            "-filter_complex", "[0:v]eq=brightness=-0.22:contrast=1.12[bg];[bg][1:v]overlay=0:0,format=yuv420p[v]",
            "-map", "[v]", "-r", str(VIDEO_FPS),
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-pix_fmt", "yuv420p", "-threads", "2", c3,
        ],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=90,
    )
    cuts.append(c3)

    # CUT 4 (t3..t4): B-Roll escuro + Preço antigo RISCADO EM VERMELHO -> Novo R$/km!
    c4 = os.path.join(work_dir, "cut_04.mp4")
    subprocess.run(
        [
            "ffmpeg", "-y",
            "-ss", f"{t3:.2f}", "-t", f"{t4 - t3:.2f}", "-i", broll_master,
            "-i", overlays["cut4"],
            "-filter_complex", "[0:v]eq=brightness=-0.26:contrast=1.14[bg];[bg][1:v]overlay=0:0,format=yuv420p[v]",
            "-map", "[v]", "-r", str(VIDEO_FPS),
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-pix_fmt", "yuv420p", "-threads", "2", c4,
        ],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=90,
    )
    cuts.append(c4)

    # CUT 5 (t4..dur): Influencer TELA CHEIA + CTA Amarelo "COMENTE MESCLA" + Selo Seguir
    c5 = os.path.join(work_dir, "cut_05.mp4")
    subprocess.run(
        [
            "ffmpeg", "-y",
            "-ss", f"{t4:.2f}", "-t", f"{max(dur - t4, 1.0):.2f}", "-i", inf_master,
            "-i", overlays["cut5"],
            "-filter_complex", "[0:v][1:v]overlay=0:0,format=yuv420p[v]",
            "-map", "[v]", "-r", str(VIDEO_FPS),
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-pix_fmt", "yuv420p", "-threads", "2", c5,
        ],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=90,
    )
    cuts.append(c5)

    # Concatena os 5 cortes mantendo sincronia de quadro exata
    concat_file = os.path.join(work_dir, "v3_cuts.txt")
    with open(concat_file, "w", encoding="utf-8") as f:
        for p in cuts:
            f.write(f"file '{p}'\n")
    merged_video = os.path.join(work_dir, "v3_video_only.mp4")
    subprocess.run(
        ["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", concat_file, "-c", "copy", merged_video],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=60,
    )

    # Gera trilha sonora moderna sutil (112 BPM deep pulse + pad suave, 100% livre de direitos autorais)
    bgm_wav = os.path.join(work_dir, "studio_groove.wav")
    fade_out_st = max(dur - 0.8, 0.5)
    bgm_ok = False
    try:
        subprocess.run(
            [
                "ffmpeg", "-y",
                "-f", "lavfi",
                "-i", (
                    f"aevalsrc='0.22*sin(2*PI*55*t)*exp(-4.8*mod(t,0.5357))"
                    f"+0.08*sin(2*PI*110*t)*exp(-3.2*mod(t,1.0714))"
                    f"+0.04*sin(2*PI*164.81*t)+0.03*sin(2*PI*220*t)':s=44100:d={dur:.2f}"
                ),
                "-af", f"lowpass=f=460,highpass=f=42,volume=0.19,afade=t=in:d=0.35,afade=t=out:st={fade_out_st:.2f}:d=0.75",
                "-ac", "2", bgm_wav,
            ],
            check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=30,
        )
        bgm_ok = os.path.isfile(bgm_wav) and os.path.getsize(bgm_wav) > 10_000
    except Exception as exc:
        logger.warning(f"Trilha sintetizada ignorada ({exc}); seguindo com voz limpa normalizada.")

    # Mux final: Vídeo 5 cortes + Legendas Amarelas (.ass) + Voz normalizada + Trilha de estúdio
    v_filter = f"ass={ass_path.replace(chr(92), '/')}" if (ass_path and os.path.isfile(ass_path)) else "null"
    if bgm_ok:
        filter_complex = (
            f"[0:v]{v_filter}[v_final];"
            "[1:a]loudnorm=I=-14:TP=-1.5:LRA=11,apad=pad_dur=0.45[voice];"
            "[2:a]volume=0.85[bgm];"
            "[voice][bgm]amix=inputs=2:duration=first:dropout_transition=0,dynaudnorm=f=150:g=11[a_final]"
        )
        mux_inputs = ["-i", merged_video, "-i", audio_src, "-i", bgm_wav]
    else:
        filter_complex = (
            f"[0:v]{v_filter}[v_final];"
            "[1:a]loudnorm=I=-14:TP=-1.5:LRA=11,apad=pad_dur=0.45[a_final]"
        )
        mux_inputs = ["-i", merged_video, "-i", audio_src]

    subprocess.run(
        [
            "ffmpeg", "-y",
            *mux_inputs,
            "-filter_complex", filter_complex,
            "-map", "[v_final]",
            "-map", "[a_final]",
            "-t", f"{dur:.2f}",
            "-c:v", "libx264", "-profile:v", "main", "-level", "3.1",
            "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p", "-r", str(VIDEO_FPS),
            "-c:a", "aac", "-ar", "44100", "-ac", "2", "-b:a", "128k",
            "-movflags", "+faststart", "-threads", "2",
            out_mp4,
        ],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=180,
    )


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
    force_fal: bool = False,
) -> Dict[str, Any]:
    """Pipeline completo Estúdio V3: Pesquisa -> Voz ElevenLabs -> Influencer Real + B-Roll -> 5 Cortes -> Trilha."""
    ready, reason = is_reels_factory_ready()
    if not ready and not (influencer_video and os.path.isfile(influencer_video)):
        return {"success": False, "error": f"Fábrica V3 não pronta: {reason}"}

    # 1. Cérebro de Métricas + Diretor Criativo (Pesquisa + Torneio de 3 Ganchos)
    strategy_mode = "ROTATION"
    intelligence_brief = ""
    chosen_pillar = pillar.upper() if (pillar and pillar.upper() in PILLARS) else PILLARS[int(time.time() // 21600) % len(PILLARS)]
    try:
        from marketing_intelligence import choose_next_strategic_brief

        strat = choose_next_strategic_brief(preferred_pillar=pillar)
        chosen_pillar = strat["chosen_pillar"]
        strategy_mode = strat["strategy_mode"]
        intelligence_brief = strat["intelligence_brief"]
        logger.info(f"Cérebro de Marketing escolheu {chosen_pillar} ({strategy_mode}).")
    except Exception as exc:
        logger.warning(f"Cérebro de Marketing fallback: {exc}")

    from creative_director_v3 import build_researched_v3_script

    script_data, ai_provider = build_researched_v3_script(
        pillar=chosen_pillar,
        intelligence_brief=intelligence_brief,
        public_base_url=get_public_base_url(),
    )

    work_dir = tempfile.mkdtemp(prefix="radar_studio_v3_")
    try:
        generated_dir = get_generated_dir()
        broll_dir = get_broll_library_dir()
        ass_path: Optional[str] = None
        voice_used = "real_human_voice"

        # 2. Voz Humana Expressiva (ElevenLabs via fal.ai ou voz real gravada)
        if influencer_video and os.path.isfile(influencer_video) and keep_influencer_audio and has_audio_stream(influencer_video):
            audio_src = os.path.join(work_dir, "real_voice.wav")
            subprocess.run(
                ["ffmpeg", "-y", "-i", influencer_video, "-vn", "-acodec", "pcm_s16le", "-ar", "44100", "-ac", "2", audio_src],
                check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=60,
            )
            audio_dur = min(probe_duration(audio_src), 45.0)
        else:
            audio_src = os.path.join(work_dir, "voice.mp3")
            ass_path = os.path.join(work_dir, "subs.ass")
            word_timings, voice_used = synthesize_studio_voice(
                script_data["spoken_script"],
                audio_src,
                allow_fal=allow_fal_avatar,
            )
            audio_dur = probe_duration(audio_src)
            logger.info(f"Áudio {voice_used} pronto ({audio_dur:.1f}s).")
            build_viral_yellow_subtitles(word_timings, script_data["spoken_script"], audio_dur, ass_path)

        inf_vids, pres_imgs = find_top_media_sources()
        street_imgs = find_street_bg_images()
        chosen_presenter = pres_imgs[int(time.time() // 21600) % len(pres_imgs)] if pres_imgs else (street_imgs[0] if street_imgs else None)

        # 3. Influencer Real (Kling Avatar v2) + B-Roll Cinematográfico em Biblioteca
        resolved_inf = influencer_video or (inf_vids[int(time.time() // 21600) % len(inf_vids)] if inf_vids else None)
        fal_meta: Dict[str, Any] = {"avatar_used": False, "broll_meta": {}}
        broll_clips: List[str] = []

        if allow_fal_avatar and os.getenv("FAL_KEY", "").strip():
            try:
                from fal_avatar_engine import ensure_cinema_broll_clips, generate_talking_influencer_video
                from marketing_intelligence import can_use_fal_avatar_today, record_fal_generation

                if force_fal:
                    can_fal, fal_reason = True, "force_fal_manual"
                else:
                    can_fal, fal_reason = can_use_fal_avatar_today()
                fal_meta["guard"] = fal_reason

                # Biblioteca de B-Roll cinematográfico real (reutiliza grátis após 4 clipes!)
                broll_clips, broll_info = ensure_cinema_broll_clips(
                    bg_images=street_imgs,
                    broll_library_dir=broll_dir,
                    public_base_url=get_public_base_url(),
                    generated_dir=generated_dir,
                    motion_prompt=script_data["broll_motion_prompt"],
                    allow_generate_new=can_fal,
                )
                fal_meta["broll_meta"] = broll_info

                if (not resolved_inf) and can_fal and chosen_presenter and audio_src.endswith(".mp3"):
                    fal_mp4 = os.path.join(work_dir, "fal_influencer_v3.mp4")
                    av_res = generate_talking_influencer_video(
                        presenter_image_path=chosen_presenter,
                        voice_mp3_path=audio_src,
                        out_mp4_path=fal_mp4,
                        public_base_url=get_public_base_url(),
                        generated_dir=generated_dir,
                        duration_seconds=audio_dur,
                    )
                    if av_res.get("ok") and os.path.isfile(fal_mp4):
                        resolved_inf = fal_mp4
                        record_fal_generation(av_res.get("model", "kling-avatar-v2"), audio_dur, status="OK")
                        fal_meta["avatar_used"] = True
                        fal_meta["avatar_elapsed_s"] = av_res.get("elapsed_seconds")
                    else:
                        record_fal_generation(av_res.get("model", "kling-avatar-v2"), 0.0, status="FAILED")
                        fal_meta["avatar_error"] = av_res.get("error")
            except Exception as exc:
                fal_meta["error"] = str(exc)
                logger.warning(f"Falha parcial fal.ai ({exc}); continuando com assets locais.")
        else:
            # Mesmo sem fal.ai, aproveita qualquer B-Roll já salvo na biblioteca!
            if os.path.isdir(broll_dir):
                broll_clips = sorted(
                    os.path.join(broll_dir, f)
                    for f in os.listdir(broll_dir)
                    if f.lower().endswith(".mp4") and os.path.getsize(os.path.join(broll_dir, f)) > 80_000
                )

        # 4. Edição Dinâmica V3 em 5 Cortes + Overlays + Trilha de Estúdio
        overlays = build_v3_transparent_overlays(script_data, work_dir)
        inf_master = _build_master_influencer_track(audio_dur, work_dir, resolved_inf, chosen_presenter)
        broll_master = _build_master_broll_track(audio_dur, work_dir, broll_clips, street_imgs or ([chosen_presenter] if chosen_presenter else []))

        cleanup_old_reels(generated_dir)
        filename = f"{output_prefix}_{int(time.time())}_{uuid.uuid4().hex[:6]}.mp4"
        out_mp4 = os.path.join(generated_dir, filename)

        footage_mode = "studio_v3_fal_real" if fal_meta.get("avatar_used") else "studio_v3_local"
        logger.info(f"Editando Reels Estúdio V3 em 5 cortes ({footage_mode}, {len(broll_clips)} B-Rolls reais)...")
        _render_v3_dynamic_5cuts(inf_master, broll_master, overlays, audio_src, ass_path, audio_dur, out_mp4, work_dir)

        if not os.path.isfile(out_mp4) or os.path.getsize(out_mp4) < 80_000:
            return {"success": False, "error": "Arquivo MP4 final inválido ou vazio."}

        size_mb = round(os.path.getsize(out_mp4) / (1024 * 1024), 2)
        public_url = f"{get_public_base_url()}/assets/generated/{filename}"
        logger.info(f"Reels Estúdio V3 pronto: {public_url} ({size_mb} MB)")

        return {
            "success": True,
            "studio_version": "V3",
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
        logger.exception(f"Falha no Estúdio V3: {exc}")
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
    force_fal: bool = False,
) -> Dict[str, Any]:
    render = render_reels_video(
        pillar=pillar,
        influencer_video=influencer_video,
        keep_influencer_audio=keep_influencer_audio,
        allow_fal_avatar=allow_fal_avatar,
        force_fal=force_fal,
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
            "studio_version": "V3",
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
    parser = argparse.ArgumentParser(description="Radar Coordinator - Estúdio V3 (Pesquisa + ElevenLabs + B-Roll + 5 Cortes)")
    parser.add_argument("--pillar", default="", help="Pilar opcional")
    parser.add_argument("--channel", default="BOTH", choices=["BOTH", "INSTAGRAM", "FACEBOOK"])
    parser.add_argument("--influencer", default="", help="Vídeo .mp4 próprio para o apresentador")
    parser.add_argument("--keep-audio", action="store_true", help="Preserva áudio original do vídeo próprio")
    parser.add_argument("--no-fal", action="store_true", help="Desliga fal.ai neste teste")
    parser.add_argument("--force-fal", action="store_true", help="Força geração fal.ai manual mesmo se o limite diário do cron já foi atingido")
    parser.add_argument("--render-only", action="store_true", help="Apenas renderiza sem publicar")
    parser.add_argument("--publish", action="store_true", help="Renderiza e publica agora no Instagram + Facebook")
    args = parser.parse_args()

    inf_path = args.influencer.strip() or None
    if args.render_only and not args.publish:
        res = render_reels_video(
            pillar=args.pillar or None,
            influencer_video=inf_path,
            keep_influencer_audio=args.keep_audio,
            allow_fal_avatar=not args.no_fal,
            force_fal=args.force_fal,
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
            force_fal=args.force_fal,
        )

    print(json.dumps(res, ensure_ascii=False, indent=2))
    if not res.get("success"):
        sys.exit(1)


if __name__ == "__main__":
    main()
