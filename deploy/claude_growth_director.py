#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - CLAUDE CHIEF GROWTH OFFICER (CGO) & AUDITORIA 360°
# ==============================================================================
# Usa a API do Claude (Anthropic) como Diretor de Crescimento de todo o projeto:
#   1) Lê métricas reais (Instagram Insights, Asaas PIX, Trials, Directs, fal.ai)
#   2) Inspeciona a Landing Page (index.html), funil Comment-to-DM e telas do App Android
#   3) Gera plano priorizado por R$ (Design, Copy, UX do App, Reels V3 e Meta Ads)
#   4) Salva diretriz estratégica consumida automaticamente pelos próximos Reels V3
#   5) Com --apply-safe, aplica automaticamente melhorias seguras de copy na DM
# ==============================================================================

import argparse
import json
import logging
import os
import re
import sqlite3
import sys
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
if BASE_DIR not in sys.path:
    sys.path.insert(0, BASE_DIR)

logging.basicConfig(
    level=logging.INFO,
    format="[%(asctime)s] %(levelname)s %(name)s: %(message)s",
)
logger = logging.getLogger("ClaudeGrowthDirector")


def _load_env() -> None:
    for path in ("/root/jarvis_backend/.env", os.path.join(BASE_DIR, ".env")):
        if not os.path.isfile(path):
            continue
        try:
            with open(path, "r", encoding="utf-8") as f:
                for raw in f:
                    line = raw.strip()
                    if not line or line.startswith("#") or "=" not in line:
                        continue
                    k, v = line.split("=", 1)
                    k = k.strip()
                    v = v.strip().strip('"').strip("'")
                    if k and k not in os.environ:
                        os.environ[k] = v
            break
        except Exception:
            pass


_load_env()

from ai_marketing_provider import (
    APP_MARKETING_CONTEXT,
    _extract_json_payload,
    generate_text,
    get_provider_status,
)

ORGANIC_DB_PATH = os.path.join(BASE_DIR, "jarvis_meta_organic.db")
REPORT_MD_PATH = os.path.join(BASE_DIR, "claude_growth_latest.md")


def _get_conn() -> sqlite3.Connection:
    conn = sqlite3.connect(ORGANIC_DB_PATH, timeout=30.0)
    conn.execute("PRAGMA journal_mode = WAL;")
    conn.execute("PRAGMA busy_timeout = 30000;")
    return conn


