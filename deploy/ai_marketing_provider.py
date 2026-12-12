# ==============================================================================
# RADAR COORDINATOR - PROVEDOR UNIFICADO DE IA PARA MARKETING (CLAUDE + BACKUP)
# ==============================================================================
# Hierarquia automática (AI_PROVIDER=auto):
#   1) Anthropic Claude (ANTHROPIC_API_KEY) -> Diretor de Marketing, Copy e Growth
#   2) Meta Muse (MODEL_API_KEY) -> se configurado
#   3) Google Gemini (GEMINI_API_KEY) -> backup automático zero-downtime
# ==============================================================================

import json
import logging
import os
import re
from typing import Any, Dict, List, Optional, Tuple
from urllib import error as urllib_error
from urllib import request as urllib_request

try:
    import requests as _requests
except ImportError:
    _requests = None

logger = logging.getLogger("AiMarketingProvider")


def _http_post_json(
    url: str,
    payload: Dict[str, Any],
    headers: Optional[Dict[str, str]] = None,
    timeout: int = 45,
) -> Tuple[int, str]:
    req_headers = {"Content-Type": "application/json", **(headers or {})}
    if _requests is not None:
        resp = _requests.post(url, json=payload, headers=req_headers, timeout=timeout)
        return resp.status_code, resp.text

    body = json.dumps(payload).encode("utf-8")
    req = urllib_request.Request(url, data=body, headers=req_headers, method="POST")
    try:
        with urllib_request.urlopen(req, timeout=timeout) as resp:
            return resp.getcode(), resp.read().decode("utf-8", errors="replace")
    except urllib_error.HTTPError as http_err:
        err_body = http_err.read().decode("utf-8", errors="replace") if http_err.fp else str(http_err)
        return http_err.code, err_body


_PLACEHOLDER_PREFIXES = (
    "sua_",
    "seu_",
    "your_",
    "coloque_",
    "changeme",
    "xxx",
)

REAL_PLAN_SUMMARY = (
    "Planos oficiais Radar Coordinator: "
    "7 dias grátis para testar | "
    "Semanal PIX R$ 25,00 (7 dias) | "
    "Mensal PRO R$ 99,90 (30 dias) | "
    "Anual VIP R$ 650,00 (365 dias, equivalente a R$ 54,16/mês)."
)

APP_MARKETING_CONTEXT = (
    "Produto: Radar Coordinator (APK Android focado em entregadores e motoristas de app no Brasil: "
    "iFood, 99, Uber, Lalamove). "
    "Diferencial #1: MESCLAGEM MULTI-APP inteligente (combina iFood + 99 + Uber no mesmo sentido sem atrasar entrega "
    "e dobra o ganho para R$ 5+/km). Também calcula R$/km real no fone de ouvido em leitura 100% passiva "
    "(zero clique automático, zero risco de bloqueio). "
    f"{REAL_PLAN_SUMMARY}"
)


def _clean_secret(value: str) -> str:
    val = (value or "").strip()
    if not val:
        return ""
    lower = val.lower()
    if any(lower.startswith(prefix) for prefix in _PLACEHOLDER_PREFIXES):
        return ""
    return val


def get_claude_api_key() -> str:
    return _clean_secret(
        os.getenv("ANTHROPIC_API_KEY", "") or os.getenv("CLAUDE_API_KEY", "")
    )


def get_muse_api_key() -> str:
    return _clean_secret(
        os.getenv("MODEL_API_KEY", "") or os.getenv("META_MODEL_API_KEY", "")
    )


def get_gemini_api_key() -> str:
    return _clean_secret(os.getenv("GEMINI_API_KEY", ""))


def get_muse_base_url() -> str:
    return (
        os.getenv("META_MODEL_API_BASE", "https://api.meta.ai/v1")
        .strip()
        .rstrip("/")
    )


