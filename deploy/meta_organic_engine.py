# ==============================================================================
# RADAR COORDINATOR - META ORGANIC GROWTH & COMMENT-TO-DM ENGINE (24/7 VPS)
# ==============================================================================
# Automação completa de marketing orgânico no ecossistema Meta:
#   - Facebook Page (Graph API v21.0: /feed, /photos, /videos)
#   - Instagram Business (Graph API v21.0: /media + /media_publish para Feed/Reels)
#   - Webhook Comment-to-DM (Instagram Comments + Facebook Comments -> DM Privada)
#   - Atendimento consultivo automático no Instagram Direct e Facebook Messenger
#   - Geração de roteiros, legendas e prompts Muse via chave única (Muse ou Gemini)
# ==============================================================================

import base64
import json
import logging
import os
import re
import sqlite3
import time
import uuid
from datetime import datetime
from typing import Any, Dict, List, Optional, Tuple
from urllib import error as urllib_error
from urllib import parse as urllib_parse
from urllib import request as urllib_request

try:
    import requests as _requests
except ImportError:
    _requests = None

logger = logging.getLogger("MetaOrganicEngine")

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DB_PATH = os.path.join(BASE_DIR, "jarvis_meta_organic.db")
GRAPH_API_VERSION = "v21.0"
GRAPH_API_BASE_URL = f"https://graph.facebook.com/{GRAPH_API_VERSION}"

_PLACEHOLDER_PREFIXES = (
    "sua_",
    "seu_",
    "your_",
    "coloque_",
    "changeme",
    "xxx",
    "preencha",
)

try:
    from ai_marketing_provider import (
        generate_marketing_copy_batch as ai_generate_marketing_copy_batch,
        generate_muse_media_asset as ai_generate_muse_media_asset,
        generate_whatsapp_sales_reply as ai_generate_sales_reply,
        get_provider_status as ai_get_provider_status,
    )
except Exception:
    ai_generate_marketing_copy_batch = None
    ai_generate_muse_media_asset = None
    ai_generate_sales_reply = None

    def ai_get_provider_status() -> Dict[str, Any]:
        return {"active_provider": "fallback", "configured_single_key": False}


def _clean_secret(value: Optional[str]) -> str:
    val = (value or "").strip()
    if not val:
        return ""
    lower = val.lower()
    if any(lower.startswith(p) for p in _PLACEHOLDER_PREFIXES):
        return ""
    return val


def _get_public_base_url() -> str:
    raw = os.getenv("PUBLIC_BASE_URL", "https://radar.coreclube333.com").strip().rstrip("/")
    if not raw:
        return "https://radar.coreclube333.com"
    if re.match(r"^https?://\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?$", raw, re.IGNORECASE):
        return "https://radar.coreclube333.com"
    if raw.lower().startswith("http://radar.coreclube333.com"):
        return "https://radar.coreclube333.com"
    return raw


def _get_apk_download_url() -> str:
    base = _get_public_base_url()
    raw = os.getenv("APK_DOWNLOAD_URL", f"{base}/RadarCoordinator.apk").strip()
    return raw or f"{base}/RadarCoordinator.apk"


def get_generated_assets_dir() -> str:
    preferred = "/var/www/html/assets/generated"
    if os.path.isdir("/var/www/html") and os.access("/var/www/html", os.W_OK):
        os.makedirs(preferred, exist_ok=True)
        return preferred
    local_dir = os.path.join(BASE_DIR, "assets", "generated")
    os.makedirs(local_dir, exist_ok=True)
    return local_dir


def _http_request(
    method: str,
    url: str,
    params: Optional[Dict[str, Any]] = None,
    data: Optional[Dict[str, Any]] = None,
    json_body: Optional[Dict[str, Any]] = None,
    timeout: int = 20,
) -> Tuple[int, str]:
    clean_method = method.upper()
    if params:
        sep = "&" if "?" in url else "?"
        url = f"{url}{sep}{urllib_parse.urlencode(params)}"

    if _requests is not None:
        resp = _requests.request(
            clean_method,
            url,
            data=data,
            json=json_body,
            timeout=timeout,
        )
        return resp.status_code, resp.text

    headers: Dict[str, str] = {}
    body_bytes: Optional[bytes] = None
    if json_body is not None:
        headers["Content-Type"] = "application/json"
        body_bytes = json.dumps(json_body).encode("utf-8")
    elif data is not None:
        headers["Content-Type"] = "application/x-www-form-urlencoded"
        body_bytes = urllib_parse.urlencode(data).encode("utf-8")

    req = urllib_request.Request(url, data=body_bytes, headers=headers, method=clean_method)
    try:
        with urllib_request.urlopen(req, timeout=timeout) as resp:
            return resp.getcode(), resp.read().decode("utf-8", errors="replace")
    except urllib_error.HTTPError as err:
        err_text = err.read().decode("utf-8", errors="replace") if err.fp else str(err)
        return err.code, err_text


def _get_conn() -> sqlite3.Connection:
    conn = sqlite3.connect(DB_PATH, timeout=30.0)
    conn.execute("PRAGMA journal_mode = WAL;")
    conn.execute("PRAGMA busy_timeout = 30000;")
    return conn


