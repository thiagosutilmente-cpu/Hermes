#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - HUB ESTÚDIO FAL.AI (ELEVENLABS + KLING AVATAR + B-ROLL REAL)
# ==============================================================================
# Usa APENAS a sua chave única FAL_KEY (sem assinar nenhuma outra ferramenta):
#   1) Voz Humana Real: fal-ai/elevenlabs/tts/multilingual-v2 (~US$ 0,03/vídeo)
#   2) Influencer Real Falando: fal-ai/kling-video/ai-avatar/v2/standard (~US$ 0,85/15s)
#   3) Biblioteca de B-Roll Cinematográfico: fal-ai/kling-video/v1.6/standard/image-to-video
#      (anima cenas de rua reais e salva na biblioteca local para reutilizar grátis!)
# ==============================================================================

import json
import logging
import os
import shutil
import time
import uuid
from typing import Any, Dict, List, Optional, Tuple
from urllib import error as urllib_error
from urllib import request as urllib_request

try:
    import requests as _requests
except ImportError:
    _requests = None

logger = logging.getLogger("FalStudioEngine")

DEFAULT_FAL_AVATAR_MODEL = "fal-ai/kling-video/ai-avatar/v2/standard"
DEFAULT_FAL_VOICE_MODEL = "fal-ai/elevenlabs/tts/multilingual-v2"
DEFAULT_FAL_BROLL_I2V_MODEL = "fal-ai/kling-video/v1.6/standard/image-to-video"
DEFAULT_FAL_BROLL_T2V_MODEL = "fal-ai/kling-video/v1.6/standard/text-to-video"

ELEVENLABS_MALE_VOICES = ["Liam", "Will", "Eric", "Roger"]

DEFAULT_AVATAR_PROMPT = (
    "Charismatic Brazilian tech and delivery creator talking energetically straight to camera "
    "with natural lip-sync, expressive eyebrows, subtle head nods, authentic hand gestures, "
    "crisp studio lighting, realistic camera depth of field."
)


def _fal_request(
    method: str,
    url: str,
    fal_key: str,
    payload: Optional[Dict[str, Any]] = None,
    timeout: int = 35,
) -> Tuple[int, Dict[str, Any]]:
    headers = {
        "Authorization": f"Key {fal_key}",
        "Content-Type": "application/json",
    }
    if _requests is not None:
        resp = _requests.request(method, url, headers=headers, json=payload, timeout=timeout)
        try:
            data = resp.json() if resp.text else {}
        except Exception:
            data = {"raw": resp.text[:300]}
        return resp.status_code, data

    body = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib_request.Request(url, data=body, headers=headers, method=method)
    try:
        with urllib_request.urlopen(req, timeout=timeout) as resp:
            txt = resp.read().decode("utf-8", errors="replace")
            return resp.getcode(), (json.loads(txt) if txt else {})
    except urllib_error.HTTPError as err:
        txt = err.read().decode("utf-8", errors="replace") if err.fp else "{}"
        try:
            return err.code, json.loads(txt)
        except Exception:
            return err.code, {"detail": txt[:300]}


def _download_file(url: str, dest_path: str, timeout: int = 120) -> None:
    if _requests is not None:
        with _requests.get(url, stream=True, timeout=timeout) as r:
            r.raise_for_status()
            with open(dest_path, "wb") as f:
                for chunk in r.iter_content(chunk_size=65536):
                    if chunk:
                        f.write(chunk)
        return

    with urllib_request.urlopen(url, timeout=timeout) as resp, open(dest_path, "wb") as out_f:
        shutil.copyfileobj(resp, out_f)