def resolve_ai_provider() -> str:
    """
    Resolve automaticamente o provedor de IA:
    - AI_PROVIDER=claude|muse|gemini|auto (padrão: auto)
    - Em auto: Claude (Anthropic) -> Meta Muse -> Google Gemini -> fallback.
    """
    forced = os.getenv("AI_PROVIDER", "auto").strip().lower()
    claude_key = get_claude_api_key()
    muse_key = get_muse_api_key()
    gemini_key = get_gemini_api_key()

    if forced in ("claude", "anthropic"):
        if claude_key:
            return "claude"
        return "gemini" if gemini_key else ("muse" if muse_key else "fallback")
    if forced == "muse":
        return "muse" if muse_key else ("claude" if claude_key else ("gemini" if gemini_key else "fallback"))
    if forced == "gemini":
        return "gemini" if gemini_key else ("claude" if claude_key else ("muse" if muse_key else "fallback"))

    if claude_key:
        return "claude"
    if muse_key:
        return "muse"
    if gemini_key:
        return "gemini"
    return "fallback"


def get_provider_status() -> Dict[str, Any]:
    active = resolve_ai_provider()
    claude_key = get_claude_api_key()
    muse_key = get_muse_api_key()
    gemini_key = get_gemini_api_key()
    return {
        "active_provider": active,
        "configured_single_key": active in ("claude", "muse", "gemini"),
        "claude_configured": bool(claude_key),
        "muse_configured": bool(muse_key),
        "gemini_configured": bool(gemini_key),
        "claude_model": os.getenv("CLAUDE_MODEL", "claude-sonnet-4-6"),
        "claude_fast_model": os.getenv("CLAUDE_FAST_MODEL", "claude-haiku-4-5"),
        "muse_text_model": os.getenv("MUSE_TEXT_MODEL", "muse-spark-1.1"),
        "muse_fast_model": os.getenv("MUSE_FAST_MODEL", "muse-ember-1.0"),
        "muse_image_model": os.getenv("MUSE_IMAGE_MODEL", "muse-image-1.0"),
        "muse_video_model": os.getenv("MUSE_VIDEO_MODEL", "muse-video-1.0"),
        "gemini_model": os.getenv("GEMINI_MODEL", "gemini-3.5-flash-lite"),
    }


def _extract_json_payload(raw_text: str) -> Any:
    text = (raw_text or "").strip()
    if not text:
        raise ValueError("Resposta vazia da IA.")

    # Remove cercas markdown ```json ... ``` se presentes
    fence_match = re.search(r"```(?:json)?\s*([\s\S]*?)\s*```", text)
    if fence_match:
        text = fence_match.group(1).strip()

    try:
        return json.loads(text)
    except json.JSONDecodeError:
        # Tenta extrair primeiro objeto ou array JSON válido
        for open_ch, close_ch in (("[", "]"), ("{", "}")):
            start = text.find(open_ch)
            end = text.rfind(close_ch)
            if start != -1 and end > start:
                return json.loads(text[start : end + 1])
        raise


def _extract_muse_text(data: Dict[str, Any]) -> str:
    if isinstance(data.get("output_text"), str) and data["output_text"].strip():
        return data["output_text"].strip()

    output = data.get("output")
    if isinstance(output, list):
        chunks: List[str] = []
        for item in output:
            if not isinstance(item, dict):
                continue
            content = item.get("content")
            if isinstance(content, str):
                chunks.append(content)
            elif isinstance(content, list):
                for part in content:
                    if isinstance(part, dict) and isinstance(part.get("text"), str):
                        chunks.append(part["text"])
        if chunks:
            return "\n".join(chunks).strip()

    choices = data.get("choices")
    if isinstance(choices, list) and choices:
        msg = choices[0].get("message") or {}
        if isinstance(msg.get("content"), str):
            return msg["content"].strip()

    return ""


