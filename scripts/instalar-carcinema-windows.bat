@echo off
setlocal enabledelayedexpansion
echo ============================================
echo   CarCinema — Instalador para Pixel 4 XL
echo ============================================
echo.

set APK_PATH=%~dp0..\app\build\outputs\apk\release\app-release.apk
if not exist "%APK_PATH%" set APK_PATH=%~dp0..\release\CarCinema.apk
if not exist "%APK_PATH%" set APK_PATH=%~dp0CarCinema.apk

if not exist "%APK_PATH%" (
  echo [ERROR] No se encontro CarCinema.apk ni app-release.apk.
  pause
  exit /b 1
)

echo 1) Instalando CarCinema en el Pixel 4 XL...
adb install -r "%APK_PATH%"
if errorlevel 1 (
  echo [ERROR] Fallo adb install. Verifica que el Pixel 4 XL este conectado con Depuracion USB.
  pause
  exit /b 1
)

echo 2) Concediendo permisos y exencion de bateria (modo headless)...
adb shell pm grant com.carcinema.app android.permission.POST_NOTIFICATIONS 2>nul
adb shell pm grant com.carcinema.app android.permission.READ_MEDIA_VIDEO 2>nul
adb shell dumpsys deviceidle whitelist +com.carcinema.app

echo 3) Iniciando CarCinema en segundo plano...
adb shell am start -n com.carcinema.app/.MainActivity
timeout /t 2 /nobreak >nul

echo.
echo 4) Direcciones listas:
for /f "tokens=2 delims= " %%a in ('adb shell ip -f inet addr show wlan0 ^| findstr "inet "') do (
  set CIDR=%%a
  for /f "tokens=1 delims=/" %%b in ("!CIDR!") do set PIXEL_IP=%%b
)

echo    - En el Hyundai Grand i10 (navegador en Android Auto): http://127.0.0.1:8080
if defined PIXEL_IP (
  echo    - Panel Admin desde tu Pixel 7 Pro / PC: http://!PIXEL_IP!:8080/admin
) else (
  echo    - Panel Admin: conecta el Pixel 4 XL al Wi-Fi y revisa su IP en el puerto 8080 (/admin)
)
echo.
echo Listo! Ya puedes subir tus peliculas y videos sin tocar la pantalla del Pixel 4 XL.
pause
