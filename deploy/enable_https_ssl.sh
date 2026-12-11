#!/usr/bin/env bash
# ==============================================================================
# ATIVADOR DE HTTPS (SSL/TLS) COM LET'S ENCRYPT + NGINX PARA PRODUÇÃO
# Uso: bash deploy/enable_https_ssl.sh radar.coreclube333.com thiagosutilmente@gmail.com
# ==============================================================================
set -e

DOMAIN="${1:-radar.coreclube333.com}"
EMAIL="${2:-thiagosutilmente@gmail.com}"

echo "🔐 [1/5] Instalando/verificando Nginx e Certbot para: ${DOMAIN}"
apt-get update -y
apt-get install -y nginx certbot python3-certbot-nginx

if command -v ufw >/dev/null 2>&1; then
    ufw allow 80/tcp >/dev/null 2>&1 || true
    ufw allow 443/tcp >/dev/null 2>&1 || true
fi

echo "⚙️ [2/5] Configurando Nginx (Landing Page, API, Webhook Asaas, APK e WebSocket)..."
cat > /etc/nginx/sites-available/jarvis <<EOF
server {
    listen 80;
    server_name ${DOMAIN} 187.77.248.73;

    client_max_body_size 100M;

    # Painel admin permanece isolado apenas via túnel SSH local (porta 8443)
    location = /admin.html {
        return 404;
    }

    # WebSocket KeepAlive de telemetria
    location /ws/ {
        proxy_pass http://127.0.0.1:8000;
        proxy_http_version 1.1;
        proxy_set_header Upgrade \$http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_set_header Host \$host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
        proxy_read_timeout 3600s;
    }

    # API, Webhooks Asaas, Health e Downloads dinâmicos
    location ~ ^/(api|webhook|download|health) {
        proxy_pass http://127.0.0.1:8000;
        proxy_set_header Host \$host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
        proxy_read_timeout 120s;
    }

    # Download direto do APK oficial
    location = /RadarCoordinator.apk {
        alias /var/www/html/RadarCoordinator.apk;
        default_type application/vnd.android.package-archive;
        add_header Content-Disposition 'attachment; filename="RadarCoordinator.apk"';
        add_header Cache-Control "no-cache";
    }

    # Landing page e arquivos estáticos
    location / {
        root /var/www/html;
        index index.html;
        try_files \$uri \$uri/ /index.html;
    }
}
EOF

ln -sf /etc/nginx/sites-available/jarvis /etc/nginx/sites-enabled/jarvis
rm -f /etc/nginx/sites-enabled/default
nginx -t && systemctl reload nginx

echo "🔒 [3/5] Emitindo certificado SSL gratuito Let's Encrypt para ${DOMAIN}..."
certbot --nginx \
    -d "${DOMAIN}" \
    --non-interactive \
    --agree-tos \
    -m "${EMAIL}" \
    --redirect

systemctl enable certbot.timer >/dev/null 2>&1 || true

echo "📝 [4/5] Atualizando variáveis de ambiente na VPS para usar HTTPS..."
ENV_FILE="/root/jarvis_backend/.env"
mkdir -p /root/jarvis_backend
touch "$ENV_FILE"

set_env_var() {
    local key="$1"
    local val="$2"
    if grep -q "^${key}=" "$ENV_FILE"; then
        sed -i "s|^${key}=.*|${key}=${val}|" "$ENV_FILE"
    else
        echo "${key}=${val}" >> "$ENV_FILE"
    fi
}

set_env_var "PUBLIC_BASE_URL" "https://${DOMAIN}"
set_env_var "APK_DOWNLOAD_URL" "https://${DOMAIN}/RadarCoordinator.apk"
set_env_var "CHECKOUT_LANDING_URL" "https://${DOMAIN}/"
set_env_var "ALLOWED_ORIGINS" "https://${DOMAIN},http://187.77.248.73,http://187.77.248.73:8000,http://127.0.0.1:8443,http://localhost:8443"

systemctl restart jarvis >/dev/null 2>&1 || true
nginx -t && systemctl reload nginx
sleep 2

echo "🧪 [5/5] Testando HTTPS em tempo real..."
curl -fsS "https://${DOMAIN}/api/ping" && echo ""
echo ""
echo "=================================================================="
echo "✅ HTTPS ATIVADO COM CADEADO VERDE!"
echo "👉 Site Oficial: https://${DOMAIN}/"
echo "👉 Download APK: https://${DOMAIN}/RadarCoordinator.apk"
echo "👉 Webhook Asaas: https://${DOMAIN}/webhook/asaas"
echo "👉 Política de Privacidade: https://${DOMAIN}/privacy.html"
echo "=================================================================="