def _call_muse_text(
    system_prompt: str,
    user_prompt: str,
    model: Optional[str] = None,
    temperature: float = 0.5,
    timeout: int = 25,
) -> str:
    api_key = get_muse_api_key()
    if not api_key:
        raise RuntimeError("MODEL_API_KEY do Meta Muse não configurada.")

    base_url = get_muse_base_url()
    target_model = model or os.getenv("MUSE_TEXT_MODEL", "muse-spark-1.1")
    headers = {
        "Authorization": f"Bearer {api_key}",
        "Content-Type": "application/json",
    }

    # 1. Endpoint oficial /v1/responses (Meta Model API)
    responses_url = f"{base_url}/responses"
    responses_payload = {
        "model": target_model,
        "instructions": system_prompt,
        "input": user_prompt,
        "temperature": temperature,
    }
    status_code, resp_text = _http_post_json(
        responses_url, responses_payload, headers=headers, timeout=timeout
    )
    if status_code in (404, 405):
        # 2. Fallback automático para proxies OpenAI-compatible (/v1/chat/completions)
        chat_url = f"{base_url}/chat/completions"
        chat_payload = {
            "model": target_model,
            "messages": [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": user_prompt},
            ],
            "temperature": temperature,
        }
        status_code, resp_text = _http_post_json(
            chat_url, chat_payload, headers=headers, timeout=timeout
        )

    if status_code >= 400:
        raise RuntimeError(f"Meta Muse HTTP {status_code}: {resp_text[:240]}")

    text = _extract_muse_text(json.loads(resp_text))
    if not text:
        raise RuntimeError("Meta Muse retornou resposta sem texto.")
    return text


def _call_gemini_text(
    system_prompt: str,
    user_prompt: str,
    json_mode: bool = False,
    temperature: float = 0.5,
    timeout: int = 25,
) -> str:
    api_key = get_gemini_api_key()
    if not api_key:
        raise RuntimeError("GEMINI_API_KEY não configurada.")

    model_name = os.getenv("GEMINI_MODEL", "gemini-3.5-flash-lite").strip()
    url = (
        f"https://generativelanguage.googleapis.com/v1beta/models/"
        f"{model_name}:generateContent?key={api_key}"
    )

    gen_config: Dict[str, Any] = {"temperature": temperature}
    if json_mode:
        gen_config["responseMimeType"] = "application/json"

    payload = {
        "systemInstruction": {"parts": [{"text": system_prompt}]},
        "contents": [{"role": "user", "parts": [{"text": user_prompt}]}],
        "generationConfig": gen_config,
    }
    status_code, resp_text = _http_post_json(url, payload, timeout=timeout)
    if status_code >= 400:
        raise RuntimeError(f"Gemini HTTP {status_code}: {resp_text[:240]}")

    data = json.loads(resp_text)
    candidates = data.get("candidates") or []
    if not candidates:
        raise RuntimeError("Gemini não retornou candidatos.")
    parts = ((candidates[0].get("content") or {}).get("parts")) or []
    text = "".join(
        p.get("text", "") for p in parts if isinstance(p, dict)
    ).strip()
    if not text:
        raise RuntimeError("Gemini retornou resposta vazia.")
    return text


