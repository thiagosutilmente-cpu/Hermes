# Proposta — Mesclagem Viva

Status: Fase 0 e Fase 1 implementadas (commit local). Fases 2+ pendentes.

## Problema
A mesclagem atual mistura cálculo real com catálogo fictício, números fixos (QS 98%, 89% de chance,
penalidade 0.0) e promessas que o app não pode cumprir ("SLA 100%", "Escudo Anti-Ban 100%", "Zero Espera",
"garantidos", "Auto-Aceite"). Isso é risco de reprovação Meta Ads/Play Store e de perda de confiança do
motoboy quando a promessa falha na rua. Existem também vários `costPerKm` soltos (ex.: 0.20 em
`HybridParcelPassengerEngine`, parâmetro em `AngularProximityKitchenMergingOptimizer`).

## Princípio
A mesclagem é uma **estimativa** sobre a rota que o entregador já está fazendo. O app lê passivamente,
calcula e fala no fone; quem decide e toca na tela é o entregador. Nenhum texto promete resultado.

## Fase 0 — Higiene de promessa (feita)
- Textos: "garantido(s)", "SLA x% SEGURO", "Escudo Anti-Ban 100%", "Zero Espera", "Quantum 4D" → linguagem neutra
  e probabilística ("estimado", "estimativa, não garantia").
- Auto-Aceite: padrão **desligado** (`UltraProfitAutoAcceptCriteria.isEnabled` e leitura de prefs).
  Obs.: o nome e a lógica do recurso não foram alterados (acessibilidade fora do escopo).
- Catálogo fictício fora da produção:
  - `generateRealtimeMergedStack()` só como fallback via `demoFallbackStack(isDemoMode)`; em modo real, sem par
    encontrado, o app informa "nenhuma combinação encontrada".
  - `BackgroundOfferDispatcher` não gera mais ofertas simuladas.
  - Cancelamento sem oferta correspondente usa oferta neutra (valor 0), não mais o Tri-Stack BK/Pizza Hut/Subway.
  - Banner "Ghost Sequence" (89% fixo) só aparece no Modo Demo.

## Fase 1 — Núcleo puro testável (feita) — pacote `com.example.merge`
Kotlin puro, sem Android/Compose, testável em JVM.
- `CostModel`: modelo de custo único (combustível + manutenção + depreciação + valor do tempo opcional).
  Defaults são **premissas** ajustáveis, não medições.
- `LiveRoute` / `Stop` / `TravelModel`: posição + paradas em ordem, precedência coleta→entrega, ETA por parada
  (espera de cozinha, tempo de parada, fator de rua sobre Haversine).
- `InsertionEvaluator`: cheapest insertion com precedência; calcula km/min adicionais, custo, ganho líquido,
  atraso imposto a pedidos já em rota e violação **nova** de prazo. Veredito ACCEPT/MARGINAL/REJECT +
  `confidence` (qualidade dos dados, não chance de sucesso) + motivos.

## Pendente (não feito)
1. Migrar `HybridParcelPassengerEngine`, `AngularProximityKitchenMergingOptimizer`, `MergedDeliverySearchEngine`
   e `FuelProfitCalculator` para o `CostModel` único.
2. Ligar `InsertionEvaluator` a ofertas reais (Radar) e à voz; hoje o núcleo não é chamado pelo app.
3. Tela de ajuste do `CostModel` (preço do combustível, km/L) e calibração por histórico do entregador.
4. Remover/renomear de vez o catálogo `getCuratedMergedStacks` e `LiveDispatchSimulator` do APK de produção.
5. Revisar landing/Reels/anúncios com a mesma higiene de promessa; revisar o recurso Auto-Aceite
   frente à regra "leitura 100% passiva" do CLAUDE.md (decisão do dono).
6. Testes de integração com o app (exigem `google-services.json` + SDK no ambiente de CI).
