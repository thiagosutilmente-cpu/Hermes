#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - CÉREBRO DE INTELIGÊNCIA DE MARKETING (DATA-DRIVEN 24/7)
# ==============================================================================
# Transforma a automação de "robô postando aleatoriamente" em marketing real:
#   1) Sincroniza métricas reais do Instagram Graph API (views, alcance, curtidas,
#      comentários, compartilhamentos, salvamentos) para cada Reels publicado.
#   2) Lê conversões reais do Asaas PIX (pix_orders / processed_payments) e
#      gatilhos Comment-to-DM mais acionados.
#   3) Calcula score de performance focado em conversão (comentários + shares + saves).
#   4) Decide o próximo pilar/gancho via estratégia 70% Escala do Vencedor / 30% Teste.
#   5) Controla limite diário de custo de vídeo IA (fal.ai) para proteger o orçamento.
# ==============================================================================

import json
import logging
import os
import random
import sqlite3
import sys
import time
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Tuple
from urllib import error as urllib_error
from urllib import parse as urllib_parse
from urllib import request as urllib_request

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
if BASE_DIR not in sys.path:
    sys.path.insert(0, BASE_DIR)

try:
    import requests as _requests
except ImportError:
    _requests = None

logger = logging.getLogger("MarketingIntelligence")

ORGANIC_DB_PATH = os.path.join(BASE_DIR, "jarvis_meta_organic.db")
CORE_DB_CANDIDATES = [
    "/root/jarvis_backend/jarvis_core.db",
    os.path.join(BASE_DIR, "jarvis_core.db"),
]
GRAPH_API_BASE = "https://graph.facebook.com/v21.0"

MESCLAGEM_PILLARS = [
    "MESCLAGEM_IFOOD_99",
    "MESCLAGEM_DOBRO_LUCRO",
    "MESCLAGEM_SEM_ATRASO",
    "MESCLAGEM_CHUVA_PICO",
    "MESCLAGEM_7_DIAS_GRATIS",
]


def _get_organic_conn() -> sqlite3.Connection:
    conn = sqlite3.connect(ORGANIC_DB_PATH, timeout=30.0)
    conn.execute("PRAGMA journal_mode = WAL;")
    conn.execute("PRAGMA busy_timeout = 30000;")
    return conn


def _find_core_db() -> Optional[str]:
    for p in CORE_DB_CANDIDATES:
        if os.path.isfile(p):
            return p
    return None


def init_intelligence_tables() -> None:
    with _get_organic_conn() as conn:
        c = conn.cursor()
        c.execute(
            """
            CREATE TABLE IF NOT EXISTS post_performance (
                post_id INTEGER PRIMARY KEY,
                ig_media_id TEXT DEFAULT '',
                pillar TEXT DEFAULT '',
                title TEXT DEFAULT '',
                cta_keyword TEXT DEFAULT '',
                views INTEGER DEFAULT 0,
                reach INTEGER DEFAULT 0,
                likes INTEGER DEFAULT 0,
                comments INTEGER DEFAULT 0,
                shares INTEGER DEFAULT 0,
                saves INTEGER DEFAULT 0,
                score REAL DEFAULT 0.0,
                permalink TEXT DEFAULT '',
                synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """
        )
        c.execute(
            """
            CREATE TABLE IF NOT EXISTS ai_video_spend_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                provider TEXT NOT NULL,
                model TEXT NOT NULL,
                duration_seconds REAL DEFAULT 0.0,
                estimated_usd REAL DEFAULT 0.0,
                day_key TEXT NOT NULL,
                status TEXT DEFAULT 'OK',
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """
        )
        conn.commit()


init_intelligence_tables()