def _call_claude_text(
    system_prompt: str,
    user_prompt: str,
    fast: bool = False,
    json_mode: bool = False,
    temperature: float = 0.5,
    max_tokens: int = 2048,
    timeout: int = 60,
) -> Tuple[str, str]:
    """Chama a Anthropic Messages API (/v1/messages) com fallback automático de versão de modelo."""
    api_key = get_claude_api_key()
    if not api_key:
        raise RuntimeError("ANTHROPIC_API_KEY não configurada.")

    primary_model = (
        os.getenv("CLAUDE_FAST_MODEL", "claude-haiku-4-5").strip()
        if fast
        else os.getenv("CLAUDE_MODEL", "claude-sonnet-4-6").strip()
    )
    fallback_models = (
        ["claude-haiku-5-5", "claude-haiku-4-5", "claude-3-5-haiku-latest"]
        if fast
        else ["claude-sonnet-5-5", "claude-sonnet-4-6", "claude-sonnet-4-5", "claude-3-7-sonnet-latest", "claude-3-5-sonnet-latest"]
    )
    candidates: List[str] = []
    for m in [primary_model, *fallback_models]:
        if m and m not in candidates:
            candidates.append(m)

    sys_text = system_prompt.strip()
    if json_mode:
        sys_text += "\n\nIMPORTANTE: Responda EXCLUSIVAMENTE com JSON válido puro, sem texto fora do JSON."

    headers = {
        "x-api-key": api_key,
        "anthropic-version": "2023-06-01",
        "Content-Type": "application/json",
    }
    url = "https://api.anthropic.com/v1/messages"
    last_err = ""

    for model_id in candidates:
        is_v5 = "-5-" in model_id
        effective_max_tokens = (
            max(int(max_tokens), 6000 if fast else 12000)
            if is_v5
            else max(256, int(max_tokens))
        )
        payload: Dict[str, Any] = {
            "model": model_id,
            "max_tokens": effective_max_tokens,
            "system": sys_text,
            "messages": [{"role": "user", "content": user_prompt}],
        }
        if is_v5:
            # Claude 5.x usa adaptive thinking no mesmo teto de max_tokens e depreca temperature
            payload["output_config"] = {"effort": "low" if fast else "medium"}
        else:
            payload["temperature"] = min(max(float(temperature), 0.0), 1.0)

        req_timeout = max(int(timeout), 90 if is_v5 else 60)
        status_code, resp_text = _http_post_json(url, payload, headers=headers, timeout=req_timeout)
        if status_code == 400 and "temperature" in resp_text.lower() and "temperature" in payload:
            payload.pop("temperature", None)
            status_code, resp_text = _http_post_json(url, payload, headers=headers, timeout=req_timeout)
        if status_code == 400 and "output_config" in resp_text.lower() and "output_config" in payload:
            payload.pop("output_config", None)
            status_code, resp_text = _http_post_json(url, payload, headers=headers, timeout=req_timeout)
        if status_code == 404 and "model" in resp_text.lower():
            last_err = f"Modelo {model_id} indisponível (404)"
            continue
        if status_code >= 400:
            raise RuntimeError(f"Claude HTTP {status_code}: {resp_text[:280]}")

        data = json.loads(resp_text)
        blocks = data.get("content") or []
        parts = [
            str(b.get("text") or "")
            for b in blocks
            if isinstance(b, dict) and b.get("type") == "text"
        ]
        text = "".join(parts).strip()
        if not text:
            raise RuntimeError(f"Claude ({model_id}) retornou resposta vazia.")
        return text, model_id

    raise RuntimeError(f"Nenhum modelo Claude disponível na conta ({last_err}).")


def generate_text(
    system_prompt: str,
    user_prompt: str,
    fast: bool = False,
    json_mode: bool = False,
    temperature: float = 0.5,
    max_tokens: int = 2048,
    timeout: int = 60,
) -> Dict[str, Any]:
    """
    Executa geração de texto priorizando Claude (Anthropic) e com fallback automático
    para Gemini / Muse caso haja indisponibilidade temporária.
    Retorna {"ok": bool, "provider": str, "model": str, "text": str, "error": Optional[str]}.
    """
    primary = resolve_ai_provider()
    if primary == "fallback":
        return {
            "ok": False,
            "provider": "fallback",
            "model": "",
            "text": "",
            "error": "Nenhuma chave (ANTHROPIC_API_KEY, MODEL_API_KEY ou GEMINI_API_KEY) configurada.",
        }

    # Monta ordem de tentativa (primário + backups configurados para nunca parar o funil)
    order: List[str] = [primary]
    for alt, has_key in (
        ("claude", bool(get_claude_api_key())),
        ("gemini", bool(get_gemini_api_key())),
        ("muse", bool(get_muse_api_key())),
    ):
        if has_key and alt not in order:
            order.append(alt)

    last_err = ""
    for prov in order:
        try:
            if prov == "claude":
                text, used_model = _call_claude_text(
                    system_prompt=system_prompt,
                    user_prompt=user_prompt,
                    fast=fast,
                    json_mode=json_mode,
                    temperature=temperature,
                    max_tokens=max_tokens,
                    timeout=timeout,
                )
                return {"ok": True, "provider": f"claude:{used_model}", "model": used_model, "text": text, "error": None}
            if prov == "muse":
                model = (
                    os.getenv("MUSE_FAST_MODEL", "muse-ember-1.0")
                    if fast
                    else os.getenv("MUSE_TEXT_MODEL", "muse-spark-1.1")
                )
                text = _call_muse_text(
                    system_prompt=system_prompt,
                    user_prompt=user_prompt,
                    model=model,
                    temperature=temperature,
                    timeout=timeout,
                )
                return {"ok": True, "provider": "muse", "model": model, "text": text, "error": None}
            text = _call_gemini_text(
                system_prompt=system_prompt,
                user_prompt=user_prompt,
                json_mode=json_mode,
                temperature=temperature,
                timeout=timeout,
            )
            return {
                "ok": True,
                "provider": "gemini",
                "model": os.getenv("GEMINI_MODEL", "gemini-3.5-flash-lite"),
                "text": text,
                "error": None,
            }
        except Exception as exc:
            last_err = f"{prov}: {exc}"
            logger.warning(f"Falha no provedor {prov} ({exc}); tentando próximo backup...")

    return {"ok": False, "provider": primary, "model": "", "text": "", "error": last_err}


