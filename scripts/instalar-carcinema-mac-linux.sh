#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
APK_PATH="$SCRIPT_DIR/../app/build/outputs/apk/release/app-release.apk"
[ -f "$APK_PATH" ] || APK_PATH="$SCRIPT_DIR/../release/CarCinema.apk"
[ -f "$APK_PATH" ] || APK_PATH="$SCRIPT_DIR/CarCinema.apk"

if [ ! -f "$APK_PATH" ]; then
  echo "[ERROR] No se encontró CarCinema.apk ni app-release.apk"
  exit 1
fi

echo "1) Instalando CarCinema en el Pixel 4 XL..."
adb install -r "$APK_PATH"

echo "2) Concediendo permisos y exención de batería (modo headless)..."
adb shell pm grant com.carcinema.app android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell pm grant com.carcinema.app android.permission.READ_MEDIA_VIDEO 2>/dev/null || true
adb shell dumpsys deviceidle whitelist +com.carcinema.app

echo "3) Iniciando CarCinema..."
adb shell am start -n com.carcinema.app/.MainActivity >/dev/null
sleep 2

PIXEL_IP=$(adb shell ip -f inet addr show wlan0 2>/dev/null | awk '/inet / {sub(/\/.*/, "", $2); print $2; exit}')
echo ""
echo "============================================"
echo "  CarCinema listo en tu Pixel 4 XL"
echo "============================================"
echo "  En el Hyundai Grand i10 (8\"): http://127.0.0.1:8080"
if [ -n "${PIXEL_IP:-}" ]; then
  echo "  Panel Admin (Pixel 7 Pro / PC): http://$PIXEL_IP:8080/admin"
else
  echo "  Panel Admin: conecta el Pixel 4 XL al Wi-Fi y abre http://<IP>:8080/admin"
fi
echo ""
