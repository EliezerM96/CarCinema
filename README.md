# CarCinema (v1.0.0)

Centro de cine local (**100% offline**) + accesos rápidos de **YouTube** diseñado para correr en un **Google Pixel 4 XL dedicado** (incluso con pantalla dañada / *headless*) y proyectarse en la pantalla de **8" del Hyundai Grand i10 2024** vía Android Auto.

---

## Características

* **Interfaz táctil para pantalla de 8" (`http://127.0.0.1:8080`):**
  * **🧸 Niño (Offline):** Videos y caricaturas con portadas extraídas automáticamente, tarjeta **Continuar viendo** y **Auto-siguiente** al terminar cada episodio.
  * **🎬 Películas (Offline):** Reproducción fluida con *streaming* HTTP `206 Partial Content` (adelanto/retroceso instantáneo `±15s`), subtítulos `.srt`/`.vtt` convertidos al vuelo y guardado automático de progreso en SQLite.
  * **🔒 Bloqueo niño:** Oculta los controles y exige 2 toques seguidos para desbloquear.
  * **▶️ YouTube (Online por Hotspot):** Detecta automáticamente si el Pixel 4 XL tiene internet; botones grandes de canales/playlists favoritas sin teclear en el carro + acceso a YouTube completo.
* **Panel Remoto sin tocar la pantalla rota (`http://<IP-PIXEL4XL>:8080/admin`):**
  * Sube películas y videos (`.mp4`, `.mkv`, `.webm`) y subtítulos (`.srt`) desde tu **Pixel 7 Pro** o PC por Wi-Fi local.
  * Cambia videos entre **Niño** y **Películas**, renombra, reinicia progreso o elimina.
  * Muestra estado real de **batería, temperatura (°C), almacenamiento libre y red** del Pixel 4 XL.
* **100% automático (*Headless*):**
  * `BootReceiver` + `ForegroundService` arrancan el servidor automáticamente al encender el Pixel 4 XL o conectarlo al puerto USB del carro.

---

## Compilación

```bash
gradle assembleRelease --no-daemon
```

APK generado: `app/build/outputs/apk/release/app-release.apk`

---

## Instalación en el Pixel 4 XL (1 sola vez)

1. Conecta el Pixel 4 XL por USB a tu computadora (con Depuración USB activa).
2. Ejecuta:
   * **Windows:** `scripts\instalar-carcinema-windows.bat`
   * **Mac / Linux:** `chmod +x scripts/instalar-carcinema-mac-linux.sh && ./scripts/instalar-carcinema-mac-linux.sh`
3. Abre en tu Pixel 7 Pro o computadora la dirección `http://<IP>:8080/admin` que muestra el script y sube tus ~10 videos y canales favoritos de YouTube.
4. En el **Hyundai Grand i10 2024**: abre `http://127.0.0.1:8080` en tu navegador proyectado en Android Auto (ej. Fermata Auto / CarStream) y guárdalo como página de inicio o marcador.

### Tip para cuidar el Pixel 4 XL en el carro
* En **LineageOS → Ajustes → Batería → Charging Control**, activa el límite de carga al **80%** para cuidar la batería al estar conectado al USB del carro.
* Evita dejarlo al sol directo sobre el tablero; guárdalo en la consola o guantera.