def _fallback_marketing_batch(pillar: str, quantity: int) -> List[Dict[str, Any]]:
    templates = [
        {
            "title": "Corrida de R$ 6 por 9 km? Como parar de pagar pra trabalhar",
            "hook": "Se tocou corrida de R$ 6,00 pra rodar 9 km, você acabou de perder dinheiro do pneu e da gasolina.",
            "script": (
                "Na pista não dá pra fazer conta de cabeça cortando corredor. "
                "O Radar Coordinator lê a oferta na hora e fala no teu fone: quanto dá por km e se vale aceitar ou deixar passar. "
                "Testa no plano Semanal de R$ 25 e vê na primeira noite quanto sobra no bolso."
            ),
            "ad_copy": (
                "Pare de aceitar corrida no prejuízo! 🏍️💨 O Radar Coordinator calcula o R$/km real "
                "e avisa direto no fone de ouvido antes de você aceitar no iFood, 99 ou Uber. "
                "Baixe o APK e comece no Semanal de R$ 25,00."
            ),
            "muse_video_prompt": (
                "POV realistic smartphone vlog filmed by a Brazilian delivery rider mounted on motorcycle handlebar at golden hour, "
                "showing a clean dark radar overlay reading R$ 2.85/km ACEITAR with crisp Portuguese voiceover, urban São Paulo street."
            ),
            "cta_trigger": "LUCRO",
            "pillar": pillar,
        },
        {
            "title": "Mesclagem Inteligente: Pacote 99 + Passageiro sem stress",
            "hook": "Imagina pegar um pacote na 99 e já encaixar um passageiro na mesma direção com zero desvio?",
            "script": (
                "Com baú na moto ou porta-malas no carro, o Radar Coordinator avalia se dá pra levar o pacote e embarcar o passageiro "
                "na sequência certa, sem atrasar entrega e protegendo sua nota 5 estrelas. É matemática de rua automática no fone."
            ),
            "ad_copy": (
                "Dobre seu ganho por hora com mesclagem inteligente de corrida + entrega! 🔥 "
                "O app analisa seu veículo (moto com baú ou carro) e calcula o encaixe seguro em segundos."
            ),
            "muse_video_prompt": (
                "Authentic Brazilian moto-courier POV vlog in São Paulo traffic, rider wearing helmet intercom explaining "
                "hybrid package plus passenger route chaining, dynamic HUD overlay showing R$ 38.00 combined route."
            ),
            "cta_trigger": "MESCLAGEM",
            "pillar": pillar,
        },
        {
            "title": "Quanto custa rodar no escuro sem filtro de R$/km",
            "hook": "Você rodou 12 horas hoje e quando fechou o app faltou dinheiro pro óleo e gasolina?",
            "script": (
                "O segredo dos caras que fazem mais grana na praça não é correr mais rápido — é filtrar melhor. "
                "Com meta mínima de R$/km configurada, você só aceita o que coloca lucro líquido no bolso."
            ),
            "ad_copy": (
                "Menos km rodado, mais dinheiro limpo no fim do turno. 📊 "
                "Configure sua meta mínima por km e deixe o copiloto de voz filtrar as ofertas pra você."
            ),
            "muse_video_prompt": (
                "Realistic night shift delivery rider stopping near well-lit gas station in Brazil, checking phone dashboard "
                "with emerald green profit summary, cinematic handheld vlog style with natural ambient street sound."
            ),
            "cta_trigger": "MOTO",
            "pillar": pillar,
        },
    ]
    result: List[Dict[str, Any]] = []
    for idx in range(max(1, min(quantity, 10))):
        base = dict(templates[idx % len(templates)])
        base["id"] = f"MKT-{idx + 1:02d}"
        result.append(base)
    return result