def _submit_and_poll_fal(
    model: str,
    payload: Dict[str, Any],
    fal_key: str,
    max_wait_seconds: int = 900,
    poll_interval: float = 6.0,
) -> Dict[str, Any]:
    """Envia job na Queue API da fal.ai e aguarda conclusão com log de progresso a cada 30s."""
    submit_url = f"https://queue.fal.run/{model}"
    st, sub_data = _fal_request("POST", submit_url, fal_key, payload=payload, timeout=40)
    if st >= 400:
        err_detail = sub_data.get("detail") or sub_data.get("error") or str(sub_data)[:240]
        return {"ok": False, "model": model, "error": f"fal.ai submit HTTP {st}: {err_detail}"}

    request_id = str(sub_data.get("request_id") or "").strip()
    status_url = str(sub_data.get("status_url") or "").strip()
    response_url = str(sub_data.get("response_url") or "").strip()

    if not status_url and request_id:
        root_model = "/".join(model.split("/")[:2])
        status_url = f"https://queue.fal.run/{root_model}/requests/{request_id}/status"
        response_url = f"https://queue.fal.run/{root_model}/requests/{request_id}"

    if not status_url or not response_url:
        return {"ok": False, "model": model, "error": f"Resposta sem status_url: {sub_data}"}

    started = time.time()
    last_status = "IN_QUEUE"
    last_log_t = started
    while (time.time() - started) < max_wait_seconds:
        time.sleep(poll_interval)
        st_p, poll_data = _fal_request("GET", status_url, fal_key, timeout=20)
        if st_p >= 400:
            continue
        cur_status = str(poll_data.get("status") or "").upper()
        now = time.time()
        if cur_status != last_status or (now - last_log_t) >= 30.0:
            logger.info(f"fal.ai [{model.split('/')[-1]}] ({request_id[:8]}): {cur_status} ({int(now - started)}s)")
            last_status = cur_status
            last_log_t = now
        if cur_status == "COMPLETED":
            break
        if cur_status in ("FAILED", "CANCELLED", "ERROR"):
            return {
                "ok": False,
                "model": model,
                "error": f"fal.ai falhou ({cur_status}): {poll_data.get('error') or poll_data}",
            }
    else:
        return {"ok": False, "model": model, "error": f"Timeout ({max_wait_seconds}s) aguardando fal.ai"}

    st_r, res_data = _fal_request("GET", response_url, fal_key, timeout=35)
    if st_r >= 400:
        return {"ok": False, "model": model, "error": f"fal.ai result HTTP {st_r}: {res_data}"}

    return {
        "ok": True,
        "model": model,
        "request_id": request_id,
        "data": res_data,
        "elapsed_seconds": round(time.time() - started, 1),
    }