def _http_get_json(url: str, params: Dict[str, Any], timeout: int = 15) -> Tuple[int, Dict[str, Any]]:
    query = urllib_parse.urlencode(params)
    full_url = f"{url}?{query}" if query else url
    if _requests is not None:
        try:
            r = _requests.get(full_url, timeout=timeout)
            return r.status_code, (r.json() if r.text else {})
        except Exception as exc:
            return 0, {"error": {"message": str(exc)}}

    req = urllib_request.Request(full_url, method="GET")
    try:
        with urllib_request.urlopen(req, timeout=timeout) as resp:
            txt = resp.read().decode("utf-8", errors="replace")
            return resp.getcode(), (json.loads(txt) if txt else {})
    except urllib_error.HTTPError as err:
        txt = err.read().decode("utf-8", errors="replace") if err.fp else "{}"
        try:
            return err.code, json.loads(txt)
        except Exception:
            return err.code, {"error": {"message": txt[:200]}}
    except Exception as exc:
        return 0, {"error": {"message": str(exc)}}


def _compute_conversion_score(
    views: int,
    reach: int,
    likes: int,
    comments: int,
    shares: int,
    saves: int,
) -> float:
    """
    Fórmula focada em venda real (não só vaidade):
    - Comentários valem 8x (disparam o Comment-to-DM com link do PIX)
    - Compartilhamentos valem 5x (trazem outros motoboys grátis)
    - Salvamentos valem 4x (alta intenção de baixar depois)
    """
    score = (
        views * 0.05
        + reach * 0.08
        + likes * 1.5
        + saves * 4.0
        + shares * 5.0
        + comments * 8.0
    )
    return round(score, 2)


def sync_instagram_performance(limit: int = 20) -> Dict[str, Any]:
    """Busca métricas reais dos últimos posts/Reels publicados no Instagram Graph API."""
    token = os.getenv("META_ACCESS_TOKEN", "").strip()
    if not token:
        return {"synced": 0, "skipped": True, "reason": "META_ACCESS_TOKEN ausente"}

    rows: List[Tuple[int, str, str, str, str]] = []
    with _get_organic_conn() as conn:
        c = conn.cursor()
        try:
            c.execute(
                """
                SELECT id, ig_media_id, pillar, title, cta_keyword
                FROM organic_posts
                WHERE status IN ('PUBLISHED', 'PARTIAL') AND ig_media_id != ''
                ORDER BY id DESC LIMIT ?
                """,
                (limit,),
            )
            rows = c.fetchall()
        except sqlite3.OperationalError:
            return {"synced": 0, "skipped": True, "reason": "organic_posts ainda vazia"}

    synced = 0
    for post_id, ig_media_id, pillar, title, cta_keyword in rows:
        st_m, media_info = _http_get_json(
            f"{GRAPH_API_BASE}/{ig_media_id}",
            {"fields": "like_count,comments_count,permalink,media_type", "access_token": token},
        )
        if st_m >= 400 or "error" in media_info:
            continue

        likes = int(media_info.get("like_count") or 0)
        comments = int(media_info.get("comments_count") or 0)
        permalink = str(media_info.get("permalink") or "")

        views = 0
        reach = 0
        shares = 0
        saves = 0

        # Tenta métricas oficiais v21 (views,reach,saved,shares) com fallback para (plays,reach,saved,shares)
        for metric_set in ("views,reach,saved,shares", "plays,reach,saved,shares", "reach,saved,shares"):
            st_i, ins_data = _http_get_json(
                f"{GRAPH_API_BASE}/{ig_media_id}/insights",
                {"metric": metric_set, "access_token": token},
            )
            if st_i < 400 and isinstance(ins_data.get("data"), list):
                for item in ins_data["data"]:
                    mname = str(item.get("name") or "").lower()
                    vals = item.get("values") or []
                    mval = int((vals[0] or {}).get("value") or 0) if vals else 0
                    if mname in ("views", "plays"):
                        views = max(views, mval)
                    elif mname == "reach":
                        reach = max(reach, mval)
                    elif mname == "shares":
                        shares = max(shares, mval)
                    elif mname == "saved":
                        saves = max(saves, mval)
                break

        score = _compute_conversion_score(views, reach, likes, comments, shares, saves)
        with _get_organic_conn() as conn:
            conn.execute(
                """
                INSERT INTO post_performance
                (post_id, ig_media_id, pillar, title, cta_keyword, views, reach, likes, comments, shares, saves, score, permalink, synced_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                ON CONFLICT(post_id) DO UPDATE SET
                    views = excluded.views,
                    reach = excluded.reach,
                    likes = excluded.likes,
                    comments = excluded.comments,
                    shares = excluded.shares,
                    saves = excluded.saves,
                    score = excluded.score,
                    permalink = excluded.permalink,
                    synced_at = CURRENT_TIMESTAMP
                """,
                (post_id, ig_media_id, pillar, title, cta_keyword, views, reach, likes, comments, shares, saves, score, permalink),
            )
            conn.commit()
        synced += 1

    return {"synced": synced, "checked": len(rows)}