def generate_marketing_copy_batch(
    pillar: str = "MESCLAGEM_E_LUCRO",
    quantity: int = 3,
    context_notes: str = "",
) -> Dict[str, Any]:
    """
    Gera roteiros curtos estilo vlog/Reels, copy de anúncio Meta Ads e prompts para Muse Video/Image
    usando apenas a única chave configurada (Meta Muse ou Gemini).
    """
    qty = max(1, min(int(quantity), 10))
    system_prompt = (
        "Você é um estrategista de performance e roteirista sênior para motoristas e entregadores no Brasil. "
        f"{APP_MARKETING_CONTEXT} "
        "Responda ESTRITAMENTE em JSON válido: um array com exatamente "
        f"{qty} objetos contendo as chaves: "
        '"title", "hook", "script", "ad_copy", "muse_video_prompt", "cta_trigger", "pillar". '
        "Regras: linguagem natural de rua (PT-BR, sem parecer robô), sem promessas irreais ou garantias ilegais, "
        "foco em R$/km real, segurança com voz no fone e mesclagem inteligente de rotas."
    )
    user_prompt = (
        f"Pilar de campanha: {pillar}. "
        f"Contexto do dia: {context_notes or 'Clima urbano misto, foco em entrega rápida e corrida com lucro real'}. "
        f"Gere {qty} variações prontas para Reels/TikTok estilo vlog realista + anúncio Meta Ads."
    )

    res = generate_text(
        system_prompt=system_prompt,
        user_prompt=user_prompt,
        fast=False,
        json_mode=True,
        temperature=0.65,
    )
    if res["ok"]:
        try:
            parsed = _extract_json_payload(res["text"])
            if isinstance(parsed, dict) and isinstance(parsed.get("items"), list):
                parsed = parsed["items"]
            if isinstance(parsed, list) and parsed:
                cleaned = []
                for idx, item in enumerate(parsed[:qty]):
                    if not isinstance(item, dict):
                        continue
                    cleaned.append(
                        {
                            "id": f"AI-{idx + 1:02d}",
                            "title": str(item.get("title") or "Roteiro Radar Coordinator"),
                            "hook": str(item.get("hook") or ""),
                            "script": str(item.get("script") or ""),
                            "ad_copy": str(item.get("ad_copy") or ""),
                            "muse_video_prompt": str(item.get("muse_video_prompt") or ""),
                            "cta_trigger": str(item.get("cta_trigger") or "MOTO").upper(),
                            "pillar": str(item.get("pillar") or pillar),
                        }
                    )
                if cleaned:
                    return {
                        "provider": res["provider"],
                        "fallback_mode": False,
                        "items": cleaned,
                    }
        except Exception as exc:
            logger.warning(f"Erro ao interpretar JSON de marketing ({res['provider']}): {exc}")

    return {
        "provider": res["provider"],
        "fallback_mode": True,
        "error": res.get("error"),
        "items": _fallback_marketing_batch(pillar, qty),
    }


