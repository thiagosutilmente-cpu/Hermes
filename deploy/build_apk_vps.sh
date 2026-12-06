#!/usr/bin/env bash
# ==============================================================================
# COMPILADOR AUTÔNOMO DO RADAR COORDINATOR APK NA VPS (SEM PC / SEM CABO USB)
# ==============================================================================
set -euo pipefail

REPO_DIR="${HERMES_REPO_DIR:-/root/Hermes}"
APP_DIR="${JARVIS_APP_DIR:-/root/jarvis_backend}"
WEB_ROOT="${APK_PUBLIC_WEB_ROOT:-/var/www/html}"
SDK_ROOT="${ANDROID_SDK_ROOT:-/opt/android-sdk}"
STATE_FILE="${APK_BUILD_STATE_FILE:-/root/jarvis_backend/apk_build_state.json}"

write_state() {
    local state="$1"
    local step="$2"
    local detail="$3"
    python3 - "$STATE_FILE" "$state" "$step" "$detail" <<'PY'
import json, sys, time, os
path, state, step, detail = sys.argv[1:5]
os.makedirs(os.path.dirname(path), exist_ok=True)
tmp = path + ".tmp"
with open(tmp, "w", encoding="utf-8") as f:
    json.dump({
        "state": state,
        "step": step,
        "detail": detail,
        "updated_at": int(time.time()),
    }, f, ensure_ascii=False)
os.replace(tmp, path)
PY
}

on_error() {
    local code=$?
    write_state "failed" "error" "Falha na compilação (código $code). Verifique os últimos logs no painel."
    exit "$code"
}
trap on_error ERR

mkdir -p "$APP_DIR" "$WEB_ROOT" /root/.android

write_state "running" "prepare" "Verificando espaço, memória e dependências do sistema (JDK 21)..."

# Garantir swap temporário caso RAM total seja menor que 5 GB
TOTAL_MEM_KB=$(awk '/MemTotal/ {print $2}' /proc/meminfo 2>/dev/null || echo "0")
TOTAL_SWAP_KB=$(awk '/SwapTotal/ {print $2}' /proc/meminfo 2>/dev/null || echo "0")
if [ "$TOTAL_MEM_KB" -lt 5000000 ] && [ "$TOTAL_SWAP_KB" -lt 1500000 ] && [ ! -f /swapfile_apk ]; then
    echo ">>> Criando swap auxiliar de 2GB para compilação segura..."
    fallocate -l 2G /swapfile_apk 2>/dev/null || dd if=/dev/zero of=/swapfile_apk bs=1M count=2048 status=none
    chmod 600 /swapfile_apk
    mkswap /swapfile_apk >/dev/null
    swapon /swapfile_apk || true
fi

if ! command -v javac >/dev/null 2>&1 || ! command -v unzip >/dev/null 2>&1; then
    echo ">>> Instalando OpenJDK 21 e utilitários..."
    apt-get update -qq
    DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openjdk-21-jdk-headless unzip curl git >/dev/null
fi

export JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
export ANDROID_SDK_ROOT="$SDK_ROOT"
export ANDROID_HOME="$SDK_ROOT"
export PATH="$JAVA_HOME/bin:$SDK_ROOT/cmdline-tools/latest/bin:$SDK_ROOT/platform-tools:$PATH"

write_state "running" "sdk" "Instalando/validando Android SDK 36..."
mkdir -p "$SDK_ROOT/cmdline-tools"

if [ ! -x "$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" ]; then
    echo ">>> Baixando Android Command-line Tools..."
    CMDLINE_ZIP="/tmp/cmdline-tools.zip"
    curl -fSL "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip" -o "$CMDLINE_ZIP"
    rm -rf /tmp/cmdline-unpack "$SDK_ROOT/cmdline-tools/latest"
    unzip -q "$CMDLINE_ZIP" -d /tmp/cmdline-unpack
    mv /tmp/cmdline-unpack/cmdline-tools "$SDK_ROOT/cmdline-tools/latest"
    rm -rf "$CMDLINE_ZIP" /tmp/cmdline-unpack
fi

if [ ! -d "$SDK_ROOT/platforms/android-36" ] || [ ! -d "$SDK_ROOT/build-tools/36.0.0" ]; then
    echo ">>> Aceitando licenças e instalando Android SDK 36..."
    yes | "$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK_ROOT" --licenses >/dev/null 2>&1 || true
    "$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK_ROOT" "platforms;android-36" "build-tools;36.0.0" "platform-tools" >/dev/null
fi

write_state "running" "repo" "Sincronizando código mais recente do repositório..."
if [ ! -d "$REPO_DIR/.git" ]; then
    rm -rf "$REPO_DIR"
    git clone "https://github.com/thiagosutilmente-cpu/Hermes.git" "$REPO_DIR"
else
    git -C "$REPO_DIR" fetch origin main --quiet || true
    git -C "$REPO_DIR" pull --ff-only origin main >/dev/null 2>&1 || true
fi

if [ ! -f "$REPO_DIR/app/google-services.json" ]; then
    echo "❌ app/google-services.json ausente em $REPO_DIR"
    exit 1
fi

if [ -f "$REPO_DIR/debug.keystore.base64" ] && [ ! -f /root/.android/debug.keystore ]; then
    base64 -d "$REPO_DIR/debug.keystore.base64" > /root/.android/debug.keystore
    chmod 600 /root/.android/debug.keystore
fi

write_state "running" "gradle" "Compilando RadarCoordinator.apk (Gradle assembleDebug — leva ~2 a 4 min)..."
cd "$REPO_DIR"
chmod +x ./gradlew
./gradlew :app:assembleDebug --no-daemon --max-workers=2 -Dorg.gradle.jvmargs="-Xmx1536m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8"

APK_OUT="$REPO_DIR/app/build/outputs/apk/debug/app-debug.apk"
if [ ! -f "$APK_OUT" ]; then
    echo "❌ APK não encontrado após build em $APK_OUT"
    exit 1
fi

write_state "running" "publish" "Publicando RadarCoordinator.apk oficial na VPS..."
cp -f "$APK_OUT" "$APP_DIR/.RadarCoordinator.apk.tmp"
mv -f "$APP_DIR/.RadarCoordinator.apk.tmp" "$APP_DIR/RadarCoordinator.apk"
cp -f "$APP_DIR/RadarCoordinator.apk" "$WEB_ROOT/.RadarCoordinator.apk.tmp"
mv -f "$WEB_ROOT/.RadarCoordinator.apk.tmp" "$WEB_ROOT/RadarCoordinator.apk"
chmod 644 "$WEB_ROOT/RadarCoordinator.apk"

APK_SIZE=$(stat -c%s "$WEB_ROOT/RadarCoordinator.apk" 2>/dev/null || wc -c < "$WEB_ROOT/RadarCoordinator.apk")
write_state "success" "done" "APK compilado e publicado com sucesso ($APK_SIZE bytes)!"
echo "✅ RadarCoordinator.apk publicado em $WEB_ROOT/RadarCoordinator.apk ($APK_SIZE bytes)"
