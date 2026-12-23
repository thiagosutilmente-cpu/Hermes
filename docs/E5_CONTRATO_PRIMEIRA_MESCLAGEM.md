# E5 — Contrato do gatilho de cobrança (primeira mesclagem aceita)

Modelo do dono: app grátis até a **primeira mesclagem ACEITA** ou o **teto de dias**, o que vier primeiro.
O estado vive **no servidor**. O app só consulta/registra; nunca decide cobrança por flag local.

STATUS: cliente implementado; servidor implementado na E5b (commit local, sem deploy em producao). Antes: so existia /api/v1/trial/*.
Sem o endpoint, o cliente recebe 404 => `Unknown` (não é "aceita", não é "cobrar"). Nada é bloqueado ou cobrado pelo app.

## GET /api/v1/billing/first-merge/status?deviceId=&userUid=
## POST /api/v1/billing/first-merge/accept   {"deviceId","userUid","comboId"}
Resposta (ambos, 200):
{"firstMergeAccepted":bool,"acceptedAt":"ISO-8601|null","trialExpiresAt":"ISO-8601|null","chargeDue":bool}

Regras do servidor (pendência):
- `accept` é idempotente: a primeira aceitação grava `acceptedAt`; repetições devolvem o mesmo estado.
- chave: mesma identidade do trial (`device_hash`/`user_uid`), tabela nova ou coluna em `trial_grants`.
- `chargeDue = firstMergeAccepted || agora >= trialExpiresAt` (teto de dias definido pelo servidor/dono).
- rate limit como nos demais endpoints; sem segredo no corpo.
- Enforcement do paywall (o que fazer quando `chargeDue`) NÃO foi implementado: toca checkout/valores, fora do escopo.
