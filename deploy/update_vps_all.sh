#!/bin/bash
# ==============================================================================
# ATUALIZADOR INTEGRAL DA VPS: TELEMETRIA, CHECKOUT, DASHBOARD E APK ASSINADO
# ==============================================================================
set -e

echo ">>> [1/4] Atualizando Código, Landing Page e Arquivos no Nginx..."
mkdir -p /var/www/html /root/jarvis_backend
rm -f /var/www/html/admin.html
[ -f /root/Hermes/deploy/admin.html ] && cp -vf /root/Hermes/deploy/admin.html /root/jarvis_backend/admin.html
[ -f /root/Hermes/deploy/index.html ] && cp -vf /root/Hermes/deploy/index.html /var/www/html/index.html && cp -vf /root/Hermes/deploy/index.html /root/jarvis_backend/index.html
[ -f /root/Hermes/deploy/privacy.html ] && cp -vf /root/Hermes/deploy/privacy.html /var/www/html/privacy.html && cp -vf /root/Hermes/deploy/privacy.html /root/jarvis_backend/privacy.html
[ -f /root/Hermes/deploy/vps_backend_complete.py ] && cp -vf /root/Hermes/deploy/*.py /root/jarvis_backend/
[ -f /root/Hermes/deploy/build_apk_vps.sh ] && cp -vf /root/Hermes/deploy/*.sh /root/jarvis_backend/ && chmod +x /root/jarvis_backend/*.sh
[ -f /root/Hermes/deploy/requirements.txt ] && cp -vf /root/Hermes/deploy/requirements.txt /root/jarvis_backend/requirements.txt

if [ ! -f /root/jarvis_backend/.env ] && [ -f /root/Hermes/deploy/.env.production.example ]; then
    cp -vf /root/Hermes/deploy/.env.production.example /root/jarvis_backend/.env
    echo "📝 Arquivo /root/jarvis_backend/.env criado a partir do modelo. Preencha suas chaves!"
fi

mkdir -p /var/www/html/assets /var/www/html/assets/generated /var/www/html/assets/broll_library /root/jarvis_backend/assets /root/jarvis_backend/assets/generated /root/jarvis_backend/assets/broll_library
[ -d /root/Hermes/public/assets ] && cp -rf /root/Hermes/public/assets/* /var/www/html/assets/ 2>/dev/null || true
[ -d /root/Hermes/deploy/assets ] && cp -rf /root/Hermes/deploy/assets/* /var/www/html/assets/ 2>/dev/null || true
[ -d /root/Hermes/deploy/assets ] && cp -rf /root/Hermes/deploy/assets/* /root/jarvis_backend/assets/ 2>/dev/null || true

echo ">>> [2/4] Sincronizando APK oficial preservando a assinatura original..."
APK_SOURCE=""
for candidate in \
    /root/Hermes/RadarCoordinator.apk \
    /root/Hermes/deploy/RadarCoordinator.apk \
    /root/Hermes/.build-outputs/app-debug.apk \
    /var/www/html/RadarCoordinator.apk \
    /root/jarvis_backend/RadarCoordinator.apk; do
    if [ -f "$candidate" ]; then
        APK_SOURCE="$candidate"
        break
    fi
done

if [ -n "$APK_SOURCE" ]; then
    [ "$APK_SOURCE" != "/var/www/html/RadarCoordinator.apk" ] && cp -vf "$APK_SOURCE" /var/www/html/RadarCoordinator.apk
    [ "$APK_SOURCE" != "/root/jarvis_backend/RadarCoordinator.apk" ] && cp -vf "$APK_SOURCE" /root/jarvis_backend/RadarCoordinator.apk
    echo "✅ APK oficial publicado em /var/www/html/RadarCoordinator.apk (assinatura original preservada)"
else
    APK_RELEASE_URL="https://github.com/thiagosutilmente-cpu/Hermes/releases/download/latest-apk/RadarCoordinator.apk"
    if curl -fSL "$APK_RELEASE_URL" -o /var/www/html/RadarCoordinator.apk 2>/dev/null && [ -s /var/www/html/RadarCoordinator.apk ]; then
        cp -f /var/www/html/RadarCoordinator.apk /root/jarvis_backend/RadarCoordinator.apk
        echo "✅ APK baixado automaticamente do GitHub Releases para /var/www/html/RadarCoordinator.apk"
    else
        rm -f /var/www/html/RadarCoordinator.apk
        echo "⚠️ Nenhum arquivo RadarCoordinator.apk encontrado ainda. Aguarde o workflow Build APK no GitHub terminar e rode este script novamente."
    fi
fi

echo ">>> [3/4] Atualizando dependências e reiniciando backend Jarvis..."
if [ -d /root/jarvis_backend/venv ]; then
    /root/jarvis_backend/venv/bin/pip install -q -r /root/jarvis_backend/requirements.txt || true
fi
systemctl restart jarvis 2>/dev/null || echo "Jarvis reiniciado ou em container."
[ -f /etc/nginx/sites-available/jarvis ] && sed -i 's/client_max_body_size 50M;/client_max_body_size 100M;/g' /etc/nginx/sites-available/jarvis || true
nginx -t && systemctl reload nginx 2>/dev/null || true
sleep 3

echo ">>> [4/4] Verificando endpoints e pré-requisitos de lançamento..."
curl -s http://127.0.0.1:8000/api/ping || echo "Ping falhou"
echo ""
if [ -f /root/jarvis_backend/pre_launch_check.py ]; then
    python3 /root/jarvis_backend/pre_launch_check.py || true
fi

echo ""
echo "=================================================================="
echo "✅ VPS 100% ATUALIZADA!"
echo "👉 Painel Admin Isolado (via túnel SSH 8443): http://127.0.0.1:8443/"
echo "👉 Landing Page Pública: https://radar.coreclube333.com/"
echo "=================================================================="
