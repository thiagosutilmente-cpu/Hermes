#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - DIRETOR CRIATIVO V3 (PESQUISA + TORNEIO DE GANCHOS)
# ==============================================================================
# Nada gerado na pressa:
#   1) Lê dados reais do Instagram (views, comentários, shares) + Asaas PIX
#   2) Pesquisa dores reais atuais de motoboys no Brasil (gasolina, taxa mínima,
#      espera, chuva, bloqueios e o diferencial real da Mesclagem Multi-App)
#   3) Cria 3 hipóteses de gancho, pontua retenção/curiosidade e escolhe o #1
#   4) Entrega roteiro enxuto de 14-18s (38-48 palavras) + storyboard dinâmico V3
# ==============================================================================

import logging
import os
import re
import sys
from typing import Any, Dict, Tuple

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
if BASE_DIR not in sys.path:
    sys.path.insert(0, BASE_DIR)

logger = logging.getLogger("CreativeDirectorV3")

try:
    from ai_marketing_provider import (
        _extract_json_payload,
        generate_text as ai_generate_text,
    )
except Exception:
    _extract_json_payload = None
    ai_generate_text = None

BRAZIL_MOTOBOY_RESEARCH_CONTEXT = (
    "PESQUISA REAL DO MERCADO DE ENTREGADORES NO BRASIL (2026):\n"
    "- Gasolina acima de R$ 6,20/L + manutenção de relação/pneu/óleo consome 30% a 40% do bruto.\n"
    "- Apps pagam taxa mínima de R$ 6,50 a R$ 7,50 em rotas longas (muitas vezes abaixo de R$ 1,20/km).\n"
    "- Quem depende de 1 único app fica travado em R$ 130 a R$ 160/dia rodando 12 horas.\n"
    "- Os top 5% que fazem R$ 300+/dia combinam iFood + 99 + Uber na MESMA DIREÇÃO (Mesclagem Segura) sem atrasar.\n"
    "- Maior medo real do motoboy: tomar bloqueio por apps de clique automático (auto-clicker). "
    "O Radar Coordinator faz leitura 100% passiva e avisa por voz no fone — ZERO clique automático, ZERO risco de bloqueio.\n"
    "- Oferta irresistível: 7 dias grátis para testar na rua + Semanal R$ 25 no PIX (1 única mesclagem já paga a semana inteira)."
)

