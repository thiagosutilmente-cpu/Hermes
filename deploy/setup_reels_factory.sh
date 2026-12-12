#!/bin/bash
# ==============================================================================
# RADAR COORDINATOR - INSTALADOR DA FÁBRICA AUTOMÁTICA DE REELS VLOG (R$ 0)
# ==============================================================================
# Instala FFmpeg, fontes PT-BR, edge-tts e Pillow na VPS, configura o modo Reels
# no piloto automático diário (11:00 e 18:00 BRT) e já publica o 1º Reels Vlog!
# ==============================================================================
set -e

echo "=================================================================="
echo "🎬 INSTALANDO FÁBRICA AUTOMÁTICA DE REELS VLOG (RADAR COORDINATOR)"
echo "=================================================================="

echo ">>> [1/5] Instalando FFmpeg e fontes nítidas de legenda..."
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq ffmpeg fonts-dejavu-core fonts-liberation

echo ">>> [2/5] Instalando edge-tts (voz neural BR) e Pillow (HUD do Radar)..."
if [ -x /root/jarvis_backend/venv/bin/pip ]; then
    /root/jarvis_backend/venv/bin/pip install -q --upgrade edge-tts Pillow requests
fi
pip3 install -q --break-system-packages --upgrade edge-tts Pillow requests 2>/dev/null \
    || pip3 install -q --upgrade edge-tts Pillow requests

echo ">>> [3/5] Garantindo pastas de apresentadores, influencers reais e saída..."
mkdir -p /var/www/html/assets/reels_bg \
         /var/www/html/assets/reels_presenter \
         /var/www/html/assets/influencers \
         /var/www/html/assets/broll_library \
         /var/www/html/assets/clips \
         /var/www/html/assets/generated \
         /root/jarvis_backend/assets/reels_bg \
         /root/jarvis_backend/assets/reels_presenter \
         /root/jarvis_backend/assets/influencers \
         /root/jarvis_backend/assets/broll_library \
         /root/jarvis_backend/assets/clips \
         /root/jarvis_backend/assets/generated

if [ -d /root/Hermes/deploy/assets/reels_bg ]; then
    cp -rf /root/Hermes/deploy/assets/reels_bg/* /var/www/html/assets/reels_bg/ 2>/dev/null || true
    cp -rf /root/Hermes/deploy/assets/reels_bg/* /root/jarvis_backend/assets/reels_bg/ 2>/dev/null || true
fi
if [ -d /root/Hermes/deploy/assets/reels_presenter ]; then
    cp -rf /root/Hermes/deploy/assets/reels_presenter/* /var/www/html/assets/reels_presenter/ 2>/dev/null || true
    cp -rf /root/Hermes/deploy/assets/reels_presenter/* /root/jarvis_backend/assets/reels_presenter/ 2>/dev/null || true
fi

echo ">>> [4/5] Ativando modo REELS no piloto automático (11:00 e 18:00 BRT)..."
ENV_FILE="/root/jarvis_backend/.env"
if [ -f "$ENV_FILE" ]; then
    if grep -q "^META_AUTOPILOT_MODE=" "$ENV_FILE"; then
        sed -i 's/^META_AUTOPILOT_MODE=.*/META_AUTOPILOT_MODE=reels/' "$ENV_FILE"
    else
        echo "META_AUTOPILOT_MODE=reels" >> "$ENV_FILE"
    fi
    if grep -q "^META_ORGANIC_AUTO_PUBLISH=" "$ENV_FILE"; then
        sed -i 's/^META_ORGANIC_AUTO_PUBLISH=.*/META_ORGANIC_AUTO_PUBLISH=true/' "$ENV_FILE"
    else
        echo "META_ORGANIC_AUTO_PUBLISH=true" >> "$ENV_FILE"
    fi
fi

# Usa o Python do venv se existir para garantir todas as bibliotecas no cron
PY_BIN="/usr/bin/python3"
if [ -x /root/jarvis_backend/venv/bin/python3 ]; then
    PY_BIN="/root/jarvis_backend/venv/bin/python3"
fi

cat > /etc/cron.d/radar-autopilot <<EOF
# Radar Coordinator - Piloto Automático 24h (Reels Vlog às 11:00 e 18:00 Horário de Brasília)
SHELL=/bin/bash
PATH=/usr/local/sbin:/usr/local/bin:/sbin:/bin:/usr/sbin:/usr/bin
0 14,21 * * * root $PY_BIN /root/jarvis_backend/auto_reels_factory.py --publish >> /var/log/radar_autopilot.log 2>&1
EOF
chmod 644 /etc/cron.d/radar-autopilot
systemctl restart cron 2>/dev/null || true
systemctl restart jarvis 2>/dev/null || true
sleep 2

echo ">>> [5/5] Renderizando e publicando o 1º REELS VLOG automático agora..."
echo "⏳ Isso leva cerca de 25 a 60 segundos (gerando roteiro, voz BR, vídeo MP4 e enviando ao Instagram/Facebook)..."
$PY_BIN /root/jarvis_backend/auto_reels_factory.py --publish

echo ""
echo "=================================================================="
echo "🎉 FÁBRICA DE REELS VLOG 100% ATIVA!"
echo "👉 Seu 1º Reels Vlog já foi publicado no Instagram e Facebook!"
echo "👉 Próximos Reels automáticos: todos os dias às 11:00 e 18:00 (Brasília)"
echo "💡 Dica futura: quando quiser usar vídeos reais da rua ou Veo,"
echo "   basta colocar arquivos .mp4 em /var/www/html/assets/clips/"
echo "=================================================================="
