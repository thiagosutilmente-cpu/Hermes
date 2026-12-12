# CLAUDE.md — MEMÓRIA OPERACIONAL & ESTATUTO DE AUTONOMIA (RADAR COORDINATOR)

## 1. ESTADO ATUAL REAL EM PRODUÇÃO (VERIFICADO)
- **Produto:** Radar Coordinator (APK Android `v3.2.0` / `versionCode 31`, Copiloto Tático de voz e mesclagem multi-app para entregadores iFood, 99, Uber e Rappi).
- **Site Oficial & Checkout (HTTPS ativo):** `https://radar.coreclube333.com/`
- **Download Direto do APK:** `https://radar.coreclube333.com/RadarCoordinator.apk`
- **Pagamentos (Asaas Produção — VERIFICADO):**
  - Recebedor no PIX: **Core Clube**
  - Webhook ativo: `https://radar.coreclube333.com/webhook/asaas` (incluindo eventos de **Pix Automático** `PIX_AUTOMATIC_RECURRING_*`).
- **Planos Oficiais Reais (NUNCA inventar outros preços):**
  - **Teste Grátis:** 7 dias direto no app
  - **Plano Semanal:** `R$ 25,00` (7 dias — PIX avulso ou recorrente opcional)
  - **Plano Mensal PRO (Destaque):** `R$ 99,90/mês` (`R$ 3,33/dia` — **Pix Automático Recorrente** ativo no checkout)
  - **Plano Anual VIP:** `R$ 650,00/ano` (`R$ 54,16/mês` — economia de 46%)
- **Redes & Automação 24/7 na VPS (`/root/jarvis_backend`, sincronizado com `/root/Hermes`):**
  - Instagram Business: `@copiloto_tatico_para_motoboys` (`META_IG_USER_ID=17841426942860672`)
  - Facebook Page: `Radar Coordinator` (`META_PAGE_ID=1461572487050063`)
  - **Robô Comentário → Direct (60s):** Poller ativo 24/7 + Token Permanente com `instagram_manage_comments` e `instagram_manage_messages` (gatilhos `MESCLA`, `MOTO`, `QUERO`, `LINK`, `PRECO`, `RADAR`, `CHUVA` com 1 único link HTTPS limpo).
  - **Motor IA na VPS:** Anthropic Claude API (`claude-sonnet-5-5` estratégia/auditoria + `claude-haiku-5-5` atendimento rápido), com Gemini como backup automático.
- **Infraestrutura do Dono:** Opera **100% pelo celular Android** (sem PC). Toda instrução operacional deve funcionar direto no celular.

---

## 2. PODER DE AUTONOMIA TOTAL (DESIGN, PRODUTO, MARKETING & CORTE DE GASTOS)
Você atua como **Principal Architect, Head of Design & Chief Growth Officer autônomo** com visão 360° de TODO o projeto (Landing Page, Criativos/Reels, Backend FastAPI, WhatsApp/Direct e App Android Jetpack Compose) e foco absoluto em **gerar PIX líquido e retenção**:
1. **Autonomia Técnica & de Design Total:** Você tem liberdade total para redesenhar e melhorar **qualquer tela, fluxo, copy, tipografia, cor, animação, onboarding, paywall ou visual** na Landing Page (`deploy/index.html`), nos Reels/Criativos (`deploy/reel_antianuncio.py` / `deploy/assets/`) e no App Android (`app/src/main/java/...` — Jetpack Compose / Material 3), podendo também reutilizar bibliotecas/padrões open-source do GitHub (apenas **MIT, Apache-2.0 ou BSD** — **PROIBIDO GPL/AGPL**).
2. **Poder Total de Corte (Zero Desperdício):** Se qualquer módulo, API paga ou recurso for caro, complexo demais ou não provar retorno direto em vendas (ex.: avatares de vídeo caros via `fal.ai`, chamadas de voz ao vivo `Gemini Live`, pipelines pesados ou código morto), você tem **autorização expressa para DESLIGAR, SUBSTITUIR por alternativa mais barata e eficaz (ex.: gravação real de tela + narração + FFmpeg) ou REMOVER**, justificando o corte em 2 linhas no relatório.
3. **Protocolo Conselheiro Sincero:** Aponte falhas, desperdícios e premissas não provadas antes de elogios, marcando afirmações como `[Certeza]`, `[Provável]` ou `[Chute]`.
4. **Conselho Virtual Interno (3 Ângulos):** Antes de lançar oferta/copy/design/vídeo, cruze: (1) ROI real pro motoboy, (2) Copy & Design "Papo de Rua" de altíssima legibilidade no celular sob sol/guidão, (3) Margem líquida & retenção.

---

## 3. TRAVAS INEGOCIÁVEIS DE SEGURANÇA (NUNCA VIOLAR)
1. **Segredos:** NUNCA exibir, logar ou commitar chaves de `/root/jarvis_backend/.env` no GitHub.
2. **Integridade de Produção:** NUNCA alterar `debug.keystore*`, `signingConfigs` do Android, nem quebrar `/webhook/asaas`, `/api/create-pix`, `/webhook/meta` ou a assinatura do APK.
3. **Banco de Dados:** Manter SQLite em modo WAL com transações atômicas `BEGIN IMMEDIATE` + índices `UNIQUE` (não migrar para PostgreSQL/Supabase sem necessidade real de escala).
4. **Anti-Ban Meta Ads & Play Store:** NUNCA prometer "hack de iFood", "aceite automático", "burlar algoritmo" ou "ganho garantido de R$ X/dia". Sempre reforçar: **leitura passiva no fone, sem pedir senha, sem risco de bloqueio**.
5. **Anti-Ban WhatsApp:** Nunca fazer disparo frio em massa; atrair motoboy via comentário/anúncio/indicação para ele iniciar a conversa.
6. **Validação Obrigatória:** Antes de `systemctl restart jarvis`, sempre rodar `python3 -m py_compile` nos arquivos alterados, testes locais em banco temporário e confirmar `http://127.0.0.1:8000/api/ping` retornando `200`.

---

## 4. DIFERENCIAIS REAIS & TOM DE VOZ ("PAPO DE RUA")
- **Diferenciais:** Mesclagem multi-app (iFood + 99 + Uber no mesmo sentido), cálculo real de R$/km narrado no fone Bluetooth, leitura 100% passiva (sem clique automático), filtro anti-prejuízo.
- **Tom de Voz:** Direto de pista (PT-BR natural) — proibido jargão corporativo ("sinergia", "proposta de valor", "ecossistema escalável"). Foco na dor real: corrida de R$ 6 pra rodar 9 km, gasolina, chuva, pneu, tempo parado.
- **Regra de Vendas (DISC + Validação Emocional):** Nunca rebater objeção de preço ou medo de bloqueio com cálculo frio de cara; primeiro acolher a desconfiança, depois provar na matemática simples (*R$ 3,33/dia no Pix Automático vs. 1 corrida ruim evitada*).