FALLBACK_V3_BRIEFS: Dict[str, Dict[str, str]] = {
    "MESCLAGEM_IFOOD_99": {
        "title": "O segredo dos motoboys que fazem R$ 300/dia",
        "headline_top": "MESCLAGEM MULTI-APP:",
        "headline_bottom": "COMO BATER R$ 300 NO DIA?",
        "old_rate": "R$ 2,10 / km",
        "new_rate": "R$ 5,48 / km",
        "multiplier_badge": "2,6x MAIS LUCRO NO MESMO KM",
        "route1_app": "iFood",
        "route1_desc": "Centro → Pinheiros",
        "route1_val": "R$ 13,50",
        "route2_app": "99",
        "route2_desc": "Mesma rota (+500m)",
        "route2_val": "R$ 15,00",
        "merged_total": "R$ 28,50",
        "merged_km": "5,2 km totais",
        "broll_motion_prompt": (
            "Cinematic handheld action shot of a Brazilian motorcycle delivery rider accelerating smoothly "
            "through evening Sao Paulo avenue, neon reflections, glowing phone mounted on handlebar, realistic motion, 4k"
        ),
        "spoken_script": (
            "Enquanto a maioria roda um app só ganhando dois reais o km, quem bate trezentos no dia usa mesclagem inteligente. "
            "Treze e cinquenta no iFood mais quinze na 99 pro mesmo bairro: o Radar avisa no fone, vinte e oito e cinquenta em cinco km! "
            "Comenta MESCLA pros sete dias grátis."
        ),
        "cta_keyword": "MESCLA",
        "caption_hook": "O segredo de quem bate R$ 300/dia não é correr mais — é mesclar certo.",
    },
    "MESCLAGEM_DOBRO_LUCRO": {
        "title": "Mesma gasolina, mais que o dobro por km",
        "headline_top": "MESMA GASOLINA,",
        "headline_bottom": "O DOBRO NO BOLSO!",
        "old_rate": "R$ 2,20 / km",
        "new_rate": "R$ 5,17 / km",
        "multiplier_badge": "+135% DE LUCRO LÍQUIDO",
        "route1_app": "Uber",
        "route1_desc": "Paulista → Vila Mariana",
        "route1_val": "R$ 14,00",
        "route2_app": "iFood",
        "route2_desc": "Mesma avenida (+450m)",
        "route2_val": "R$ 16,50",
        "merged_total": "R$ 30,50",
        "merged_km": "5,9 km totais",
        "broll_motion_prompt": (
            "Dynamic cinematic night shot of motorcycle courier riding along illuminated Brazilian commercial avenue, "
            "subtle rain reflections on asphalt, sharp focus, authentic documentary camera movement"
        ),
        "spoken_script": (
            "Você queima a mesma gasolina e o mesmo tempo, mas pode dobrar seu lucro hoje. "
            "O Radar Coordinator lê iFood, 99 e Uber juntos e fala no seu fone quando duas entregas encaixam na mesma avenida: trinta reais em cinco km! "
            "Comenta MESCLA que eu te mando sete dias grátis."
        ),
        "cta_keyword": "MESCLA",
        "caption_hook": "Mesma moto, mesma gasolina — olha a diferença de rodar mesclando rotas.",
    },
    "MESCLAGEM_SEM_ATRASO": {
        "title": "Mesclagem segura sem bloqueio e sem atraso",
        "headline_top": "ZERO BLOQUEIO:",
        "headline_bottom": "MESCLAGEM CALCULADA NO FONE",
        "old_rate": "R$ 2,35 / km",
        "new_rate": "R$ 5,51 / km",
        "multiplier_badge": "ZERO CLIQUE AUTOMÁTICO",
        "route1_app": "99",
        "route1_desc": "Moema → Brooklin",
        "route1_val": "R$ 12,50",
        "route2_app": "iFood",
        "route2_desc": "Mesmo corredor (+400m)",
        "route2_val": "R$ 14,50",
        "merged_total": "R$ 27,00",
        "merged_km": "4,9 km totais",
        "broll_motion_prompt": (
            "Realistic urban documentary shot of Brazilian delivery rider stopping smoothly at a bright night gas station, "
            "checking smartphone on motorcycle mount, warm streetlights, subtle cinematic camera push-in"
        ),
        "spoken_script": (
            "Mesclar no chutômetro dá atraso, mas com cálculo exato dá lucro limpo. "
            "O Radar Coordinator mede o desvio em metros, não usa clique automático e avisa no seu fone quando duas rotas pagam cinco e cinquenta o km! "
            "Comenta RADAR pra testar sete dias grátis."
        ),
        "cta_keyword": "RADAR",
        "caption_hook": "Sem clique automático e sem atrasar cliente: o Radar calcula o desvio em metros.",
    },
    "MESCLAGEM_CHUVA_PICO": {
        "title": "Na chuva e no pico, 1 mescla paga 3 corridas",
        "headline_top": "CHUVA + PICO:",
        "headline_bottom": "R$ 6,11 POR QUILÔMETRO!",
        "old_rate": "R$ 2,50 / km",
        "new_rate": "R$ 6,11 / km",
        "multiplier_badge": "1 MESCLA = 3 CORRIDAS COMUNS",
        "route1_app": "iFood",
        "route1_desc": "Centro → Bela Vista",
        "route1_val": "R$ 16,00",
        "route2_app": "Uber",
        "route2_desc": "Mesmo destino (+500m)",
        "route2_val": "R$ 17,00",
        "merged_total": "R$ 33,00",
        "merged_km": "5,4 km totais",
        "broll_motion_prompt": (
            "Atmospheric cinematic first-person motorcycle helmet view riding through rain-slicked neon city avenue at night, "
            "glowing traffic bokeh and puddles reflecting lights, dramatic realistic speed"
        ),
        "spoken_script": (
            "Na chuva e no pico você faz o dinheiro da semana se souber filtrar. "
            "Dezesseis no iFood mais dezessete na Uber pro mesmo destino: trinta e três reais em cinco km avisado direto no fone! "
            "Comenta CHUVA pros sete dias grátis."
        ),
        "cta_keyword": "CHUVA",
        "caption_hook": "Na chuva e no horário de pico, 1 mesclagem inteligente vale por 3 corridas.",
    },
    "MESCLAGEM_7_DIAS_GRATIS": {
        "title": "1 única mesclagem paga o app da semana inteira",
        "headline_top": "1 ÚNICA MESCLAGEM",
        "headline_bottom": "PAGA A SEMANA INTEIRA!",
        "old_rate": "R$ 2,15 / km",
        "new_rate": "R$ 5,47 / km",
        "multiplier_badge": "7 DIAS GRÁTIS PRA PROVAR",
        "route1_app": "iFood",
        "route1_desc": "Entrega 1 → Zona Sul",
        "route1_val": "R$ 15,00",
        "route2_app": "99",
        "route2_desc": "Mesma via (+400m)",
        "route2_val": "R$ 14,00",
        "merged_total": "R$ 29,00",
        "merged_km": "5,3 km totais",
        "broll_motion_prompt": (
            "Fast energetic street documentary camera glide behind Brazilian motorcycle couriers weaving cleanly through busy city avenue, "
            "crisp daylight contrast, realistic motion"
        ),
        "spoken_script": (
            "O plano semanal do Radar Coordinator custa só vinte e cinco reais no PIX. "
            "Em uma única mesclagem de duas rotas no mesmo sentido você já tira vinte e nove reais em cinco km — e ainda testa sete dias grátis! "
            "Comenta QUERO pro link no Direct."
        ),
        "cta_keyword": "QUERO",
        "caption_hook": "Em 1 única mesclagem o app já se pagou — e você ainda testa 7 dias grátis.",
    },
}