def init_growth_tables() -> None:
    with _get_conn() as conn:
        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS claude_growth_audits (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                provider TEXT NOT NULL,
                executive_diagnosis TEXT DEFAULT '',
                reels_directive TEXT DEFAULT '',
                audit_json TEXT NOT NULL,
                safe_changes_applied INTEGER DEFAULT 0,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """
        )
        conn.commit()


init_growth_tables()


def get_latest_reels_directive() -> str:
    """Retorna a diretriz estratégica mais recente do Claude CGO para guiar os Reels V3."""
    try:
        with _get_conn() as conn:
            c = conn.cursor()
            c.execute(
                "SELECT reels_directive FROM claude_growth_audits "
                "WHERE reels_directive != '' ORDER BY id DESC LIMIT 1"
            )
            row = c.fetchone()
            return str(row[0]).strip() if (row and row[0]) else ""
    except Exception:
        return ""


def get_latest_growth_audit() -> Optional[Dict[str, Any]]:
    try:
        with _get_conn() as conn:
            conn.row_factory = sqlite3.Row
            c = conn.cursor()
            c.execute("SELECT * FROM claude_growth_audits ORDER BY id DESC LIMIT 1")
            row = c.fetchone()
            if not row:
                return None
            d = dict(row)
            try:
                d["audit"] = json.loads(d.get("audit_json") or "{}")
            except Exception:
                d["audit"] = {}
            return d
    except Exception:
        return None


def _summarize_landing_page() -> str:
    candidates = [
        "/var/www/html/index.html",
        "/root/jarvis_backend/index.html",
        os.path.join(BASE_DIR, "index.html"),
    ]
    html_path = next((p for p in candidates if os.path.isfile(p)), "")
    if not html_path:
        return "Landing page index.html não encontrada localmente."

    try:
        with open(html_path, "r", encoding="utf-8", errors="ignore") as f:
            raw = f.read()
        # Remove scripts/styles para focar 100% em copy, hierarquia visual e conversão
        cleaned = re.sub(r"<script[\s\S]*?</script>", " ", raw, flags=re.IGNORECASE)
        cleaned = re.sub(r"<style[\s\S]*?</style>", " ", cleaned, flags=re.IGNORECASE)
        title_m = re.search(r"<title>(.*?)</title>", cleaned, flags=re.IGNORECASE | re.DOTALL)
        title = re.sub(r"\s+", " ", title_m.group(1)).strip() if title_m else ""
        headings = re.findall(r"<h[1-3][^>]*>(.*?)</h[1-3]>", cleaned, flags=re.IGNORECASE | re.DOTALL)
        clean_h = [re.sub(r"<[^>]+>|\s+", " ", h).strip() for h in headings if h.strip()][:18]
        buttons = re.findall(r"<(?:a|button)[^>]*>(.*?)</(?:a|button)>", cleaned, flags=re.IGNORECASE | re.DOTALL)
        clean_btns = [re.sub(r"<[^>]+>|\s+", " ", b).strip() for b in buttons if b.strip()][:15]
        text_only = re.sub(r"<[^>]+>", " ", cleaned)
        text_only = re.sub(r"\s+", " ", text_only).strip()
        return (
            f"Arquivo: {html_path} ({len(raw)} bytes)\n"
            f"Title: {title}\n"
            f"Headings H1-H3: {clean_h}\n"
            f"CTAs/Botões: {clean_btns}\n"
            f"Trecho visível: {text_only[:1800]}"
        )
    except Exception as exc:
        return f"Erro ao ler landing page: {exc}"


def _summarize_android_app() -> str:
    repo_candidates = [
        "/root/Hermes/app/src/main/java",
        os.path.abspath(os.path.join(BASE_DIR, "..", "app", "src", "main", "java")),
    ]
    java_root = next((p for p in repo_candidates if os.path.isdir(p)), "")
    if not java_root:
        return "Código Android não disponível neste servidor; audite pela proposta de valor e funil."

    kt_files: List[str] = []
    for root, _, files in os.walk(java_root):
        for fn in sorted(files):
            if fn.endswith(".kt"):
                rel = os.path.relpath(os.path.join(root, fn), java_root)
                kt_files.append(rel)
    return (
        f"Módulos Android encontrados ({len(kt_files)} arquivos Kotlin): "
        + ", ".join(kt_files[:45])
    )


def _summarize_dm_triggers() -> List[Dict[str, Any]]:
    try:
        with _get_conn() as conn:
            conn.row_factory = sqlite3.Row
            c = conn.cursor()
            c.execute(
                "SELECT keyword, comment_reply, dm_message, hits_count, active "
                "FROM comment_dm_triggers ORDER BY hits_count DESC"
            )
            return [dict(r) for r in c.fetchall()]
    except Exception:
        return []


def _apply_safe_dm_upgrades(upgrades: List[Dict[str, Any]]) -> int:
    """Aplica com segurança melhorias de copy nos gatilhos Comment-to-DM existentes no SQLite."""
    if not upgrades:
        return 0
    base_url = os.getenv("PUBLIC_BASE_URL", "https://radar.coreclube333.com").strip().rstrip("/")
    apk_url = f"{base_url}/RadarCoordinator.apk"
    plans_url = f"{base_url}/#planos"
    allowed_kws = {"MESCLA", "RADAR", "CHUVA", "QUERO", "MOTO", "LINK"}
    applied = 0

    try:
        with _get_conn() as conn:
            c = conn.cursor()
            for item in upgrades:
                if not isinstance(item, dict):
                    continue
                kw = re.sub(r"[^A-Z0-9]", "", str(item.get("keyword") or "").upper())
                comment_reply = str(item.get("comment_reply") or "").strip()[:260]
                dm_msg = str(item.get("dm_message") or "").strip()[:900]
                if kw not in allowed_kws or len(comment_reply) < 12 or len(dm_msg) < 25:
                    continue
                # Garante que o link oficial do app/planos sempre esteja presente na DM
                if base_url not in dm_msg:
                    dm_msg = f"{dm_msg}\n\nBaixe o app: {apk_url}\n7 dias grátis e PIX: {plans_url}"
                c.execute(
                    """
                    INSERT INTO comment_dm_triggers (keyword, comment_reply, dm_message, target_url, active)
                    VALUES (?, ?, ?, ?, 1)
                    ON CONFLICT(keyword) DO UPDATE SET
                        comment_reply = excluded.comment_reply,
                        dm_message = excluded.dm_message,
                        target_url = excluded.target_url,
                        updated_at = CURRENT_TIMESTAMP
                    """,
                    (kw, comment_reply, dm_msg, plans_url),
                )
                applied += 1
            conn.commit()
    except Exception as exc:
        logger.warning(f"Erro ao aplicar upgrades de DM: {exc}")
    return applied


def _render_markdown_report(audit: Dict[str, Any], provider: str, applied: int) -> str:
    now_str = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
    lines = [
        "# Radar Coordinator — Relatório 360° do Claude Chief Growth Officer",
        f"- Gerado em: `{now_str}` | Motor: `{provider}` | Melhorias automáticas aplicadas: `{applied}`",
        "",
        "## 1. Diagnóstico Brutal de Receita",
        str(audit.get("executive_diagnosis") or ""),
        "",
        "## 2. Top 5 Ações para Fazer Mais Dinheiro (PIX) Agora",
    ]
    for idx, act in enumerate(audit.get("top_5_money_actions") or [], start=1):
        if isinstance(act, dict):
            lines.append(
                f"{idx}. **[{act.get('area', 'GERAL')}] {act.get('action', '')}** "
                f"— Impacto esperado: {act.get('expected_revenue_impact', '')} | Esforço: {act.get('effort', '')}"
            )
        else:
            lines.append(f"{idx}. {act}")

    lines.extend([
        "",
        "## 3. Diretriz Ativa para os Próximos Reels V3 (Injetada Automaticamente)",
        str(audit.get("marketing_directive_for_reels") or ""),
        "",
        "## 4. Melhorias de Design e Conversão na Landing Page",
    ])
    for item in audit.get("landing_page_design_upgrades") or []:
        if isinstance(item, dict):
            lines.append(f"- **{item.get('element', '')}**: {item.get('problem', '')} → **Solução:** {item.get('recommended_change', '')}")
        else:
            lines.append(f"- {item}")

    lines.extend(["", "## 5. Melhorias de Produto & Design no App Android"])
    for item in audit.get("android_app_ux_upgrades") or []:
        if isinstance(item, dict):
            lines.append(f"- **{item.get('screen_or_feature', '')}**: {item.get('recommended_change', '')} *(Por quê: {item.get('why_more_money', '')})*")
        else:
            lines.append(f"- {item}")

    ads = audit.get("paid_ads_blueprint") or {}
    if isinstance(ads, dict) and ads:
        lines.extend([
            "",
            "## 6. Plano de Tráfego Pago (Meta Ads)",
            f"- **Objetivo & Estrutura:** {ads.get('campaign_structure', '')}",
            f"- **Verba Diária Sugerida:** {ads.get('daily_budget_brl', '')}",
            f"- **Ângulo Campeão:** {ads.get('winning_ad_angle', '')}",
            f"- **Regra de Corte/Escala:** {ads.get('kill_scale_rule', '')}",
        ])

    return "\n".join(lines).strip() + "\n"


def run_full_growth_audit(apply_safe: bool = True) -> Dict[str, Any]:
    """Executa auditoria completa 360° do projeto inteiro usando Claude API."""
    try:
        from marketing_intelligence import get_intelligence_report

        intel = get_intelligence_report()
    except Exception as exc:
        intel = {"error": str(exc)}

    landing_summary = _summarize_landing_page()
    app_summary = _summarize_android_app()
    dm_triggers = _summarize_dm_triggers()
    provider_status = get_provider_status()

    system_prompt = (
        "Você é o Chief Growth Officer (CGO), Diretor de Marketing, Especialista em CRO/Design e Estrategista de Produto "
        "responsável pelo sucesso financeiro total do projeto Radar Coordinator no Brasil.\n"
        f"{APP_MARKETING_CONTEXT}\n"
        "Sua ÚNICA missão é identificar os maiores gargalos que impedem o projeto de faturar mais em PIX "
        "(design da landing page, UX do app Android, copy dos Reels, Comment-to-DM, oferta de 7 dias grátis, Meta Ads) "
        "e entregar recomendações cirúrgicas, práticas, sem clichês genéricos e 100% adaptadas ao motoboy/entregador brasileiro.\n"
        "Responda EXCLUSIVAMENTE em JSON válido com estas chaves:\n"
        "{\n"
        '  "executive_diagnosis": "diagnóstico direto em 2-3 frases do maior vazamento de dinheiro hoje",\n'
        '  "marketing_directive_for_reels": "instrução tática de até 400 chars que será injetada automaticamente no roteirista dos próximos Reels V3",\n'
        '  "top_5_money_actions": [{"area": "LANDING|REELS|DM|ADS|APP", "action": "...", "expected_revenue_impact": "...", "effort": "BAIXO|MÉDIO|ALTO"}],\n'
        '  "landing_page_design_upgrades": [{"element": "...", "problem": "...", "recommended_change": "..."}],\n'
        '  "android_app_ux_upgrades": [{"screen_or_feature": "...", "recommended_change": "...", "why_more_money": "..."}],\n'
        '  "paid_ads_blueprint": {"campaign_structure": "...", "daily_budget_brl": "...", "winning_ad_angle": "...", "kill_scale_rule": "..."},\n'
        '  "dm_trigger_upgrades": [{"keyword": "MESCLA|RADAR|CHUVA|QUERO|MOTO", "comment_reply": "resposta pública curta até 140 chars", "dm_message": "mensagem persuasiva na DM levando pros 7 dias grátis + PIX"}]\n'
        "}"
    )

    user_prompt = (
        "=== DADOS REAIS DO PROJETO HOJE ===\n"
        f"Status IA: {json.dumps(provider_status, ensure_ascii=False)}\n\n"
        f"Métricas Instagram + Asaas PIX + fal.ai:\n{json.dumps(intel, ensure_ascii=False)[:2800]}\n\n"
        f"Gatilhos Comment-to-DM atuais:\n{json.dumps(dm_triggers, ensure_ascii=False)[:1800]}\n\n"
        f"Landing Page atual:\n{landing_summary}\n\n"
        f"App Android atual:\n{app_summary}\n\n"
        "Faça a auditoria 360° completa agora focando em gerar mais assinaturas PIX reais."
    )

    logger.info("Acionando Claude Chief Growth Officer para auditoria 360° do projeto...")
    res = generate_text(
        system_prompt=system_prompt,
        user_prompt=user_prompt,
        fast=False,
        json_mode=True,
        temperature=0.45,
        max_tokens=4096,
        timeout=90,
    )
    if not res.get("ok") or not res.get("text"):
        return {
            "success": False,
            "provider": res.get("provider", "fallback"),
            "error": res.get("error") or "IA indisponível para auditoria.",
        }

    try:
        audit = _extract_json_payload(res["text"])
        if not isinstance(audit, dict):
            raise ValueError("JSON da auditoria não é um objeto.")
    except Exception as exc:
        return {
            "success": False,
            "provider": res.get("provider"),
            "error": f"Falha ao interpretar JSON do Claude CGO: {exc}",
            "raw_preview": res["text"][:400],
        }

    applied = 0
    if apply_safe and isinstance(audit.get("dm_trigger_upgrades"), list):
        applied = _apply_safe_dm_upgrades(audit["dm_trigger_upgrades"])

    reels_directive = str(audit.get("marketing_directive_for_reels") or "").strip()[:500]
    diagnosis = str(audit.get("executive_diagnosis") or "").strip()[:800]

    with _get_conn() as conn:
        c = conn.cursor()
        c.execute(
            """
            INSERT INTO claude_growth_audits (provider, executive_diagnosis, reels_directive, audit_json, safe_changes_applied)
            VALUES (?, ?, ?, ?, ?)
            """,
            (
                str(res.get("provider") or "claude"),
                diagnosis,
                reels_directive,
                json.dumps(audit, ensure_ascii=False),
                applied,
            ),
        )
        audit_id = int(c.lastrowid or 0)
        conn.commit()

    md_report = _render_markdown_report(audit, str(res.get("provider") or "claude"), applied)
    try:
        with open(REPORT_MD_PATH, "w", encoding="utf-8") as mf:
            mf.write(md_report)
    except Exception as exc:
        logger.warning(f"Não foi possível salvar {REPORT_MD_PATH}: {exc}")

    return {
        "success": True,
        "audit_id": audit_id,
        "provider": res.get("provider"),
        "safe_changes_applied": applied,
        "report_path": REPORT_MD_PATH,
        "executive_diagnosis": diagnosis,
        "reels_directive": reels_directive,
        "audit": audit,
        "markdown_report": md_report,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="Radar Coordinator - Claude Chief Growth Officer (Auditoria 360°)")
    parser.add_argument("--no-apply", action="store_true", help="Apenas audita sem aplicar melhorias automáticas na DM")
    parser.add_argument("--json", action="store_true", help="Imprime saída completa em JSON")
    args = parser.parse_args()

    result = run_full_growth_audit(apply_safe=not args.no_apply)
    if args.json:
        print(json.dumps(result, ensure_ascii=False, indent=2))
    else:
        if result.get("success"):
            print(result["markdown_report"])
        else:
            print(json.dumps(result, ensure_ascii=False, indent=2))
    if not result.get("success"):
        sys.exit(1)


if __name__ == "__main__":
    main()