def generate_elevenlabs_voice(
    text: str,
    out_mp3_path: str,
    voice: Optional[str] = None,
) -> Dict[str, Any]:
    """
    Gera locução humana expressiva em português via ElevenLabs Multilingual v2 na fal.ai (~US$ 0,03).
    """
    fal_key = os.getenv("FAL_KEY", "").strip()
    if not fal_key:
        return {"ok": False, "error": "FAL_KEY não configurada"}

    model = os.getenv("FAL_VOICE_MODEL", DEFAULT_FAL_VOICE_MODEL).strip() or DEFAULT_FAL_VOICE_MODEL
    slot = int(time.time() // 21600)
    chosen_voice = (voice or os.getenv("FAL_ELEVENLABS_VOICE", "").strip() or ELEVENLABS_MALE_VOICES[slot % len(ELEVENLABS_MALE_VOICES)])

    logger.info(f"Gerando voz humana ElevenLabs ({chosen_voice}) via fal.ai...")
    job = _submit_and_poll_fal(
        model=model,
        payload={
            "text": text,
            "voice": chosen_voice,
            "stability": 0.42,
            "similarity_boost": 0.78,
            "style": 0.38,
            "speed": 1.08,
        },
        fal_key=fal_key,
        max_wait_seconds=120,
        poll_interval=2.5,
    )
    if not job.get("ok"):
        return job

    audio_node = (job.get("data") or {}).get("audio") or {}
    audio_url = str(audio_node.get("url") or "").strip()
    if not audio_url:
        return {"ok": False, "model": model, "error": f"ElevenLabs sem audio.url: {job.get('data')}"}

    try:
        _download_file(audio_url, out_mp3_path, timeout=60)
        if not os.path.isfile(out_mp3_path) or os.path.getsize(out_mp3_path) < 5_000:
            return {"ok": False, "model": model, "error": "Áudio ElevenLabs baixado inválido"}
        return {
            "ok": True,
            "model": model,
            "voice": f"ElevenLabs-{chosen_voice}",
            "audio_path": out_mp3_path,
            "elapsed_seconds": job.get("elapsed_seconds"),
        }
    except Exception as exc:
        return {"ok": False, "model": model, "error": str(exc)}


def ensure_cinema_broll_clips(
    bg_images: List[str],
    broll_library_dir: str,
    public_base_url: str,
    generated_dir: str,
    motion_prompt: str,
    allow_generate_new: bool = True,
) -> Tuple[List[str], Dict[str, Any]]:
    """
    Mantém uma biblioteca própria de vídeos reais de rua (5s) em /var/www/html/assets/broll_library/.
    Gera 1 novo clipe cinematográfico via Kling Image-to-Video até atingir FAL_MAX_BROLL_LIBRARY (padrão 4),
    e depois reutiliza os clipes salvos a custo R$ 0!
    """
    os.makedirs(broll_library_dir, exist_ok=True)
    existing = sorted(
        os.path.join(broll_library_dir, f)
        for f in os.listdir(broll_library_dir)
        if f.lower().endswith(".mp4") and os.path.getsize(os.path.join(broll_library_dir, f)) > 80_000
    )

    try:
        max_lib = int(os.getenv("FAL_MAX_BROLL_LIBRARY", "4").strip())
    except ValueError:
        max_lib = 4

    fal_key = os.getenv("FAL_KEY", "").strip()
    if (not allow_generate_new) or (not fal_key) or (len(existing) >= max_lib):
        return existing, {
            "generated_new": False,
            "library_count": len(existing),
            "reason": "biblioteca completa" if len(existing) >= max_lib else "reutilizando",
        }

    # Escolhe uma cena POV que ainda não foi animada
    src_img = bg_images[len(existing) % len(bg_images)] if bg_images else ""
    tmp_pub_img = ""
    base = public_base_url.strip().rstrip("/")
    out_broll = os.path.join(broll_library_dir, f"cinema_broll_{len(existing) + 1:02d}_{uuid.uuid4().hex[:5]}.mp4")

    try:
        if src_img and os.path.isfile(src_img):
            tmp_name = f"tmp_broll_img_{uuid.uuid4().hex[:8]}.jpg"
            tmp_pub_img = os.path.join(generated_dir, tmp_name)
            shutil.copyfile(src_img, tmp_pub_img)
            img_url = f"{base}/assets/generated/{tmp_name}"
            model = os.getenv("FAL_BROLL_MODEL", DEFAULT_FAL_BROLL_I2V_MODEL).strip() or DEFAULT_FAL_BROLL_I2V_MODEL
            payload: Dict[str, Any] = {
                "image_url": img_url,
                "prompt": motion_prompt,
                "duration": "5",
                "aspect_ratio": "9:16",
            }
        else:
            model = DEFAULT_FAL_BROLL_T2V_MODEL
            payload = {
                "prompt": motion_prompt,
                "duration": "5",
                "aspect_ratio": "9:16",
            }

        logger.info(f"Gerando B-Roll cinematográfico real ({model}) para biblioteca ({len(existing) + 1}/{max_lib})...")
        job = _submit_and_poll_fal(model=model, payload=payload, fal_key=fal_key, max_wait_seconds=600, poll_interval=6.0)
        if not job.get("ok"):
            logger.warning(f"Falha ao gerar B-Roll real: {job.get('error')}")
            return existing, {"generated_new": False, "library_count": len(existing), "error": job.get("error")}

        vid_url = str(((job.get("data") or {}).get("video") or {}).get("url") or "").strip()
        if not vid_url:
            return existing, {"generated_new": False, "library_count": len(existing), "error": "sem video.url"}

        _download_file(vid_url, out_broll, timeout=120)
        if os.path.isfile(out_broll) and os.path.getsize(out_broll) > 80_000:
            existing.append(out_broll)
            logger.info(f"B-Roll cinematográfico salvo na biblioteca: {out_broll}")
            return existing, {
                "generated_new": True,
                "model": model,
                "library_count": len(existing),
                "elapsed_seconds": job.get("elapsed_seconds"),
            }
    except Exception as exc:
        logger.warning(f"Erro ao gerar B-Roll cinematográfico: {exc}")
    finally:
        if tmp_pub_img and os.path.isfile(tmp_pub_img):
            try:
                os.remove(tmp_pub_img)
            except Exception:
                pass

    return existing, {"generated_new": False, "library_count": len(existing)}


def generate_talking_influencer_video(
    presenter_image_path: str,
    voice_mp3_path: str,
    out_mp4_path: str,
    public_base_url: str,
    generated_dir: str,
    duration_seconds: float,
    prompt: str = DEFAULT_AVATAR_PROMPT,
    max_wait_seconds: int = 900,
) -> Dict[str, Any]:
    """
    Gera vídeo real de influencer falando (lip-sync + expressões + gestos) via fal.ai Kling Avatar v2.
    """
    fal_key = os.getenv("FAL_KEY", "").strip()
    if not fal_key:
        return {"ok": False, "error": "FAL_KEY não configurada no .env"}

    model = os.getenv("FAL_AVATAR_MODEL", DEFAULT_FAL_AVATAR_MODEL).strip() or DEFAULT_FAL_AVATAR_MODEL
    base = public_base_url.strip().rstrip("/")

    tmp_id = uuid.uuid4().hex[:10]
    img_ext = os.path.splitext(presenter_image_path)[1].lower() or ".jpg"
    tmp_img_name = f"tmp_fal_img_{tmp_id}{img_ext}"
    tmp_aud_name = f"tmp_fal_aud_{tmp_id}.mp3"
    tmp_img_pub = os.path.join(generated_dir, tmp_img_name)
    tmp_aud_pub = os.path.join(generated_dir, tmp_aud_name)

    try:
        shutil.copyfile(presenter_image_path, tmp_img_pub)
        shutil.copyfile(voice_mp3_path, tmp_aud_pub)

        image_url = f"{base}/assets/generated/{tmp_img_name}"
        audio_url = f"{base}/assets/generated/{tmp_aud_name}"

        logger.info(f"Enviando job Kling Avatar v2 para fal.ai ({model}, ~{duration_seconds:.1f}s)...")
        job = _submit_and_poll_fal(
            model=model,
            payload={
                "image_url": image_url,
                "audio_url": audio_url,
                "prompt": prompt,
            },
            fal_key=fal_key,
            max_wait_seconds=max_wait_seconds,
            poll_interval=6.0,
        )
        if not job.get("ok"):
            return job

        video_url = str(((job.get("data") or {}).get("video") or {}).get("url") or "").strip()
        if not video_url:
            return {"ok": False, "model": model, "error": f"fal.ai não retornou video.url: {job.get('data')}"}

        logger.info("Baixando vídeo real de influencer da fal.ai...")
        _download_file(video_url, out_mp4_path, timeout=120)
        if not os.path.isfile(out_mp4_path) or os.path.getsize(out_mp4_path) < 50_000:
            return {"ok": False, "model": model, "error": "Vídeo baixado da fal.ai está vazio ou corrompido"}

        return {
            "ok": True,
            "model": model,
            "request_id": job.get("request_id"),
            "video_path": out_mp4_path,
            "remote_url": video_url,
            "elapsed_seconds": job.get("elapsed_seconds"),
        }
    except Exception as exc:
        logger.warning(f"Erro no motor fal.ai Kling Avatar: {exc}")
        return {"ok": False, "model": model, "error": str(exc)}
    finally:
        for p in (tmp_img_pub, tmp_aud_pub):
            try:
                if os.path.isfile(p):
                    os.remove(p)
            except Exception:
                pass