def get_asaas_revenue_summary() -> Dict[str, Any]:
    """Lê vendas reais PIX (Asaas) e testes de 7 dias no jarvis_core.db."""
    summary = {
        "pix_orders_7d": 0,
        "pix_paid_7d": 0,
        "revenue_brl_7d": 0.0,
        "best_plan": "SEMANAL",
        "trials_7d": 0,
    }
    db_path = _find_core_db()
    if not db_path:
        return summary

    try:
        conn = sqlite3.connect(db_path, timeout=10.0)
        c = conn.cursor()
        c.execute(
            """
            SELECT COUNT(*),
                   SUM(CASE WHEN UPPER(status) IN ('CONFIRMED', 'RECEIVED', 'PAID') THEN 1 ELSE 0 END),
                   COALESCE(SUM(CASE WHEN UPPER(status) IN ('CONFIRMED', 'RECEIVED', 'PAID') THEN amount_brl ELSE 0 END), 0)
            FROM pix_orders
            WHERE created_at >= datetime('now', '-7 days')
            """
        )
        row = c.fetchone()
        if row:
            summary["pix_orders_7d"] = int(row[0] or 0)
            summary["pix_paid_7d"] = int(row[1] or 0)
            summary["revenue_brl_7d"] = round(float(row[2] or 0.0), 2)

        c.execute(
            """
            SELECT plan_key, COUNT(*) as cnt
            FROM pix_orders
            WHERE UPPER(status) IN ('CONFIRMED', 'RECEIVED', 'PAID')
            GROUP BY plan_key
            ORDER BY cnt DESC LIMIT 1
            """
        )
        best = c.fetchone()
        if best and best[0]:
            summary["best_plan"] = str(best[0]).upper()

        try:
            c.execute("SELECT COUNT(*) FROM trial_grants WHERE granted_at >= datetime('now', '-7 days')")
            tr = c.fetchone()
            if tr:
                summary["trials_7d"] = int(tr[0] or 0)
        except sqlite3.OperationalError:
            pass
        conn.close()
    except Exception as exc:
        logger.warning(f"Erro ao ler métricas Asaas: {exc}")

    return summary


def get_top_dm_keywords() -> List[Tuple[str, int]]:
    try:
        with _get_organic_conn() as conn:
            c = conn.cursor()
            c.execute(
                """
                SELECT keyword, hits_count
                FROM comment_dm_triggers
                WHERE active = 1
                ORDER BY hits_count DESC, keyword ASC
                LIMIT 5
                """
            )
            return [(str(r[0]), int(r[1] or 0)) for r in c.fetchall()]
    except Exception:
        return []