def generate_muse_media_asset(
    prompt: str,
    media_type: str = "image",
    aspect_ratio: str = "9:16",
) -> Dict[str, Any]:
    """
    Gera criativo visual (imagem ou vídeo curto) via Meta Muse quando MODEL_API_KEY está ativa.
    Caso esteja operando apenas com GEMINI_API_KEY, devolve o prompt pronto sem erro fatal.
    """
    muse_key = get_muse_api_key()
    clean_type = "video" if str(media_type).lower() == "video" else "image"
    if not muse_key:
        return {
            "ok": False,
            "requires_muse_key": True,
            "provider": resolve_ai_provider(),
            "media_type": clean_type,
            "prompt": prompt,
            "message": (
                "Prompt pronto! Para renderizar mídia automática via API aqui na VPS, "
                "preencha MODEL_API_KEY (Meta Muse) no .env."
            ),
        }

    base_url = get_muse_base_url()
    headers = {
        "Authorization": f"Bearer {muse_key}",
        "Content-Type": "application/json",
    }

    if clean_type == "video":
        endpoint = f"{base_url}/videos/generations"
        payload = {
            "model": os.getenv("MUSE_VIDEO_MODEL", "muse-video-1.0"),
            "prompt": prompt,
            "aspect_ratio": aspect_ratio,
        }
    else:
        endpoint = f"{base_url}/images/generations"
        payload = {
            "model": os.getenv("MUSE_IMAGE_MODEL", "muse-image-1.0"),
            "prompt": prompt,
            "aspect_ratio": aspect_ratio,
        }

    try:
        status_code, resp_text = _http_post_json(
            endpoint, payload, headers=headers, timeout=60
        )
        if status_code >= 400:
            return {
                "ok": False,
                "provider": "muse",
                "media_type": clean_type,
                "prompt": prompt,
                "status_code": status_code,
                "error": resp_text[:300],
            }
        return {
            "ok": True,
            "provider": "muse",
            "media_type": clean_type,
            "prompt": prompt,
            "result": json.loads(resp_text),
        }
    except Exception as exc:
        return {
            "ok": False,
            "provider": "muse",
            "media_type": clean_type,
            "prompt": prompt,
            "error": str(exc),
        }


def generate_whatsapp_sales_reply(
    user_message: str,
    history: Optional[List[Dict[str, str]]] = None,
    apk_download_url: str = "",
) -> Dict[str, Any]:
    """
    Gera resposta consultiva para leads no WhatsApp usando a chave única configurada
    (Meta Muse Ember/Spark ou Gemini Flash).
    """
    hist_lines = []
    for h in (history or [])[-6:]:
        role = "Motorista" if h.get("role") == "user" else "Atendente"
        hist_lines.append(f"{role}: {h.get('message', '')}")
    hist_block = "\n".join(hist_lines) if hist_lines else "(primeiro contato)"

    system_prompt = (
        "Você é o atendente comercial do Radar Coordinator no WhatsApp. "
        f"{APP_MARKETING_CONTEXT} "
        f"Link oficial do app/página: {apk_download_url or 'solicitar no atendimento'}. "
        "Responda curto (máx 4 linhas + 1 pergunta ou próximo passo claro), em português brasileiro natural de motoboy/motorista, "
        "sem inventar código PIX falso e sem prometer ganhos garantidos. "
        "Responda em JSON com as chaves: "
        '"reply" (texto para WhatsApp), "intent" ("PRICE"|"TECH"|"PIX_REQUEST"|"GREETING"|"GENERAL"), "is_objection" (boolean).'
    )
    user_prompt = (
        f"Histórico recente:\n{hist_block}\n\n"
        f"Nova mensagem do lead: {user_message}"
    )

    res = generate_text(
        system_prompt=system_prompt,
        user_prompt=user_prompt,
        fast=True,
        json_mode=True,
        temperature=0.4,
    )
    if res["ok"]:
        try:
            parsed = _extract_json_payload(res["text"])
            if isinstance(parsed, dict) and parsed.get("reply"):
                return {
                    "ok": True,
                    "provider": res["provider"],
                    "reply": str(parsed["reply"]).strip(),
                    "intent": str(parsed.get("intent") or "GENERAL").upper(),
                    "is_objection": bool(parsed.get("is_objection", False)),
                }
        except Exception:
            if res["text"].strip():
                return {
                    "ok": True,
                    "provider": res["provider"],
                    "reply": res["text"].strip(),
                    "intent": "GENERAL",
                    "is_objection": False,
                }

    return {
        "ok": False,
        "provider": res["provider"],
        "reply": "",
        "intent": "FALLBACK",
        "is_objection": False,
        "error": res.get("error"),
    }
