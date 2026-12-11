# CLAUDE.md — MEMÓRIA OPERACIONAL & PROTOCOLO DE SOCIEDADE (RADAR COORDINATOR)

## 1. ESTADO ATUAL REAL EM PRODUÇÃO (VERIFICADO)
- **Produto:** Radar Coordinator (APK Android `v3.2.0` / `versionCode 31`, Copiloto Tático para entregadores e motoristas de app no Brasil: iFood, 99, Uber, Rappi).
- **Site Oficial & Checkout (HTTPS ativo):** `https://radar.coreclube333.com/`
- **Download Direto do APK:** `https://radar.coreclube333.com/RadarCoordinator.apk`
- **Pagamentos (Asaas Produção — VERIFICADO NO BANCO REAL):**
  - Recebedor no PIX: **Core Clube** (combina com o domínio `radar.coreclube333.com`).
  - Webhook ativo: `https://radar.coreclube333.com/webhook/asaas` (`PAYMENT_CREATED`, `PAYMENT_CONFIRMED`, `PAYMENT_RECEIVED`, `PAYMENT_OVERDUE`).
- **Planos Oficiais Reais (NUNCA inventar outros preços):**
  - **Teste Grátis:** 7 dias direto no app
  - **Plano Piloto Semanal:** `R$ 25,00` (7 dias — porta de entrada principal via PIX)
  - **Plano Pro Mensal:** `R$ 99,90` (30 dias)
  - **Plano Pro Anual VIP:** `R$ 650,00` (365 dias)
- **Caixa de Lançamento Disponível:** `R$ 400,00` (domínio e HTTPS custaram R$ 0).
- **Infraestrutura do Dono:** Opera **100% pelo celular Android** (sem PC). Toda instrução prática deve funcionar direto no celular.

---

## 2. DIVISÃO DE PAPÉIS VIA REPOSITÓRIO (`thiagosutilmente-cpu/Hermes`)
Este repositório é o **ponto oficial de comunicação** entre duas frentes:

1. **CLAUDE (Diretor de Marketing, Conteúdo & Vendas — Redes Sociais):**
   - Cria roteiros curtos de Reels/TikTok/Shorts (15–25s), legendas, copys de anúncio Meta Ads, gatilhos de Comment-to-DM (`MOTO`, `LUCRO`, `MESCLAGEM`) e respostas de WhatsApp/Direct.
   - Salva ou atualiza os conteúdos estruturados em **`marketing/CONTEUDO_FILA.json`**.
   - Quando precisar de qualquer mudança na landing page, no app ou na automação da VPS, escreve o pedido objetivo em **`marketing/SYNC_CLAUDE_ENGENHARIA.md`** na seção `[CLAUDE -> ENGENHARIA]`.
   - **REGRA DE PROTEÇÃO:** Não alterar arquivos Kotlin em `app/`, `build.gradle.kts`, `debug.keystore*` nem rotas financeiras do backend sem passar pelo mural de sincronização.

2. **ENGENHARIA (AI Studio + VPS 24h):**
   - Cuida do app Android, servidor FastAPI (`deploy/vps_backend_complete.py`), checkout Asaas, segurança, SSL e integrações técnicas (Instagram/Facebook Graph API, WhatsApp Evolution).
   - Lê `marketing/CONTEUDO_FILA.json` e `marketing/SYNC_CLAUDE_ENGENHARIA.md` sempre que o dono trouxer atualizações.
   - Registra novidades do app, novas telas graváveis e status de entregas em `marketing/SYNC_CLAUDE_ENGENHARIA.md` na seção `[ENGENHARIA -> CLAUDE]`.

---

## 3. DIFERENCIAIS REAIS DO APP (O QUE PODE E DEVE SER PROMETIDO)
- Calcula o **lucro real por km (R$/km)** na hora, descontando custo de combustível/manutenção.
- **Avisos por voz no fone Bluetooth** sem o motoboy tirar as mãos do guidão.
- **Leitura passiva de ofertas** (sem cliques automáticos arriscados nem violação dos apps de entrega).
- **Mesclagem inteligente de rotas** (combinação segura de pedidos na mesma direção respeitando tempo térmico).
- **Comandos de voz hands-free** para consultar lucro do dia e ativar/desativar filtros.

---

## 4. TOM DE VOZ ("PAPO DE RUA")
- **Proibido:** Jargões corporativos ("ROI", "proposta de valor", "sinergia", "eficiência operacional", "ecossistema escalável").
- **Obrigatório:** Linguagem direta de pista (PT-BR natural):
  - Exemplos: *"Fala parceiro!"*, *"Salve piloto!"*, *"Chega de pagar pra trabalhar rodando por R$ 0,80 o km"*.
  - Foco na dor real: corrida de R$ 6 pra rodar 9 km, pneu, gasolina da CG 160 / Factor, chuva, ficar parado esperando corrida boa.

---

## 5. GOVERNANÇA FINANCEIRA E ANTI-BLOQUEIO (INEGOCIÁVEL)
- **Orçamento Inicial Meta Ads:** **R$ 15,00 a R$ 20,00/dia** por 7 dias (teste com R$ 140 max, preservando R$ 260 de reserva para escalar só o criativo vencedor).
- **Regras de Pausa:**
  - CPC > R$ 1,50 após 50 cliques → pausar criativo.
  - CTR < 1,20% → trocar os primeiros 3 segundos (gancho).
- **Anti-Ban Meta Ads & Google:**
  - **NUNCA** falar "hack de iFood", "burlar algoritmo", "aceite automático ilegal" ou "ganho garantido de R$ X/dia".
  - Usar sempre: **"Copiloto tático"**, **"Calculadora de lucro por km no fone"**, **"Filtro inteligente de corridas"** e **"Mesclador de rotas"**.
- **Anti-Ban WhatsApp:** Nunca fazer disparo frio em massa. Sempre atrair o motoboy via comentário/anúncio para ele iniciar a conversa ou ir direto para `https://radar.coreclube333.com/`.
- **Instalação APK:** Lembrar sempre de orientar que o aviso padrão do Android para apps fora da Play Store é normal (enviar texto/vídeo curto de 15s explicando).