def choose_next_strategic_brief(preferred_pillar: Optional[str] = None) -> Dict[str, Any]:
    """
    Decide o próximo pilar e gera um briefing estratégico baseado em dados reais:
      - Sincroniza métricas recentes do Instagram
      - Garante que os 5 pilares de Mesclagem sejam testados ao menos 1 vez
      - Depois aplica 70% Escala do Vencedor / 30% Exploração de Novo Gancho
      - Injeta os títulos vencedores, perdedores e dados reais do Asaas no prompt do Gemini
    """
    sync_info = sync_instagram_performance(limit=15)
    asaas = get_asaas_revenue_summary()
    top_kws = get_top_dm_keywords()

    perf_rows: List[Dict[str, Any]] = []
    recent_titles: List[str] = []
    pillar_scores: Dict[str, List[float]] = {p: [] for p in MESCLAGEM_PILLARS}

    with _get_organic_conn() as conn:
        conn.row_factory = sqlite3.Row
        c = conn.cursor()
        c.execute("SELECT * FROM post_performance ORDER BY score DESC, post_id DESC LIMIT 20")
        perf_rows = [dict(r) for r in c.fetchall()]

        try:
            c.execute("SELECT title FROM organic_posts ORDER BY id DESC LIMIT 8")
            recent_titles = [str(r[0]) for r in c.fetchall() if r[0]]
        except sqlite3.OperationalError:
            pass

    for r in perf_rows:
        p = str(r.get("pillar") or "")
        if p in pillar_scores:
            pillar_scores[p].append(float(r.get("score") or 0.0))

    strategy_mode = "FORCED"
    if preferred_pillar and preferred_pillar.upper() in MESCLAGEM_PILLARS:
        chosen_pillar = preferred_pillar.upper()
    else:
        untested = [p for p, scores in pillar_scores.items() if not scores]
        if untested:
            chosen_pillar = untested[0]
            strategy_mode = "EXPLORE_INITIAL_TEST"
        else:
            avg_by_pillar = sorted(
                ((p, sum(sc) / len(sc)) for p, sc in pillar_scores.items()),
                key=lambda x: x[1],
                reverse=True,
            )
            if random.random() < 0.70 and avg_by_pillar[0][1] > 0:
                chosen_pillar = avg_by_pillar[0][0]
                strategy_mode = "SCALE_WINNER_70"
            else:
                # Testa um pilar alternativo para descobrir novos ganchos virais
                chosen_pillar = random.choice([p for p, _ in avg_by_pillar[1:]] or MESCLAGEM_PILLARS)
                strategy_mode = "EXPLORE_NEW_HOOK_30"

    winners = [r for r in perf_rows if float(r.get("score") or 0) > 0][:3]
    losers = [r for r in reversed(perf_rows) if float(r.get("score") or 0) == 0][:2]

    brief_lines = [
        f"ESTRATÉGIA ATUAL: {strategy_mode} | PILAR ESCOLHIDO: {chosen_pillar}.",
        f"DADOS REAIS ASAAS (7 dias): {asaas['pix_paid_7d']} vendas PIX (R$ {asaas['revenue_brl_7d']:.2f}), "
        f"{asaas['pix_orders_7d']} checkouts iniciados, {asaas['trials_7d']} testes de 7 dias, plano líder: {asaas['best_plan']}.",
    ]
    if winners:
        win_txt = "; ".join(
            f'"{w["title"]}" ({w["views"]} views, {w["comments"]} coment., {w["shares"]} shares)'
            for w in winners
        )
        brief_lines.append(f"VENCEDORES PARA MODELAR O GANCHO: {win_txt}.")
    if losers:
        lose_txt = "; ".join(f'"{l["title"]}"' for l in losers)
        brief_lines.append(f"EVITE REPETIR ESTES ÂNGULOS FRACOS: {lose_txt}.")
    if recent_titles:
        brief_lines.append(
            "NÃO REPITA ESTES TÍTULOS RECENTES (crie gancho inédito): " + " | ".join(recent_titles[:5])
        )
    if top_kws and top_kws[0][1] > 0:
        brief_lines.append(f"PALAVRA-CHAVE COM MAIS RESPOSTAS NO DIRECT: {top_kws[0][0]}.")
    else:
        brief_lines.append("PRIORIZE A PALAVRA-CHAVE 'MESCLA' PARA DISPARAR O FUNIL DE DIRECT.")

    try:
        from claude_growth_director import get_latest_reels_directive

        cgo_dir = get_latest_reels_directive()
        if cgo_dir:
            brief_lines.append(f"DIRETRIZ ESTRATÉGICA DO CLAUDE CGO: {cgo_dir}")
    except Exception:
        pass

    return {
        "chosen_pillar": chosen_pillar,
        "strategy_mode": strategy_mode,
        "intelligence_brief": "\n".join(brief_lines),
        "sync_info": sync_info,
        "asaas_7d": asaas,
        "winners_count": len(winners),
    }