def init_meta_organic_db() -> None:
    public_url = _get_public_base_url()
    plans_url = f"{public_url}/#planos"
    apk_url = _get_apk_download_url()

    with _get_conn() as conn:
        c = conn.cursor()
        c.execute(
            """
            CREATE TABLE IF NOT EXISTS organic_config (
                key TEXT PRIMARY KEY,
                value TEXT
            )
            """
        )
        c.execute(
            """
            CREATE TABLE IF NOT EXISTS organic_posts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                channel TEXT NOT NULL,
                pillar TEXT NOT NULL,
                title TEXT NOT NULL,
                caption TEXT NOT NULL,
                reels_script TEXT DEFAULT '',
                muse_video_prompt TEXT DEFAULT '',
                cta_keyword TEXT DEFAULT 'MOTO',
                media_url TEXT DEFAULT '',
                media_type TEXT DEFAULT 'TEXT',
                status TEXT DEFAULT 'READY_TO_PUBLISH',
                fb_post_id TEXT DEFAULT '',
                ig_media_id TEXT DEFAULT '',
                ai_provider TEXT DEFAULT 'fallback',
                error_message TEXT DEFAULT '',
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                published_at TIMESTAMP
            )
            """
        )
        c.execute(
            """
            CREATE TABLE IF NOT EXISTS comment_dm_triggers (
                keyword TEXT PRIMARY KEY,
                comment_reply TEXT NOT NULL,
                dm_message TEXT NOT NULL,
                target_url TEXT DEFAULT '',
                active INTEGER DEFAULT 1,
                hits_count INTEGER DEFAULT 0,
                updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """
        )
        c.execute(
            """
            CREATE TABLE IF NOT EXISTS organic_interactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                event_id TEXT UNIQUE,
                platform TEXT NOT NULL,
                sender_id TEXT DEFAULT '',
                sender_name TEXT DEFAULT '',
                inbound_text TEXT DEFAULT '',
                matched_keyword TEXT DEFAULT '',
                public_reply_text TEXT DEFAULT '',
                dm_reply_text TEXT DEFAULT '',
                delivery_status TEXT DEFAULT 'LOGGED',
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """
        )

        # Triggers otimizados pelo Claude Chief Growth Officer:
        # 1 link HTTPS único e limpo (sem URLs duplicadas ou http://IP), foco em 7 dias grátis + Mesclagem + 3 passos de instalação.
        default_triggers = [
            (
                "MESCLA",
                "Te mandei no Direct como ativar a mesclagem iFood + 99 com 7 dias grátis! Confere lá.",
                (
                    f"Salve guerreiro! Vi que você comentou MESCLA.\n\n"
                    f"O Radar Coordinator junta iFood + 99 no mesmo sentido e fala o R$/km real no seu fone (leitura passiva, sem clique automático).\n\n"
                    f"Teste 7 dias grátis agora:\n{public_url}\n\n"
                    f"Como instalar em 30s:\n"
                    f"1) Toque em Baixar App Android no link acima\n"
                    f"2) Libere 'Instalar apps desconhecidos' no celular\n"
                    f"3) Abra, ative a leitura passiva e teste no fone.\n\n"
                    f"Qualquer dúvida na instalação, me chama aqui que eu te ajudo!"
                ),
                public_url,
            ),
            (
                "MOTO",
                "Te mandei o link oficial dos 7 dias grátis no Direct agora, irmão! Confere lá.",
                (
                    f"Salve guerreiro! Vi seu comentário MOTO.\n\n"
                    f"Comece seus 7 dias grátis no Radar Coordinator (cálculo de R$/km no fone + alerta de mesclagem iFood e 99):\n"
                    f"{public_url}\n\n"
                    f"Instala em 30 segundos:\n"
                    f"1) Baixe o app oficial no botão verde\n"
                    f"2) Autorize 'Fontes desconhecidas'\n"
                    f"3) Ative a leitura passiva e rode com o Jarvis no fone.\n\n"
                    f"Depois dos 7 dias, o Semanal sai só R$ 25 no PIX (1 corrida ruim evitada já paga). Se precisar de ajuda pra instalar, manda aqui!"
                ),
                public_url,
            ),
            (
                "RADAR",
                "Enviei no seu Direct o link dos 7 dias grátis pra ativar o Radar no fone!",
                (
                    f"Fala parceiro! O Radar Coordinator calcula seu R$/km real em tempo real no fone de ouvido e avisa quando dá pra mesclar iFood + 99.\n\n"
                    f"Baixe e teste 7 dias grátis aqui:\n{public_url}\n\n"
                    f"Leitura 100% passiva (sem clique automático e sem pedir senha dos apps). Se travar em qualquer passo, responde aqui que te guio!"
                ),
                public_url,
            ),
            (
                "CHUVA",
                "Mandei no privado o link dos 7 dias grátis pra parar de perder dinheiro na chuva!",
                (
                    f"Irmão, na chuva cada corrida errada custa caro. O Radar barra corrida furada, calcula o R$/km real e avisa no fone sem você tirar a mão do guidão.\n\n"
                    f"Baixe e teste 7 dias grátis:\n{public_url}\n\n"
                    f"Instala em 30s no Android e não pede sua senha do iFood/99. Qualquer dúvida, responde aqui!"
                ),
                public_url,
            ),
            (
                "QUERO",
                "Acabei de mandar seu acesso de 7 dias grátis no Direct! Confere lá.",
                (
                    f"Fechou parceiro! Aqui está o link oficial para baixar o Radar Coordinator e testar 7 dias grátis:\n"
                    f"{public_url}\n\n"
                    f"Em 30 segundos você instala:\n"
                    f"1) Toque no botão verde para baixar o app Android\n"
                    f"2) Libere 'Fontes desconhecidas' no Android\n"
                    f"3) Ative o alerta de voz e veja o R$/km real no fone.\n\n"
                    f"Depois do teste grátis: Semanal R$ 25 | Mensal PRO R$ 99,90 | Anual R$ 650 no PIX. Me avisa aqui se precisar de ajuda!"
                ),
                public_url,
            ),
            (
                "LINK",
                "Link oficial com 7 dias grátis enviado no seu Direct! Dá uma olhada lá.",
                (
                    f"Segue o link oficial e seguro (HTTPS) do Radar Coordinator para testar 7 dias grátis:\n"
                    f"{public_url}\n\n"
                    f"Lá tem o download oficial do app Android, o passo a passo de 30 segundos e os planos PIX Asaas com liberação imediata."
                ),
                public_url,
            ),
            (
                "PRECO",
                "Mandei os valores dos planos e o link dos 7 dias grátis no seu Direct!",
                (
                    f"Você testa 7 dias grátis antes de pagar! Depois, escolhe o plano no PIX (liberação na hora via Asaas):\n\n"
                    f"- Semanal: R$ 25,00 (7 dias)\n"
                    f"- Mensal PRO (Mais escolhido): R$ 99,90 (R$ 3,33/dia)\n"
                    f"- Anual VIP: R$ 650,00 (R$ 54,16/mês)\n\n"
                    f"Veja os planos e baixe o app oficial aqui:\n{plans_url}"
                ),
                plans_url,
            ),
        ]
        default_map = {kw: (comment_rep, dm_msg, url) for kw, comment_rep, dm_msg, url in default_triggers}

        for kw, comment_rep, dm_msg, url in default_triggers:
            c.execute(
                """
                INSERT OR IGNORE INTO comment_dm_triggers (keyword, comment_reply, dm_message, target_url, active)
                VALUES (?, ?, ?, ?, 1)
                """,
                (kw, comment_rep, dm_msg, url),
            )

        # Migração automática de segurança & conversão (Claude CRO v2):
        # 1) Troca qualquer link legado http://<IP> ou http:// inseguro por HTTPS oficial
        # 2) Atualiza triggers padrão antigos com URLs duplicadas ou texto truncado, preservando hits_count
        c.execute("SELECT value FROM organic_config WHERE key = 'dm_triggers_cro_v2_migrated'")
        migrated_row = c.fetchone()
        already_migrated = bool(migrated_row and (migrated_row[0] or "").strip() == "1")

        ip_url_re = re.compile(r"https?://\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?", re.IGNORECASE)
        insecure_domain_re = re.compile(r"http://radar\.coreclube333\.com", re.IGNORECASE)

        c.execute("SELECT keyword, comment_reply, dm_message, target_url FROM comment_dm_triggers")
        existing_rows = c.fetchall()
        for kw, cur_reply, cur_dm, cur_url in existing_rows:
            cur_dm_s = cur_dm or ""
            cur_url_s = cur_url or ""
            has_legacy_ip = bool(ip_url_re.search(cur_dm_s) or ip_url_re.search(cur_url_s))
            has_insecure_http = bool(insecure_domain_re.search(cur_dm_s) or insecure_domain_re.search(cur_url_s))
            has_dup_links = cur_dm_s.count("http") > 1
            looks_truncated = len(cur_dm_s.strip()) < 40 or cur_dm_s.rstrip().endswith(("...", ":", "-"))

            if kw in default_map and (not already_migrated or has_legacy_ip or has_insecure_http or has_dup_links or looks_truncated):
                new_reply, new_dm, new_url = default_map[kw]
                c.execute(
                    """
                    UPDATE comment_dm_triggers
                    SET comment_reply = ?, dm_message = ?, target_url = ?, updated_at = CURRENT_TIMESTAMP
                    WHERE keyword = ?
                    """,
                    (new_reply, new_dm, new_url, kw),
                )
            elif has_legacy_ip or has_insecure_http:
                clean_dm = insecure_domain_re.sub(public_url, ip_url_re.sub(public_url, cur_dm_s))
                clean_url = insecure_domain_re.sub(public_url, ip_url_re.sub(public_url, cur_url_s))
                c.execute(
                    """
                    UPDATE comment_dm_triggers
                    SET dm_message = ?, target_url = ?, updated_at = CURRENT_TIMESTAMP
                    WHERE keyword = ?
                    """,
                    (clean_dm, clean_url, kw),
                )

        if not already_migrated:
            c.execute(
                "INSERT OR REPLACE INTO organic_config (key, value) VALUES ('dm_triggers_cro_v2_migrated', '1')"
            )
        conn.commit()


