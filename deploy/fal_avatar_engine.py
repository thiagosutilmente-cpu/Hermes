#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - MOTOR DE INFLUENCER REAL FAL.AI (KLING AVATAR V2)
# ==============================================================================
# Transforma o apresentador + áudio PT-BR em vídeo real de influencer falando,
# piscando, mexendo a boca e gesticulando em sincronia perfeita via fal.ai Queue API.
# ==============================================================================

import json
import logging
import os
import shutil
import time
import uuid
from typing import Any, Dict, Optional, Tuple
from urllib import error as urllib_error
from urllib import request as urllib_request

try:
    import requests as _requests
except ImportError:
    _requests = None

logger = logging.getLogger("FalAvatarEngine")

DEFAULT_FAL_MODEL = "fal-ai/kling-video/ai-avatar/v2/standard"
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
    timeout: int = 30,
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
    Retorna {"ok": bool, "video_path": str, "model": str, "error": str}.
    """
    fal_key = os.getenv("FAL_KEY", "").strip()
    if not fal_key:
        return {"ok": False, "error": "FAL_KEY não configurada no .env"}

    model = os.getenv("FAL_AVATAR_MODEL", DEFAULT_FAL_MODEL).strip() or DEFAULT_FAL_MODEL
    base = public_base_url.strip().rstrip("/")

    # Publica temporariamente a imagem e o áudio na pasta Nginx pública da VPS (removidos ao final)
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

        submit_url = f"https://queue.fal.run/{model}"
        logger.info(f"Enviando job Kling Avatar v2 para fal.ai ({model}, ~{duration_seconds:.1f}s)...")
        st, sub_data = _fal_request(
            "POST",
            submit_url,
            fal_key,
            payload={
                "image_url": image_url,
                "audio_url": audio_url,
                "prompt": prompt,
            },
            timeout=35,
        )
        if st >= 400:
            err_detail = sub_data.get("detail") or sub_data.get("error") or str(sub_data)[:240]
            return {"ok": False, "model": model, "error": f"fal.ai submit HTTP {st}: {err_detail}"}

        request_id = str(sub_data.get("request_id") or "").strip()
        status_url = str(sub_data.get("status_url") or "").strip()
        response_url = str(sub_data.get("response_url") or "").strip()

        if not status_url and request_id:
            # Subpath padrão fal.ai usa os 2 primeiros segmentos do modelo
            root_model = "/".join(model.split("/")[:2])
            status_url = f"https://queue.fal.run/{root_model}/requests/{request_id}/status"
            response_url = f"https://queue.fal.run/{root_model}/requests/{request_id}"

        if not status_url or not response_url:
            return {"ok": False, "model": model, "error": f"Resposta sem status_url da fal.ai: {sub_data}"}

        started = time.time()
        last_status = "IN_QUEUE"
        last_log_t = started
        while (time.time() - started) < max_wait_seconds:
            time.sleep(6.0)
            st_p, poll_data = _fal_request("GET", status_url, fal_key, timeout=20)
            if st_p >= 400:
                continue
            cur_status = str(poll_data.get("status") or "").upper()
            now = time.time()
            if cur_status != last_status or (now - last_log_t) >= 30.0:
                logger.info(f"fal.ai ({request_id[:8]}): {cur_status} ({int(now - started)}s)")
                last_status = cur_status
                last_log_t = now
            if cur_status == "COMPLETED":
                break
            if cur_status in ("FAILED", "CANCELLED", "ERROR"):
                return {
                    "ok": False,
                    "model": model,
                    "error": f"fal.ai job falhou ({cur_status}): {poll_data.get('error') or poll_data}",
                }
        else:
            return {"ok": False, "model": model, "error": f"Timeout ({max_wait_seconds}s) aguardando fal.ai"}

        st_r, res_data = _fal_request("GET", response_url, fal_key, timeout=30)
        if st_r >= 400:
            return {"ok": False, "model": model, "error": f"fal.ai result HTTP {st_r}: {res_data}"}

        video_node = res_data.get("video") or {}
        video_url = str(video_node.get("url") or "").strip()
        if not video_url:
            return {"ok": False, "model": model, "error": f"fal.ai não retornou video.url: {res_data}"}

        logger.info(f"Baixando vídeo real de influencer da fal.ai...")
        _download_file(video_url, out_mp4_path, timeout=120)
        if not os.path.isfile(out_mp4_path) or os.path.getsize(out_mp4_path) < 50_000:
            return {"ok": False, "model": model, "error": "Vídeo baixado da fal.ai está vazio ou corrompido"}

        return {
            "ok": True,
            "model": model,
            "request_id": request_id,
            "video_path": out_mp4_path,
            "remote_url": video_url,
            "elapsed_seconds": round(time.time() - started, 1),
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
