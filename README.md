# CarCinema (v1.0.1)

Centro de cine local (**100% offline**) + accesos rápidos de **YouTube** diseñado para correr en un **Google Pixel 4 XL dedicado** (incluso con pantalla dañada / *headless*) y proyectarse en la pantalla de **8" del Hyundai Grand i10 2024** vía Android Auto — **sin necesidad de PC**.

---

## Características

* **Interfaz táctil para pantalla de 8" (`http://127.0.0.1:8080`):**
  * **🧸 Niño (Offline):** Videos y caricaturas con portadas extraídas automáticamente, tarjeta **Continuar viendo** y **Auto-siguiente** al terminar cada episodio.
  * **🎬 Películas (Offline):** Reproducción fluida con *streaming* HTTP `206 Partial Content` (adelanto/retroceso instantáneo `±15s`), subtítulos `.srt`/`.vtt` convertidos al vuelo y guardado automático de progreso en SQLite.
  * **🔒 Bloqueo niño:** Oculta los controles y exige 2 toques seguidos para desbloquear.
  * **▶️ YouTube (Online por Hotspot):** Detecta automáticamente si el Pixel 4 XL tiene internet; botones grandes de canales/playlists favoritas sin teclear en el carro + acceso a YouTube completo.
* **Panel Remoto sin memorizar IPs (`http://carcinema.local:8080/admin`):**
  * Respondedor **mDNS RFC 6762** integrado (`carcinema.local`) + `NsdManager`, así que entras directo desde Chrome en tu **Pixel 7 Pro** sin buscar la IP.
  * Sube películas y videos (`.mp4`, `.mkv`, `.webm`) y subtítulos (`.srt`) por Wi-Fi o Hotspot.
  * Muestra estado real de **batería, temperatura (°C), almacenamiento libre y red** del Pixel 4 XL (también visible tocando `⚙️` en la pantalla de 8" del carro).
* **100% automático (*Headless*):**
  * `BootReceiver` + `ForegroundService` arrancan el servidor y `carcinema.local` automáticamente al encender el Pixel 4 XL o conectarlo al puerto USB del carro.

---

## Instalación sin PC (solo con tu teléfono)

1. Descarga el APK precompilado: `release/CarCinema.apk`.
2. **Si la pantalla del Pixel 4 XL aún deja tocar (o con un mouse USB-C):** instala `CarCinema.apk` directo en el 4 XL, ábrelo una vez y pon su batería en *Sin restricciones*.
3. **Si la pantalla del Pixel 4 XL está completamente muerta:** conecta tu Pixel 7 Pro ↔ Pixel 4 XL con un cable USB-C a USB-C e instala `CarCinema.apk` usando **Bugjaeger** desde tu Pixel 7 Pro.
4. En tu Pixel 7 Pro (en el mismo Wi-Fi o Hotspot), abre en Chrome: **`http://carcinema.local:8080/admin`** (guárdalo en favoritos o en tu pantalla de inicio) y sube tus videos y canales de YouTube.
5. En el **Hyundai Grand i10 2024**, abre `http://127.0.0.1:8080` en tu navegador proyectado en Android Auto.

*(Si prefieres instalar con PC por ADB, también están los scripts opcionales en `scripts/`.)*

### Compilación desde código fuente

```bash
gradle assembleRelease --no-daemon
```

### Tip para cuidar el Pixel 4 XL en el carro
* En **LineageOS → Ajustes → Batería → Charging Control**, activa el límite de carga al **80%** para cuidar la batería al estar conectado al USB del carro.
* Evita dejarlo al sol directo sobre el tablero; guárdalo en la consola o guantera.