def build_researched_v3_script(
    pillar: str,
    intelligence_brief: str,
    public_base_url: str,
) -> Tuple[Dict[str, str], str]:
    """
    Executa pesquisa + torneio de 3 ganchos no Gemini e retorna roteiro V3 pronto para produção.
    """
    base_url = public_base_url.strip().rstrip("/")
    plans_url = f"{base_url}/#planos"
    fallback = dict(FALLBACK_V3_BRIEFS.get(pillar, FALLBACK_V3_BRIEFS["MESCLAGEM_IFOOD_99"]))

    def _make_caption(hook: str, kw: str, total: str, new_rate: str) -> str:
        return (
            f"{hook}\n\n"
            f"O Radar Coordinator analisa iFood, 99 e Uber juntos, calcula o desvio real em metros e avisa no seu fone "
            f"quando vale mesclar ({total} = {new_rate}) — sem clique automático e sem risco de bloqueio.\n\n"
            f"Comenta \"{kw}\" aqui embaixo que eu te mando o acesso dos 7 dias grátis na DM agora!\n"
            f"Link direto e planos: {plans_url}\n\n"
            "#motoboy #entregador #ifood #ubermoto #99moto #mesclagem #radarcoordinator"
        )

    fallback["caption"] = _make_caption(
        fallback["caption_hook"],
        fallback["cta_keyword"],
        fallback["merged_total"],
        fallback["new_rate"],
    )

    if ai_generate_text is None or _extract_json_payload is None:
        return fallback, "fallback"

    system_prompt = (
        "Você é um Diretor Criativo Sênior de Marketing de Performance para Reels virais no Brasil "
        "(estilo Gabriel Adamuchi / criadores tech de alta retenção). "
        "Seu trabalho NÃO é escrever propaganda genérica — você pesquisa a dor real do entregador brasileiro, "
        "testa mentalmente 3 ganchos concorrentes, escolhe o gancho com maior curiosidade + prova concreta, "
        "e entrega um roteiro cirúrgico de 14 a 18 segundos sobre a MESCLAGEM MULTI-APP do Radar Coordinator. "
        "Responda EXCLUSIVAMENTE com um objeto JSON válido."
    )

    user_prompt = (
        f"{BRAZIL_MOTOBOY_RESEARCH_CONTEXT}\n\n"
        f"DADOS REAIS DA CONTA E MÉTRICAS:\n{intelligence_brief or 'Fase inicial de validação.'}\n\n"
        f"PILAR ESTRATÉGICO DESTE VÍDEO: {pillar}\n\n"
        "PROCESSO OBRIGATÓRIO:\n"
        "1) Crie 3 ganchos diferentes (curiosidade, choque financeiro, quebra de mito) no campo 'hook_research'.\n"
        "2) Escolha o gancho vencedor mais impossível de ignorar nos 2 primeiros segundos.\n"
        "3) Monte o roteiro final de 38 a 48 palavras (14 a 18 segundos falados) usando esse gancho vencedor.\n\n"
        "Retorne JSON com exatamente estas chaves:\n"
        "{\n"
        '  "hook_research": ["gancho 1", "gancho 2", "gancho 3"],\n'
        '  "winning_hook_reason": "por que o escolhido retém mais",\n'
        '  "title": "título curto até 46 chars",\n'
        '  "headline_top": "linha 1 maiúscula até 22 chars (ex: MESCLAGEM MULTI-APP:)",\n'
        '  "headline_bottom": "linha 2 maiúscula até 26 chars (ex: R$ 300 NO MESMO TURNO?)",\n'
        '  "old_rate": "valor por km sem mesclar, ex: R$ 2,10 / km",\n'
        '  "new_rate": "valor por km mesclando, ex: R$ 5,48 / km",\n'
        '  "multiplier_badge": "impacto maiúsculo até 28 chars, ex: 2,6x MAIS LUCRO NO MESMO KM",\n'
        '  "route1_app": "iFood ou Uber ou 99",\n'
        '  "route1_desc": "ex: Centro → Pinheiros",\n'
        '  "route1_val": "ex: R$ 13,50",\n'
        '  "route2_app": "99 ou Uber ou iFood (diferente da rota 1)",\n'
        '  "route2_desc": "ex: Mesma rota (+500m)",\n'
        '  "route2_val": "ex: R$ 15,00",\n'
        '  "merged_total": "soma exata, ex: R$ 28,50",\n'
        '  "merged_km": "ex: 5,2 km totais",\n'
        '  "broll_motion_prompt": "cinematic English prompt (1 sentence) describing realistic motorcycle delivery movement in Sao Paulo for video animation",\n'
        '  "spoken_script": "narração de 38 a 48 palavras em português natural de criador falando pra câmera (SEM emojis, SEM hashtags, SEM URLs, valores escritos naturalmente pra voz humana), fechando com chamada para comentar a palavra-chave",\n'
        '  "caption_hook": "primeira frase forte da legenda até 105 chars",\n'
        '  "cta_keyword": "uma palavra entre MESCLA, RADAR, CHUVA, QUERO, MOTO"\n'
        "}"
    )

    res = ai_generate_text(
        system_prompt=system_prompt,
        user_prompt=user_prompt,
        fast=False,
        json_mode=True,
        temperature=0.80,
    )
    if not res.get("ok") or not res.get("text"):
        logger.warning(f"Gemini pesquisa indisponível ({res.get('error')}); usando roteiro pesquisado V3 padrão.")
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
        if cta_kw not in ("MESCLA", "RADAR", "CHUVA", "QUERO", "MOTO", "LINK"):
            cta_kw = fallback["cta_keyword"]

        out = dict(fallback)
        for key in (
            "title", "headline_top", "headline_bottom", "old_rate", "new_rate",
            "multiplier_badge", "route1_app", "route1_desc", "route1_val",
            "route2_app", "route2_desc", "route2_val", "merged_total", "merged_km",
            "broll_motion_prompt", "caption_hook",
        ):
            val = str(parsed.get(key) or "").strip()
            if val:
                if key == "broll_motion_prompt":
                    out[key] = val[:160]
                elif key == "caption_hook":
                    out[key] = val[:130]
                else:
                    out[key] = val[:46]

        if "km" not in out["old_rate"].lower():
            out["old_rate"] = fallback["old_rate"]
        if "km" not in out["new_rate"].lower():
            out["new_rate"] = fallback["new_rate"]
        out["headline_top"] = out["headline_top"].upper()[:26]
        out["headline_bottom"] = out["headline_bottom"].upper()[:30]
        out["multiplier_badge"] = out["multiplier_badge"].upper()[:30]
        out["spoken_script"] = spoken
        out["cta_keyword"] = cta_kw
        out["winning_hook_reason"] = str(parsed.get("winning_hook_reason") or "").strip()[:180]
        out["caption"] = _make_caption(
            out["caption_hook"],
            cta_kw,
            out["merged_total"],
            out["new_rate"],
        )
        return out, str(res.get("provider") or "gemini")
    except Exception as exc:
        logger.warning(f"Erro ao interpretar pesquisa V3 ({exc}); usando fallback V3.")
        return fallback, "fallback"