def can_use_fal_avatar_today() -> Tuple[bool, str]:
    """Protege o saldo pré-pago da fal.ai limitando a quantidade máxima de vídeos IA por dia."""
    fal_key = os.getenv("FAL_KEY", "").strip()
    if not fal_key:
        return False, "FAL_KEY não configurada"

    try:
        max_daily = int(os.getenv("FAL_MAX_DAILY_VIDEOS", "2").strip())
    except ValueError:
        max_daily = 2

    if max_daily <= 0:
        return False, "FAL_MAX_DAILY_VIDEOS=0 (desativado)"

    today_key = datetime.now(timezone.utc).strftime("%Y-%m-%d")
    with _get_organic_conn() as conn:
        c = conn.cursor()
        c.execute(
            "SELECT COUNT(*) FROM ai_video_spend_log WHERE provider = 'fal.ai' AND day_key = ? AND status = 'OK'",
            (today_key,),
        )
        used_today = int((c.fetchone() or [0])[0])

    if used_today >= max_daily:
        return False, f"limite diário atingido ({used_today}/{max_daily} vídeos fal.ai hoje)"

    return True, f"liberado ({used_today}/{max_daily} hoje)"


def record_fal_generation(model: str, duration_seconds: float, status: str = "OK") -> None:
    rate_per_sec = 0.115 if "pro" in model.lower() else 0.0562
    est_usd = round(max(duration_seconds, 1.0) * rate_per_sec, 4) if status == "OK" else 0.0
    today_key = datetime.now(timezone.utc).strftime("%Y-%m-%d")
    with _get_organic_conn() as conn:
        conn.execute(
            """
            INSERT INTO ai_video_spend_log (provider, model, duration_seconds, estimated_usd, day_key, status)
            VALUES ('fal.ai', ?, ?, ?, ?, ?)
            """,
            (model, round(duration_seconds, 2), est_usd, today_key, status),
        )
        conn.commit()


def get_intelligence_report() -> Dict[str, Any]:
    """Retorna relatório completo de inteligência (usado no CLI e diagnósticos)."""
    brief = choose_next_strategic_brief()
    today_key = datetime.now(timezone.utc).strftime("%Y-%m-%d")
    with _get_organic_conn() as conn:
        conn.row_factory = sqlite3.Row
        c = conn.cursor()
        c.execute("SELECT post_id, pillar, title, views, reach, likes, comments, shares, saves, score FROM post_performance ORDER BY score DESC LIMIT 10")
        ranking = [dict(r) for r in c.fetchall()]
        c.execute("SELECT COUNT(*), COALESCE(SUM(estimated_usd), 0) FROM ai_video_spend_log WHERE status = 'OK'")
        sp = c.fetchone()
        c.execute("SELECT COUNT(*) FROM ai_video_spend_log WHERE day_key = ? AND status = 'OK'", (today_key,))
        sp_today = c.fetchone()

    fal_ok, fal_msg = can_use_fal_avatar_today()
    return {
        "next_decision": {
            "pillar": brief["chosen_pillar"],
            "strategy_mode": brief["strategy_mode"],
        },
        "asaas_7d": brief["asaas_7d"],
        "instagram_sync": brief["sync_info"],
        "fal_ai_status": {
            "ready_now": fal_ok,
            "detail": fal_msg,
            "videos_today": int(sp_today[0] if sp_today else 0),
            "total_videos_generated": int(sp[0] if sp else 0),
            "estimated_total_usd": round(float(sp[1] if sp else 0.0), 2),
        },
        "top_posts_ranking": ranking,
    }


if __name__ == "__main__":
    # Carrega .env se executado diretamente
    for env_path in ("/root/jarvis_backend/.env", os.path.join(BASE_DIR, ".env")):
        if os.path.isfile(env_path):
            with open(env_path, "r", encoding="utf-8") as ef:
                for line in ef:
                    line = line.strip()
                    if line and not line.startswith("#") and "=" in line:
                        k, v = line.split("=", 1)
                        os.environ.setdefault(k.strip(), v.strip().strip('"').strip("'"))
            break
    print(json.dumps(get_intelligence_report(), ensure_ascii=False, indent=2))