init_meta_organic_db()


class MetaOrganicEngine:
    """Motor completo de publicação orgânica Meta + Comment-to-DM + Direct/Messenger AI."""

    @staticmethod
    def _get_config_value(key: str) -> str:
        with _get_conn() as conn:
            c = conn.cursor()
            c.execute("SELECT value FROM organic_config WHERE key = ?", (key,))
            row = c.fetchone()
            return (row[0] or "").strip() if row else ""

    @staticmethod
    def _set_config_value(key: str, value: str) -> None:
        with _get_conn() as conn:
            c = conn.cursor()
            c.execute(
                "INSERT OR REPLACE INTO organic_config (key, value) VALUES (?, ?)",
                (key, value),
            )
            conn.commit()

    @staticmethod
    def get_credentials() -> Dict[str, str]:
        meta_token = _clean_secret(os.getenv("META_ACCESS_TOKEN", ""))
        page_id = _clean_secret(os.getenv("META_PAGE_ID", ""))
        ig_user_id = _clean_secret(os.getenv("META_IG_USER_ID", "")) or MetaOrganicEngine._get_config_value("discovered_ig_user_id")
        verify_token = _clean_secret(os.getenv("META_WEBHOOK_VERIFY_TOKEN", ""))
        app_secret = _clean_secret(os.getenv("META_APP_SECRET", ""))
        return {
            "meta_token": meta_token,
            "page_id": page_id,
            "ig_user_id": ig_user_id,
            "verify_token": verify_token,
            "app_secret": app_secret,
        }

    @staticmethod
    def get_status() -> Dict[str, Any]:
        creds = MetaOrganicEngine.get_credentials()
        public_base = _get_public_base_url()
        with _get_conn() as conn:
            c = conn.cursor()
            c.execute("SELECT COUNT(*) FROM organic_posts")
            total_posts = c.fetchone()[0]
            c.execute("SELECT COUNT(*) FROM organic_posts WHERE status = 'PUBLISHED'")
            published_posts = c.fetchone()[0]
            c.execute("SELECT COUNT(*) FROM organic_posts WHERE status = 'READY_TO_PUBLISH'")
            queued_posts = c.fetchone()[0]
            c.execute("SELECT COUNT(*) FROM comment_dm_triggers WHERE active = 1")
            active_triggers = c.fetchone()[0]
            c.execute("SELECT COUNT(*) FROM organic_interactions")
            total_interactions = c.fetchone()[0]

        ai_status = ai_get_provider_status()
        fb_ready = bool(creds["meta_token"] and creds["page_id"])
        ig_ready = bool(creds["meta_token"] and creds["ig_user_id"])
        webhook_ready = bool(creds["verify_token"])

        return {
            "success": True,
            "facebook_connected": fb_ready,
            "instagram_connected": ig_ready,
            "webhook_configured": webhook_ready,
            "app_secret_configured": bool(creds["app_secret"]),
            "auto_publish_enabled": os.getenv("META_ORGANIC_AUTO_PUBLISH", "false").strip().lower() == "true",
            "page_id": creds["page_id"],
            "ig_user_id": creds["ig_user_id"],
            "webhook_callback_url": f"{public_base}/webhook/meta",
            "public_base_url": public_base,
            "ai_provider": ai_status.get("active_provider", "fallback"),
            "ai_configured": bool(ai_status.get("configured_single_key", False)),
            "total_posts": total_posts,
            "published_posts": published_posts,
            "queued_posts": queued_posts,
            "active_triggers": active_triggers,
            "total_interactions": total_interactions,
        }

    @staticmethod
    def discover_instagram_account() -> Dict[str, Any]:
        creds = MetaOrganicEngine.get_credentials()
        if not creds["meta_token"] or not creds["page_id"]:
            return {
                "success": False,
                "error": "Configure META_ACCESS_TOKEN e META_PAGE_ID no .env para descobrir o Instagram Business vinculado.",
            }

        url = f"{GRAPH_API_BASE_URL}/{creds['page_id']}"
        try:
            status_code, body = _http_request(
                "GET",
                url,
                params={
                    "fields": "id,name,instagram_business_account{id,username}",
                    "access_token": creds["meta_token"],
                },
                timeout=15,
            )
            data = json.loads(body) if body else {}
            if status_code >= 400 or "error" in data:
                err_msg = (data.get("error") or {}).get("message") or body[:240]
                return {"success": False, "error": f"Meta Graph API ({status_code}): {err_msg}"}

            ig_node = data.get("instagram_business_account") or {}
            ig_id = str(ig_node.get("id") or "").strip()
            ig_username = str(ig_node.get("username") or "").strip()
            page_name = str(data.get("name") or "").strip()
            if ig_id:
                MetaOrganicEngine._set_config_value("discovered_ig_user_id", ig_id)
            if page_name:
                MetaOrganicEngine._set_config_value("discovered_page_name", page_name)
            if ig_username:
                MetaOrganicEngine._set_config_value("discovered_ig_username", ig_username)

            if not ig_id:
                return {
                    "success": False,
                    "page_id": creds["page_id"],
                    "page_name": page_name,
                    "error": "Página encontrada, mas não possui conta Instagram Business vinculada.",
                }

            return {
                "success": True,
                "page_id": creds["page_id"],
                "page_name": page_name,
                "ig_user_id": ig_id,
                "ig_username": ig_username,
                "message": f"Instagram @{ig_username or ig_id} conectado automaticamente à Página {page_name or creds['page_id']}.",
            }
        except Exception as exc:
            return {"success": False, "error": str(exc)}

    @staticmethod
    def _save_generated_media_locally(media_res: Dict[str, Any], media_type: str) -> str:
        """Salva imagem/vídeo retornado pelo Muse em diretório público seguro e devolve URL pública."""
        if not media_res or not media_res.get("ok"):
            return ""
        result = media_res.get("result") or {}
        items = result.get("data") if isinstance(result.get("data"), list) else []
        if not items or not isinstance(items[0], dict):
            return ""
        first = items[0]
        ext = ".mp4" if media_type == "video" else ".png"
        safe_name = f"org_{int(time.time())}_{uuid.uuid4().hex[:8]}{ext}"
        target_dir = get_generated_assets_dir()
        target_path = os.path.join(target_dir, safe_name)

        try:
            if isinstance(first.get("b64_json"), str) and first["b64_json"]:
                raw_bytes = base64.b64decode(first["b64_json"])
                with open(target_path, "wb") as f:
                    f.write(raw_bytes)
                return f"{_get_public_base_url()}/assets/generated/{safe_name}"

            remote_url = str(first.get("url") or "").strip()
            if remote_url.startswith("https://") or remote_url.startswith("http://"):
                if _requests is not None:
                    dl = _requests.get(remote_url, timeout=30)
                    if dl.status_code == 200 and dl.content:
                        with open(target_path, "wb") as f:
                            f.write(dl.content)
                        return f"{_get_public_base_url()}/assets/generated/{safe_name}"
                return remote_url
        except Exception as exc:
            logger.warning(f"Falha ao salvar mídia gerada: {exc}")
        return ""

    @staticmethod
    def generate_organic_post(
        pillar: str = "MESCLAGEM_E_LUCRO",
        channel: str = "BOTH",
        media_url: str = "",
        generate_media: bool = False,
        media_type: str = "image",
        context_notes: str = "",
        auto_publish: bool = False,
        custom_title: str = "",
        custom_caption: str = "",
        custom_script: str = "",
        custom_cta_keyword: str = "",
        custom_ai_provider: str = "",
    ) -> Dict[str, Any]:
        clean_channel = str(channel or "BOTH").upper()
        if clean_channel not in ("FACEBOOK", "INSTAGRAM", "BOTH"):
            clean_channel = "BOTH"

        clean_media_type = "REELS" if str(media_type).lower() in ("video", "reels") else (
            "IMAGE" if media_url or generate_media else "TEXT"
        )

        public_base = _get_public_base_url()
        plans_url = f"{public_base}/#planos"

        if custom_caption.strip():
            ai_provider = (custom_ai_provider or "gemini").strip()
            fallback_mode = ai_provider == "fallback"
            title = (custom_title or "Vlog Reels Radar Coordinator").strip()
            script = (custom_script or "").strip()
            muse_prompt = ""
            cta_keyword = re.sub(r"[^A-Z0-9]", "", str(custom_cta_keyword or "MOTO").upper()) or "MOTO"
            caption = custom_caption.strip()
        else:
            if ai_generate_marketing_copy_batch is not None:
                batch = ai_generate_marketing_copy_batch(
                    pillar=pillar,
                    quantity=1,
                    context_notes=context_notes or "Foco em ganho real por km, economia de combustível e mesclagem inteligente",
                )
                ai_provider = batch.get("provider", "fallback")
                fallback_mode = bool(batch.get("fallback_mode", True))
                item = (batch.get("items") or [{}])[0]
            else:
                ai_provider = "fallback"
                fallback_mode = True
                item = {
                    "title": "Pare de aceitar corrida abaixo do seu R$/km",
                    "hook": "Se tocou corrida de R$ 6 pra 9 km, você pagou pra trabalhar.",
                    "script": "O Radar Coordinator calcula o R$/km na hora e fala no seu fone antes de aceitar no iFood, 99 ou Uber.",
                    "ad_copy": "Mais lucro líquido no fim do turno sem arriscar clique automático.",
                    "muse_video_prompt": "Brazilian delivery rider smartphone mounted on motorcycle handlebar showing dark profit radar overlay R$ 2.90/km",
                    "cta_trigger": "MOTO",
                }

            title = str(item.get("title") or "Roteiro Orgânico Radar Coordinator")
            hook = str(item.get("hook") or "")
            script = str(item.get("script") or "")
            ad_copy = str(item.get("ad_copy") or "")
            muse_prompt = str(item.get("muse_video_prompt") or "")
            cta_keyword = re.sub(r"[^A-Z0-9]", "", str(item.get("cta_trigger") or "MOTO").upper()) or "MOTO"

            caption = (
                f"{hook}\n\n"
                f"{ad_copy or script}\n\n"
                f"Comenta \"{cta_keyword}\" aqui embaixo que eu te mando o link oficial no Direct na hora!\n"
                f"Acesso direto e planos: {plans_url}\n\n"
                "#motoboy #entregador #ifood #ubermoto #99moto #radarcoordinator"
            ).strip()

        resolved_media_url = (media_url or "").strip()
        media_gen_info: Optional[Dict[str, Any]] = None
        if generate_media and not resolved_media_url and ai_generate_muse_media_asset is not None:
            m_type = "video" if str(media_type).lower() == "video" else "image"
            media_gen_info = ai_generate_muse_media_asset(
                prompt=muse_prompt or title,
                media_type=m_type,
                aspect_ratio="9:16",
            )
            saved_url = MetaOrganicEngine._save_generated_media_locally(media_gen_info, m_type)
            if saved_url:
                resolved_media_url = saved_url
                clean_media_type = "REELS" if m_type == "video" else "IMAGE"

        if resolved_media_url and clean_media_type == "TEXT":
            lower_u = resolved_media_url.lower()
            clean_media_type = "REELS" if lower_u.endswith((".mp4", ".mov")) else "IMAGE"

        with _get_conn() as conn:
            c = conn.cursor()
            c.execute(
                """
                INSERT INTO organic_posts
                (channel, pillar, title, caption, reels_script, muse_video_prompt, cta_keyword, media_url, media_type, status, ai_provider)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'READY_TO_PUBLISH', ?)
                """,
                (
                    clean_channel,
                    pillar,
                    title,
                    caption,
                    script,
                    muse_prompt,
                    cta_keyword,
                    resolved_media_url,
                    clean_media_type,
                    ai_provider,
                ),
            )
            post_id = c.lastrowid
            conn.commit()

        publish_result = None
        if auto_publish and post_id:
            publish_result = MetaOrganicEngine.publish_post(post_id)

        post = MetaOrganicEngine.get_post(post_id) if post_id else {}
        return {
            "success": True,
            "ai_provider": ai_provider,
            "fallback_mode": fallback_mode,
            "post": post,
            "media_generation": media_gen_info,
            "publish_result": publish_result,
        }

    @staticmethod
    def get_post(post_id: int) -> Dict[str, Any]:
        with _get_conn() as conn:
            conn.row_factory = sqlite3.Row
            c = conn.cursor()
            c.execute("SELECT * FROM organic_posts WHERE id = ?", (post_id,))
            row = c.fetchone()
            return dict(row) if row else {}

    @staticmethod
    def list_posts(limit: int = 20) -> List[Dict[str, Any]]:
        safe_limit = max(1, min(int(limit), 50))
        with _get_conn() as conn:
            conn.row_factory = sqlite3.Row
            c = conn.cursor()
            c.execute("SELECT * FROM organic_posts ORDER BY id DESC LIMIT ?", (safe_limit,))
            return [dict(r) for r in c.fetchall()]

    @staticmethod
    def publish_post(post_id: int) -> Dict[str, Any]:
        post = MetaOrganicEngine.get_post(post_id)
        if not post:
            return {"success": False, "error": f"Post #{post_id} não encontrado."}

        creds = MetaOrganicEngine.get_credentials()
        token = creds["meta_token"]
        page_id = creds["page_id"]
        ig_user_id = creds["ig_user_id"]

        channel = post["channel"]
        caption = post["caption"]
        media_url = (post.get("media_url") or "").strip()
        media_type = post.get("media_type") or "TEXT"
        public_base = _get_public_base_url()

        if not token:
            msg = "META_ACCESS_TOKEN não configurado no .env. Post salvo na fila como READY_TO_PUBLISH."
            return {"success": False, "post_id": post_id, "status": "READY_TO_PUBLISH", "error": msg}

        fb_post_id = post.get("fb_post_id") or ""
        ig_media_id = post.get("ig_media_id") or ""
        errors: List[str] = []

        # 1. Publicação na Página do Facebook
        if channel in ("FACEBOOK", "BOTH"):
            if not page_id:
                errors.append("META_PAGE_ID não configurado para Facebook.")
            else:
                try:
                    if media_url and media_type in ("VIDEO", "REELS"):
                        fb_url = f"{GRAPH_API_BASE_URL}/{page_id}/videos"
                        fb_payload = {"file_url": media_url, "description": caption, "access_token": token}
                    elif media_url and media_type == "IMAGE":
                        fb_url = f"{GRAPH_API_BASE_URL}/{page_id}/photos"
                        fb_payload = {"url": media_url, "caption": caption, "access_token": token}
                    else:
                        fb_url = f"{GRAPH_API_BASE_URL}/{page_id}/feed"
                        fb_payload = {"message": caption, "link": f"{public_base}/#planos", "access_token": token}

                    fb_timeout = 60 if (media_url and media_type in ("VIDEO", "REELS")) else 25
                    st, body = _http_request("POST", fb_url, data=fb_payload, timeout=fb_timeout)
                    res = json.loads(body) if body else {}
                    if st < 400 and ("id" in res or "post_id" in res):
                        fb_post_id = str(res.get("post_id") or res.get("id"))
                    else:
                        errors.append(f"Facebook: {(res.get('error') or {}).get('message') or body[:200]}")
                except Exception as exc:
                    errors.append(f"Facebook: {exc}")

        # 2. Publicação no Instagram Business (Requer media_url pública)
        if channel in ("INSTAGRAM", "BOTH"):
            if not ig_user_id and page_id:
                disc = MetaOrganicEngine.discover_instagram_account()
                if disc.get("success"):
                    ig_user_id = disc.get("ig_user_id", "")

            if not ig_user_id:
                errors.append("META_IG_USER_ID não configurado (use Descobrir IG via Página).")
            elif not media_url:
                errors.append("Instagram exige media_url pública (imagem .jpg/.png ou Reels .mp4).")
            else:
                try:
                    container_url = f"{GRAPH_API_BASE_URL}/{ig_user_id}/media"
                    is_video = media_type in ("VIDEO", "REELS") or media_url.lower().endswith((".mp4", ".mov"))
                    container_payload: Dict[str, Any] = {"caption": caption, "access_token": token}
                    if is_video:
                        container_payload["media_type"] = "REELS"
                        container_payload["video_url"] = media_url
                        container_payload["share_to_feed"] = "true"
                    else:
                        container_payload["image_url"] = media_url

                    st1, body1 = _http_request("POST", container_url, data=container_payload, timeout=45)
                    res1 = json.loads(body1) if body1 else {}
                    creation_id = res1.get("id")
                    if st1 >= 400 or not creation_id:
                        errors.append(f"Instagram container: {(res1.get('error') or {}).get('message') or body1[:200]}")
                    else:
                        container_failed_msg = ""
                        if is_video:
                            # Aguarda processamento completo do MP4 nos servidores da Meta (até ~105s)
                            for _ in range(35):
                                time.sleep(3.0)
                                st_poll, body_poll = _http_request(
                                    "GET",
                                    f"{GRAPH_API_BASE_URL}/{creation_id}",
                                    params={"fields": "status_code,status", "access_token": token},
                                    timeout=12,
                                )
                                poll_data = json.loads(body_poll) if body_poll else {}
                                status_code = str(poll_data.get("status_code") or "").upper()
                                if status_code in ("FINISHED", "PUBLISHED"):
                                    break
                                if status_code in ("ERROR", "EXPIRED"):
                                    container_failed_msg = str(poll_data.get("status") or status_code)
                                    break

                        if container_failed_msg:
                            errors.append(f"Instagram Reels processamento: {container_failed_msg}")
                        else:
                            pub_url = f"{GRAPH_API_BASE_URL}/{ig_user_id}/media_publish"
                            st2, body2 = _http_request(
                                "POST",
                                pub_url,
                                data={"creation_id": creation_id, "access_token": token},
                                timeout=35,
                            )
                            res2 = json.loads(body2) if body2 else {}
                            if st2 < 400 and res2.get("id"):
                                ig_media_id = str(res2["id"])
                            else:
                                errors.append(f"Instagram publish: {(res2.get('error') or {}).get('message') or body2[:200]}")
                except Exception as exc:
                    errors.append(f"Instagram: {exc}")

        any_published = bool(fb_post_id or ig_media_id)
        if any_published and not errors:
            final_status = "PUBLISHED"
        elif any_published and errors:
            final_status = "PARTIAL"
        else:
            final_status = "FAILED"

        err_summary = " | ".join(errors)
        with _get_conn() as conn:
            c = conn.cursor()
            c.execute(
                """
                UPDATE organic_posts
                SET status = ?, fb_post_id = ?, ig_media_id = ?, error_message = ?,
                    published_at = CASE WHEN ? IN ('PUBLISHED', 'PARTIAL') THEN CURRENT_TIMESTAMP ELSE published_at END
                WHERE id = ?
                """,
                (final_status, fb_post_id, ig_media_id, err_summary, final_status, post_id),
            )
            conn.commit()

        return {
            "success": any_published,
            "post_id": post_id,
            "status": final_status,
            "fb_post_id": fb_post_id,
            "ig_media_id": ig_media_id,
            "error": err_summary or None,
        }

    @staticmethod
    def list_triggers() -> List[Dict[str, Any]]:
        with _get_conn() as conn:
            conn.row_factory = sqlite3.Row
            c = conn.cursor()
            c.execute("SELECT * FROM comment_dm_triggers ORDER BY keyword ASC")
            return [dict(r) for r in c.fetchall()]

    @staticmethod
    def upsert_trigger(
        keyword: str,
        comment_reply: str,
        dm_message: str,
        target_url: str = "",
        active: bool = True,
    ) -> Dict[str, Any]:
        clean_kw = re.sub(r"[^A-Z0-9_]", "", str(keyword or "").upper().strip())
        if not clean_kw:
            return {"success": False, "error": "Palavra-chave inválida."}
        url = (target_url or f"{_get_public_base_url()}/#planos").strip()
        with _get_conn() as conn:
            c = conn.cursor()
            c.execute(
                """
                INSERT INTO comment_dm_triggers (keyword, comment_reply, dm_message, target_url, active, updated_at)
                VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                ON CONFLICT(keyword) DO UPDATE SET
                    comment_reply = excluded.comment_reply,
                    dm_message = excluded.dm_message,
                    target_url = excluded.target_url,
                    active = excluded.active,
                    updated_at = CURRENT_TIMESTAMP
                """,
                (clean_kw, comment_reply.strip(), dm_message.strip(), url, 1 if active else 0),
            )
            conn.commit()
        return {"success": True, "keyword": clean_kw, "active": active}

    @staticmethod
    def _match_trigger(text: str) -> Optional[Dict[str, Any]]:
        normalized = (text or "").upper()
        with _get_conn() as conn:
            conn.row_factory = sqlite3.Row
            c = conn.cursor()
            c.execute("SELECT * FROM comment_dm_triggers WHERE active = 1 ORDER BY LENGTH(keyword) DESC")
            rows = [dict(r) for r in c.fetchall()]

        for r in rows:
            kw = r["keyword"]
            if re.search(rf"\b{re.escape(kw)}\b", normalized) or kw in normalized:
                return r
        return None

    @staticmethod
    def _already_processed(event_id: str) -> bool:
        with _get_conn() as conn:
            c = conn.cursor()
            c.execute("SELECT 1 FROM organic_interactions WHERE event_id = ? LIMIT 1", (event_id,))
            return c.fetchone() is not None

    @staticmethod
    def _log_interaction(
        event_id: str,
        platform: str,
        sender_id: str,
        sender_name: str,
        inbound_text: str,
        matched_keyword: str,
        public_reply_text: str,
        dm_reply_text: str,
        delivery_status: str,
    ) -> None:
        with _get_conn() as conn:
            c = conn.cursor()
            c.execute(
                """
                INSERT OR IGNORE INTO organic_interactions
                (event_id, platform, sender_id, sender_name, inbound_text, matched_keyword, public_reply_text, dm_reply_text, delivery_status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    event_id,
                    platform,
                    sender_id,
                    sender_name,
                    inbound_text[:500],
                    matched_keyword,
                    public_reply_text[:500],
                    dm_reply_text[:1000],
                    delivery_status,
                ),
            )
            if matched_keyword:
                c.execute(
                    "UPDATE comment_dm_triggers SET hits_count = hits_count + 1 WHERE keyword = ?",
                    (matched_keyword,),
                )
            conn.commit()

    @staticmethod
    def _send_comment_and_private_reply(
        platform: str,
        comment_id: str,
        public_reply: str,
        dm_text: str,
    ) -> str:
        creds = MetaOrganicEngine.get_credentials()
        token = creds["meta_token"]
        if not token:
            return "SIMULATED_NO_TOKEN"

        statuses: List[str] = []
        if platform == "instagram_comment":
            if public_reply:
                st, _ = _http_request(
                    "POST",
                    f"{GRAPH_API_BASE_URL}/{comment_id}/replies",
                    data={"message": public_reply, "access_token": token},
                    timeout=12,
                )
                statuses.append(f"ig_reply:{st}")
            if creds["ig_user_id"] and dm_text:
                st_dm, _ = _http_request(
                    "POST",
                    f"{GRAPH_API_BASE_URL}/{creds['ig_user_id']}/messages",
                    json_body={
                        "recipient": {"comment_id": comment_id},
                        "message": {"text": dm_text},
                    },
                    params={"access_token": token},
                    timeout=12,
                )
                statuses.append(f"ig_dm:{st_dm}")
        elif platform == "facebook_comment":
            if public_reply:
                st, _ = _http_request(
                    "POST",
                    f"{GRAPH_API_BASE_URL}/{comment_id}/comments",
                    data={"message": public_reply, "access_token": token},
                    timeout=12,
                )
                statuses.append(f"fb_reply:{st}")
            if creds["page_id"] and dm_text:
                st_dm, _ = _http_request(
                    "POST",
                    f"{GRAPH_API_BASE_URL}/{creds['page_id']}/messages",
                    json_body={
                        "recipient": {"comment_id": comment_id},
                        "message": {"text": dm_text},
                    },
                    params={"access_token": token},
                    timeout=12,
                )
                statuses.append(f"fb_dm:{st_dm}")
        return ",".join(statuses) or "NO_TARGET_ID"

    @staticmethod
    def _generate_dm_ai_reply(sender_id: str, message_text: str) -> str:
        plans_url = f"{_get_public_base_url()}/#planos"
        apk_url = _get_apk_download_url()
        if ai_generate_sales_reply is not None:
            out = ai_generate_sales_reply(
                user_message=message_text,
                history=[],
                apk_download_url=plans_url,
            )
            if out.get("ok") and out.get("reply"):
                return str(out["reply"])

        return (
            f"Salve parceiro! O Radar Coordinator calcula o R$/km real no fone de ouvido e identifica "
            f"mesclagens lucrativas no iFood, 99 e Uber.\n"
            f"APK Android: {apk_url}\nPlanos oficiais (Semanal R$ 25, Mensal R$ 99,90, Anual R$ 650): {plans_url}"
        )

    @staticmethod
    def process_meta_webhook(payload: Dict[str, Any]) -> Dict[str, Any]:
        """Processa eventos do Webhook oficial Meta (Instagram/Facebook Comments + Direct/Messenger)."""
        creds = MetaOrganicEngine.get_credentials()
        obj_type = str(payload.get("object") or "").lower()
        entries = payload.get("entry") or []
        processed = 0
        skipped = 0

        for entry in entries:
            if not isinstance(entry, dict):
                continue

            # 1. Comentários (Instagram 'comments' ou Facebook Page 'feed')
            for change in entry.get("changes") or []:
                field = str(change.get("field") or "").lower()
                val = change.get("value") or {}

                if field == "comments" and obj_type == "instagram":
                    comment_id = str(val.get("id") or "")
                    text = str(val.get("text") or "").strip()
                    from_node = val.get("from") or {}
                    sender_id = str(from_node.get("id") or "")
                    sender_name = str(from_node.get("username") or "")

                    if not comment_id or not text or (creds["ig_user_id"] and sender_id == creds["ig_user_id"]):
                        skipped += 1
                        continue

                    event_id = f"ig_comment:{comment_id}"
                    if MetaOrganicEngine._already_processed(event_id):
                        skipped += 1
                        continue

                    trig = MetaOrganicEngine._match_trigger(text)
                    if not trig:
                        skipped += 1
                        continue

                    delivery = MetaOrganicEngine._send_comment_and_private_reply(
                        "instagram_comment",
                        comment_id,
                        trig["comment_reply"],
                        trig["dm_message"],
                    )
                    MetaOrganicEngine._log_interaction(
                        event_id=event_id,
                        platform="instagram_comment",
                        sender_id=sender_id,
                        sender_name=sender_name,
                        inbound_text=text,
                        matched_keyword=trig["keyword"],
                        public_reply_text=trig["comment_reply"],
                        dm_reply_text=trig["dm_message"],
                        delivery_status=delivery,
                    )
                    processed += 1

                elif field == "feed" and obj_type == "page":
                    if val.get("item") != "comment" or val.get("verb") == "remove":
                        skipped += 1
                        continue
                    comment_id = str(val.get("comment_id") or "")
                    text = str(val.get("message") or "").strip()
                    from_node = val.get("from") or {}
                    sender_id = str(from_node.get("id") or "")
                    sender_name = str(from_node.get("name") or "")

                    if not comment_id or not text or (creds["page_id"] and sender_id == creds["page_id"]):
                        skipped += 1
                        continue

                    event_id = f"fb_comment:{comment_id}"
                    if MetaOrganicEngine._already_processed(event_id):
                        skipped += 1
                        continue

                    trig = MetaOrganicEngine._match_trigger(text)
                    if not trig:
                        skipped += 1
                        continue

                    delivery = MetaOrganicEngine._send_comment_and_private_reply(
                        "facebook_comment",
                        comment_id,
                        trig["comment_reply"],
                        trig["dm_message"],
                    )
                    MetaOrganicEngine._log_interaction(
                        event_id=event_id,
                        platform="facebook_comment",
                        sender_id=sender_id,
                        sender_name=sender_name,
                        inbound_text=text,
                        matched_keyword=trig["keyword"],
                        public_reply_text=trig["comment_reply"],
                        dm_reply_text=trig["dm_message"],
                        delivery_status=delivery,
                    )
                    processed += 1

            # 2. Mensagens diretas (Instagram Direct / Facebook Messenger)
            for msg_ev in entry.get("messaging") or []:
                msg = msg_ev.get("message") or {}
                if msg.get("is_echo"):
                    skipped += 1
                    continue
                sender_id = str((msg_ev.get("sender") or {}).get("id") or "")
                text = str(msg.get("text") or "").strip()
                mid = str(msg.get("mid") or f"{sender_id}:{int(time.time())}")
                if not sender_id or not text:
                    skipped += 1
                    continue
                if creds["page_id"] and sender_id == creds["page_id"]:
                    skipped += 1
                    continue
                if creds["ig_user_id"] and sender_id == creds["ig_user_id"]:
                    skipped += 1
                    continue

                event_id = f"dm:{mid}"
                if MetaOrganicEngine._already_processed(event_id):
                    skipped += 1
                    continue

                reply_text = MetaOrganicEngine._generate_dm_ai_reply(sender_id, text)
                delivery = "SIMULATED_NO_TOKEN"
                if creds["meta_token"]:
                    target_node = creds["ig_user_id"] if obj_type == "instagram" else creds["page_id"]
                    if target_node:
                        st_dm, _ = _http_request(
                            "POST",
                            f"{GRAPH_API_BASE_URL}/{target_node}/messages",
                            json_body={"recipient": {"id": sender_id}, "message": {"text": reply_text}},
                            params={"access_token": creds["meta_token"]},
                            timeout=12,
                        )
                        delivery = f"dm_http:{st_dm}"

                MetaOrganicEngine._log_interaction(
                    event_id=event_id,
                    platform=f"{obj_type or 'meta'}_dm",
                    sender_id=sender_id,
                    sender_name="",
                    inbound_text=text,
                    matched_keyword="",
                    public_reply_text="",
                    dm_reply_text=reply_text,
                    delivery_status=delivery,
                )
                processed += 1

        return {"success": True, "processed": processed, "skipped": skipped}

    @staticmethod
    def simulate_comment_trigger(comment_text: str, channel: str = "INSTAGRAM") -> Dict[str, Any]:
        """Simula um comentário recebido para validar gatilho Comment-to-DM sem esperar tráfego externo."""
        text = (comment_text or "MOTO").strip()
        trig = MetaOrganicEngine._match_trigger(text)
        if not trig:
            dm_fallback = MetaOrganicEngine._generate_dm_ai_reply("sim_user", text)
            event_id = f"sim:{int(time.time() * 1000)}"
            MetaOrganicEngine._log_interaction(
                event_id=event_id,
                platform=f"sim_{channel.lower()}",
                sender_id="sim_user",
                sender_name="Piloto Simulado",
                inbound_text=text,
                matched_keyword="",
                public_reply_text="Mandei uma mensagem pra você no Direct!",
                dm_reply_text=dm_fallback,
                delivery_status="SIMULATION_AI_DM",
            )
            return {
                "success": True,
                "matched": False,
                "keyword": "",
                "public_reply": "Mandei uma mensagem pra você no Direct!",
                "dm_message": dm_fallback,
            }

        event_id = f"sim:{int(time.time() * 1000)}"
        MetaOrganicEngine._log_interaction(
            event_id=event_id,
            platform=f"sim_{channel.lower()}",
            sender_id="sim_user",
            sender_name="Piloto Simulado",
            inbound_text=text,
            matched_keyword=trig["keyword"],
            public_reply_text=trig["comment_reply"],
            dm_reply_text=trig["dm_message"],
            delivery_status="SIMULATION_TRIGGER",
        )
        return {
            "success": True,
            "matched": True,
            "keyword": trig["keyword"],
            "public_reply": trig["comment_reply"],
            "dm_message": trig["dm_message"],
        }

    @staticmethod
    def subscribe_page_webhooks() -> Dict[str, Any]:
        """Inscreve a Página do Facebook nos webhooks do App (feed + messages) via Graph API."""
        creds = MetaOrganicEngine.get_credentials()
        if not creds["meta_token"] or not creds["page_id"]:
            return {"success": False, "error": "META_ACCESS_TOKEN ou META_PAGE_ID ausente."}
        st, body = _http_request(
            "POST",
            f"{GRAPH_API_BASE_URL}/{creds['page_id']}/subscribed_apps",
            data={
                "subscribed_fields": "feed,messages",
                "access_token": creds["meta_token"],
            },
            timeout=15,
        )
        return {"success": st < 400, "http_status": st, "response": body[:300]}

    @staticmethod
    def _get_own_ig_username(creds: Dict[str, str]) -> str:
        cached = MetaOrganicEngine._get_config_value("own_ig_username")
        if cached:
            return cached.lower()
        if not creds["meta_token"] or not creds["ig_user_id"]:
            return ""
        st, body = _http_request(
            "GET",
            f"{GRAPH_API_BASE_URL}/{creds['ig_user_id']}",
            params={"fields": "username", "access_token": creds["meta_token"]},
            timeout=10,
        )
        if st < 400 and body:
            try:
                uname = str((json.loads(body) or {}).get("username") or "").strip().lower()
                if uname:
                    MetaOrganicEngine._set_config_value("own_ig_username", uname)
                    return uname
            except Exception:
                pass
        return ""

    @staticmethod
    def poll_recent_comments_and_reply(
        media_limit: int = 8,
        comments_per_post: int = 20,
    ) -> Dict[str, Any]:
        """
        Caçador ativo de comentários (Polling 60s) para Instagram Business e Página do Facebook.
        Funciona imediatamente mesmo antes da Verificação de Empresa / Publicação do App Meta,
        deduplicando por comment_id para nunca responder duas vezes junto com o Webhook.
        """
        creds = MetaOrganicEngine.get_credentials()
        token = creds["meta_token"]
        if not token:
            return {"success": False, "skipped": True, "reason": "META_ACCESS_TOKEN ausente"}

        checked_posts = 0
        checked_comments = 0
        replied = 0
        errors: List[str] = []
        own_ig_username = MetaOrganicEngine._get_own_ig_username(creds)

        # 1. Instagram Business: busca comentários recentes dos últimos Reels/Posts
        if creds["ig_user_id"]:
            st_ig, body_ig = _http_request(
                "GET",
                f"{GRAPH_API_BASE_URL}/{creds['ig_user_id']}/media",
                params={
                    "fields": f"id,comments.limit({comments_per_post}){{id,text,username,from,timestamp}}",
                    "limit": str(media_limit),
                    "access_token": token,
                },
                timeout=15,
            )
            if st_ig < 400 and body_ig:
                try:
                    media_list = (json.loads(body_ig) or {}).get("data") or []
                except Exception:
                    media_list = []
                for media in media_list:
                    checked_posts += 1
                    comments = ((media.get("comments") or {}).get("data")) or []
                    for cm in comments:
                        checked_comments += 1
                        comment_id = str(cm.get("id") or "").strip()
                        text = str(cm.get("text") or "").strip()
                        from_node = cm.get("from") or {}
                        sender_id = str(from_node.get("id") or "").strip()
                        sender_name = str(cm.get("username") or from_node.get("username") or "").strip()

                        if not comment_id or not text:
                            continue
                        if creds["ig_user_id"] and sender_id == creds["ig_user_id"]:
                            continue
                        if own_ig_username and sender_name.lower() == own_ig_username:
                            continue

                        event_id = f"ig_comment:{comment_id}"
                        if MetaOrganicEngine._already_processed(event_id):
                            continue

                        trig = MetaOrganicEngine._match_trigger(text)
                        if not trig:
                            continue

                        delivery = MetaOrganicEngine._send_comment_and_private_reply(
                            "instagram_comment",
                            comment_id,
                            trig["comment_reply"],
                            trig["dm_message"],
                        )
                        MetaOrganicEngine._log_interaction(
                            event_id=event_id,
                            platform="instagram_comment_poll",
                            sender_id=sender_id,
                            sender_name=sender_name,
                            inbound_text=text,
                            matched_keyword=trig["keyword"],
                            public_reply_text=trig["comment_reply"],
                            dm_reply_text=trig["dm_message"],
                            delivery_status=delivery,
                        )
                        replied += 1
                        logger.info(
                            f"[CommentPoller IG] Respondeu @{sender_name or 'user'} ({trig['keyword']}) -> {delivery}"
                        )
            elif st_ig >= 400:
                errors.append(f"ig_media_http_{st_ig}:{body_ig[:140]}")

        # 2. Facebook Page: busca comentários recentes dos últimos posts da Página
        if creds["page_id"]:
            st_fb, body_fb = _http_request(
                "GET",
                f"{GRAPH_API_BASE_URL}/{creds['page_id']}/posts",
                params={
                    "fields": f"id,comments.limit({comments_per_post}){{id,message,from,created_time}}",
                    "limit": str(media_limit),
                    "access_token": token,
                },
                timeout=15,
            )
            if st_fb < 400 and body_fb:
                try:
                    posts_list = (json.loads(body_fb) or {}).get("data") or []
                except Exception:
                    posts_list = []
                for post in posts_list:
                    checked_posts += 1
                    comments = ((post.get("comments") or {}).get("data")) or []
                    for cm in comments:
                        checked_comments += 1
                        comment_id = str(cm.get("id") or "").strip()
                        text = str(cm.get("message") or "").strip()
                        from_node = cm.get("from") or {}
                        sender_id = str(from_node.get("id") or "").strip()
                        sender_name = str(from_node.get("name") or "").strip()

                        if not comment_id or not text:
                            continue
                        if creds["page_id"] and sender_id == creds["page_id"]:
                            continue

                        event_id = f"fb_comment:{comment_id}"
                        if MetaOrganicEngine._already_processed(event_id):
                            continue

                        trig = MetaOrganicEngine._match_trigger(text)
                        if not trig:
                            continue

                        delivery = MetaOrganicEngine._send_comment_and_private_reply(
                            "facebook_comment",
                            comment_id,
                            trig["comment_reply"],
                            trig["dm_message"],
                        )
                        MetaOrganicEngine._log_interaction(
                            event_id=event_id,
                            platform="facebook_comment_poll",
                            sender_id=sender_id,
                            sender_name=sender_name,
                            inbound_text=text,
                            matched_keyword=trig["keyword"],
                            public_reply_text=trig["comment_reply"],
                            dm_reply_text=trig["dm_message"],
                            delivery_status=delivery,
                        )
                        replied += 1
                        logger.info(
                            f"[CommentPoller FB] Respondeu {sender_name or 'user'} ({trig['keyword']}) -> {delivery}"
                        )
            elif st_fb >= 400:
                errors.append(f"fb_posts_http_{st_fb}:{body_fb[:140]}")

        return {
            "success": True,
            "checked_posts": checked_posts,
            "checked_comments": checked_comments,
            "replied": replied,
            "errors": errors,
        }

    @staticmethod
    def _pick_next_public_creative_url() -> str:
        """Seleciona de forma rotativa uma arte HD pública em /assets/social/ (exclui logo)."""
        base = _get_public_base_url()
        social_dir = "/var/www/html/assets/social"
        candidates: List[str] = []
        if os.path.isdir(social_dir):
            for fname in sorted(os.listdir(social_dir)):
                low = fname.lower()
                if low.endswith((".jpg", ".jpeg", ".png")) and "logo" not in low:
                    candidates.append(f"{base}/assets/social/{fname}")
        if not candidates:
            return f"{base}/assets/social/feed.jpg"
        idx = int(time.time() // 86400) % len(candidates)
        return candidates[idx]

    @staticmethod
    def run_scheduled_organic_cycle() -> Dict[str, Any]:
        """Executado pelo Swarm/Cron para gerar Reels Vlog (ou arte HD fallback) e publicar no Instagram + Facebook."""
        auto_pub = os.getenv("META_ORGANIC_AUTO_PUBLISH", "false").strip().lower() == "true"
        mode = os.getenv("META_AUTOPILOT_MODE", "reels").strip().lower()

        # Prioriza Fábrica Automática de Reels Vlog (.mp4) se FFmpeg + edge-tts + Pillow estiverem ativos
        if mode != "image":
            try:
                from auto_reels_factory import create_and_publish_reels, is_reels_factory_ready

                ready, _ = is_reels_factory_ready()
                if ready:
                    res = create_and_publish_reels(channel="BOTH", auto_publish=auto_pub)
                    if res.get("success"):
                        status = MetaOrganicEngine.get_status()
                        triggers = {t["keyword"]: t["dm_message"] for t in MetaOrganicEngine.list_triggers() if t.get("active")}
                        return {
                            "agent": "SOCIAL-5",
                            "mode": "reels",
                            "ai_provider": (res.get("post") or {}).get("ai_provider"),
                            "generated_post_id": (res.get("post") or {}).get("id"),
                            "auto_publish": auto_pub,
                            "media_url": (res.get("render") or {}).get("media_url"),
                            "publish_result": res.get("publish_result"),
                            "auto_dm_triggers": triggers,
                            "total_comments_handled": status.get("total_interactions", 0),
                            "published_posts": status.get("published_posts", 0),
                            "queued_posts": status.get("queued_posts", 0),
                        }
            except Exception as exc:
                logger.warning(f"Fallback para imagem HD após erro na Fábrica de Reels: {exc}")

        media_url = MetaOrganicEngine._pick_next_public_creative_url()
        gen = MetaOrganicEngine.generate_organic_post(
            pillar="MESCLAGEM_E_LUCRO",
            channel="BOTH",
            media_url=media_url,
            generate_media=False,
            media_type="image",
            auto_publish=auto_pub,
        )
        status = MetaOrganicEngine.get_status()
        triggers = {t["keyword"]: t["dm_message"] for t in MetaOrganicEngine.list_triggers() if t.get("active")}
        return {
            "agent": "SOCIAL-5",
            "mode": "image",
            "ai_provider": gen.get("ai_provider"),
            "generated_post_id": (gen.get("post") or {}).get("id"),
            "auto_publish": auto_pub,
            "media_url": media_url,
            "publish_result": gen.get("publish_result"),
            "auto_dm_triggers": triggers,
            "total_comments_handled": status.get("total_interactions", 0),
            "published_posts": status.get("published_posts", 0),
            "queued_posts": status.get("queued_posts", 0),
        }
