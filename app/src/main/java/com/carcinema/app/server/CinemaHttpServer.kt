package com.carcinema.app.server

import android.content.Context
import android.util.Log
import com.carcinema.app.data.DeviceStatus
import com.carcinema.app.data.MediaLibraryManager
import com.carcinema.app.data.VideoItem
import com.carcinema.app.data.YoutubeFavorite
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class CinemaHttpServer(
    private val context: Context,
    private val mediaManager: MediaLibraryManager,
    val port: Int = DEFAULT_PORT
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var pool: ExecutorService? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        pool = Executors.newCachedThreadPool()
        acceptThread = Thread({
            try {
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", port))
                }
                serverSocket = ss
                Log.i(TAG, "CarCinema HTTP server listening on 0.0.0.0:$port")

                while (running.get() && !ss.isClosed) {
                    try {
                        val socket = ss.accept()
                        socket.soTimeout = 60_000
                        pool?.execute { handleClient(socket) }
                    } catch (e: Throwable) {
                        if (running.get()) {
                            Log.w(TAG, "Accept error: ${e.message}")
                        }
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to start server on port $port", e)
                running.set(false)
            }
        }, "CarCinema-Accept")
        acceptThread?.start()
    }

    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
        pool?.shutdownNow()
        pool = null
    }

    fun isRunning(): Boolean = running.get()

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            try {
                val input = BufferedInputStream(sock.getInputStream(), 64 * 1024)
                val output = BufferedOutputStream(sock.getOutputStream(), 64 * 1024)

                val requestLine = readLineCrLf(input) ?: return
                if (requestLine.isBlank()) return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return

                val method = parts[0].uppercase(Locale.ROOT)
                val rawTarget = parts[1]
                val path = rawTarget.substringBefore('?')
                val query = rawTarget.substringAfter('?', "")

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLineCrLf(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val k = line.substring(0, idx).trim().lowercase(Locale.ROOT)
                        val v = line.substring(idx + 1).trim()
                        headers[k] = v
                    }
                }

                if (method == "OPTIONS") {
                    sendEmpty(output, 204, "No Content")
                    return
                }

                route(method, path, query, headers, input, output)
                output.flush()
            } catch (_: java.net.SocketException) {
                // Normal when browser cancels a video Range request while seeking
            } catch (e: Throwable) {
                Log.w(TAG, "Request error: ${e.message}")
            }
        }
    }

    private fun route(
        method: String,
        path: String,
        query: String,
        headers: Map<String, String>,
        input: InputStream,
        output: OutputStream
    ) {
        val db = mediaManager.db

        // 1. Static HTML Web Apps (100% offline from assets)
        if (method == "GET" && (path == "/" || path == "/index.html" || path == "/car")) {
            serveAsset(output, "car.html", "text/html; charset=utf-8")
            return
        }
        if (method == "GET" && (path == "/admin" || path == "/admin/")) {
            serveAsset(output, "admin.html", "text/html; charset=utf-8")
            return
        }

        // 2. Status API
        if (method == "GET" && path == "/api/status") {
            val st = mediaManager.getDeviceStatus(port)
            sendJson(output, 200, statusToJson(st).toString())
            return
        }

        // 3. Videos API
        if (method == "GET" && path == "/api/videos") {
            val cat = parseQueryParam(query, "category")
            val arr = JSONArray()
            for (v in db.getAllVideos(cat)) {
                arr.put(videoToJson(v))
            }
            sendJson(output, 200, arr.toString())
            return
        }

        if (method == "POST" && path == "/api/scan") {
            val added = mediaManager.scanAllFolders()
            val resp = JSONObject().put("ok", true).put("added", added)
            sendJson(output, 200, resp.toString())
            return
        }

        // Streaming binary upload: POST /api/upload
        if (method == "POST" && path == "/api/upload") {
            handleVideoUpload(headers, input, output)
            return
        }

        // Video item actions: /api/videos/{id}/...
        val videoProgressMatch = Regex("^/api/videos/(\\d+)/progress$").matchEntire(path)
        if (method == "POST" && videoProgressMatch != null) {
            val id = videoProgressMatch.groupValues[1].toLong()
            val body = readBodyString(input, headers)
            val json = JSONObject(body.ifBlank { "{}" })
            val posMs = json.optLong("positionMs", 0L)
            val durMs = if (json.has("durationMs")) json.optLong("durationMs", 0L) else null
            val ok = db.updateProgress(id, posMs, durMs)
            sendJson(output, if (ok) 200 else 404, JSONObject().put("ok", ok).toString())
            return
        }

        val videoUpdateMatch = Regex("^/api/videos/(\\d+)/update$").matchEntire(path)
        if (method == "POST" && videoUpdateMatch != null) {
            val id = videoUpdateMatch.groupValues[1].toLong()
            val body = readBodyString(input, headers)
            val json = JSONObject(body.ifBlank { "{}" })
            val ok = db.updateVideoMeta(
                id = id,
                title = json.optString("title", "").takeIf { it.isNotBlank() },
                category = json.optString("category", "").takeIf { it.isNotBlank() },
                resetProgress = json.optBoolean("resetProgress", false)
            )
            sendJson(output, if (ok) 200 else 404, JSONObject().put("ok", ok).toString())
            return
        }

        val videoSubMatch = Regex("^/api/videos/(\\d+)/subtitle$").matchEntire(path)
        if (method == "POST" && videoSubMatch != null) {
            val id = videoSubMatch.groupValues[1].toLong()
            handleSubtitleUpload(id, headers, input, output)
            return
        }

        val videoDeleteMatch = Regex("^/api/videos/(\\d+)$").matchEntire(path)
        if (method == "DELETE" && videoDeleteMatch != null) {
            val id = videoDeleteMatch.groupValues[1].toLong()
            val ok = mediaManager.deleteVideoAndFiles(id)
            sendJson(output, if (ok) 200 else 404, JSONObject().put("ok", ok).toString())
            return
        }

        // 4. YouTube Favorites API
        if (method == "GET" && path == "/api/youtube") {
            val arr = JSONArray()
            for (fav in db.getAllYoutubeFavorites()) {
                arr.put(youtubeToJson(fav))
            }
            sendJson(output, 200, arr.toString())
            return
        }

        if (method == "POST" && path == "/api/youtube") {
            val body = readBodyString(input, headers)
            val json = JSONObject(body.ifBlank { "{}" })
            val title = json.optString("title", "").trim()
            val url = json.optString("url", "").trim()
            if (title.isBlank() || url.isBlank()) {
                sendJson(output, 400, JSONObject().put("error", "Falta título o URL").toString())
                return
            }
            val normalizedUrl = if (url.startsWith("http://") || url.startsWith("https://")) {
                url
            } else {
                "https://$url"
            }
            val fav = YoutubeFavorite(
                title = title,
                url = normalizedUrl,
                audience = json.optString("audience", "Niño").ifBlank { "Niño" },
                kind = json.optString("kind", "Canal").ifBlank { "Canal" },
                emoji = json.optString("emoji", "▶️").ifBlank { "▶️" },
                accent = json.optString("accent", "#dc2626").ifBlank { "#dc2626" }
            )
            val id = db.insertYoutubeFavorite(fav)
            sendJson(output, 200, youtubeToJson(fav.copy(id = id)).toString())
            return
        }

        val ytDeleteMatch = Regex("^/api/youtube/(\\d+)$").matchEntire(path)
        if (method == "DELETE" && ytDeleteMatch != null) {
            val id = ytDeleteMatch.groupValues[1].toLong()
            val ok = db.deleteYoutubeFavorite(id)
            sendJson(output, if (ok) 200 else 404, JSONObject().put("ok", ok).toString())
            return
        }

        // 5. Video Streaming with HTTP 206 Range Support
        val mediaMatch = Regex("^/media/(\\d+)$").matchEntire(path)
        if ((method == "GET" || method == "HEAD") && mediaMatch != null) {
            val id = mediaMatch.groupValues[1].toLong()
            val video = db.getVideoById(id)
            if (video == null) {
                sendText(output, 404, "Not Found", "Video no encontrado")
                return
            }
            val file = File(video.filePath)
            if (!file.exists()) {
                sendText(output, 404, "Not Found", "Archivo no existe")
                return
            }
            serveFileWithRange(
                output = output,
                file = file,
                mimeType = guessVideoMime(file.name),
                rangeHeader = headers["range"],
                headOnly = (method == "HEAD")
            )
            return
        }

        // 6. Thumbnail JPEG
        val thumbMatch = Regex("^/thumb/(\\d+)$").matchEntire(path)
        if (method == "GET" && thumbMatch != null) {
            val id = thumbMatch.groupValues[1].toLong()
            val video = db.getVideoById(id)
            val thumbFile = video?.thumbPath?.let { File(it) }
            if (thumbFile != null && thumbFile.exists()) {
                serveSmallFile(output, thumbFile, "image/jpeg", cacheSeconds = 3600)
            } else {
                sendText(output, 404, "Not Found", "No thumb")
            }
            return
        }

        // 7. Subtitle WebVTT (auto-converted from .srt if needed)
        val subMatch = Regex("^/subtitle/(\\d+)$").matchEntire(path)
        if (method == "GET" && subMatch != null) {
            val id = subMatch.groupValues[1].toLong()
            val video = db.getVideoById(id)
            val subFile = video?.subtitlePath?.let { File(it) }
            if (subFile != null && subFile.exists()) {
                val raw = subFile.readText(StandardCharsets.UTF_8)
                val vtt = mediaManager.convertSrtToVtt(raw)
                val bytes = vtt.toByteArray(StandardCharsets.UTF_8)
                val hdr = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: text/vtt; charset=utf-8\r\n")
                    append("Content-Length: ${bytes.size}\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(hdr.toByteArray(StandardCharsets.UTF_8))
                output.write(bytes)
            } else {
                sendText(output, 404, "Not Found", "Sin subtítulo")
            }
            return
        }

        sendText(output, 404, "Not Found", "Ruta no encontrada: $path")
    }

    private fun handleVideoUpload(
        headers: Map<String, String>,
        input: InputStream,
        output: OutputStream
    ) {
        val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
        if (contentLength <= 0L) {
            sendJson(output, 400, JSONObject().put("error", "Content-Length inválido").toString())
            return
        }

        val rawFilename = decodeHeaderValue(headers["x-filename"] ?: "video.mp4")
        val rawTitle = decodeHeaderValue(headers["x-title"] ?: "")
        val category = headers["x-category"]?.lowercase(Locale.ROOT)?.let {
            if (it == VideoItem.CATEGORY_MOVIES) VideoItem.CATEGORY_MOVIES else VideoItem.CATEGORY_KIDS
        } ?: VideoItem.CATEGORY_KIDS

        val safeName = mediaManager.sanitizeFilename(rawFilename)
        val targetDir = mediaManager.directoryForCategory(category)
        var targetFile = File(targetDir, safeName)
        if (targetFile.exists()) {
            val base = targetFile.nameWithoutExtension
            val ext = targetFile.extension.ifBlank { "mp4" }
            targetFile = File(targetDir, "${base}_${System.currentTimeMillis()}.$ext")
        }

        val tempFile = File(targetDir, ".uploading_${System.currentTimeMillis()}_${targetFile.name}")
        try {
            FileOutputStream(tempFile).use { fos ->
                val buf = ByteArray(64 * 1024)
                var remaining = contentLength
                while (remaining > 0) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val n = input.read(buf, 0, toRead)
                    if (n < 0) break
                    fos.write(buf, 0, n)
                    remaining -= n
                }
                fos.flush()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            val item = mediaManager.registerFile(
                file = targetFile,
                category = category,
                customTitle = rawTitle.takeIf { it.isNotBlank() }
            )
            sendJson(output, 200, videoToJson(item).toString())
        } catch (e: Throwable) {
            tempFile.delete()
            sendJson(output, 500, JSONObject().put("error", "Error al guardar: ${e.message}").toString())
        }
    }

    private fun handleSubtitleUpload(
        videoId: Long,
        headers: Map<String, String>,
        input: InputStream,
        output: OutputStream
    ) {
        val video = mediaManager.db.getVideoById(videoId)
        if (video == null) {
            sendJson(output, 404, JSONObject().put("error", "Video no encontrado").toString())
            return
        }
        val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
        if (contentLength <= 0L || contentLength > 10 * 1024 * 1024) {
            sendJson(output, 400, JSONObject().put("error", "Tamaño de subtítulo inválido").toString())
            return
        }
        val rawName = decodeHeaderValue(headers["x-filename"] ?: "sub.srt")
        val ext = rawName.substringAfterLast('.', "srt").lowercase(Locale.ROOT)
        val videoFile = File(video.filePath)
        val subFile = File(videoFile.parentFile ?: mediaManager.kidsDir, "${videoFile.nameWithoutExtension}.$ext")

        FileOutputStream(subFile).use { fos ->
            val buf = ByteArray(16 * 1024)
            var remaining = contentLength
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n < 0) break
                fos.write(buf, 0, n)
                remaining -= n
            }
        }
        mediaManager.db.updateVideoMeta(videoId, subtitlePath = subFile.absolutePath)
        sendJson(output, 200, JSONObject().put("ok", true).put("subtitle", subFile.name).toString())
    }

    private fun serveFileWithRange(
        output: OutputStream,
        file: File,
        mimeType: String,
        rangeHeader: String?,
        headOnly: Boolean
    ) {
        val fileLen = file.length()
        var start = 0L
        var end = fileLen - 1
        var isPartial = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=")) {
            val rangeSpec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
            val dash = rangeSpec.indexOf('-')
            if (dash >= 0) {
                val sStr = rangeSpec.substring(0, dash).trim()
                val eStr = rangeSpec.substring(dash + 1).trim()
                if (sStr.isEmpty()) {
                    val suffix = eStr.toLongOrNull() ?: 0L
                    start = (fileLen - suffix).coerceAtLeast(0L)
                } else {
                    start = sStr.toLongOrNull() ?: 0L
                    if (eStr.isNotEmpty()) {
                        end = (eStr.toLongOrNull() ?: (fileLen - 1)).coerceAtMost(fileLen - 1)
                    }
                }
                isPartial = true
            }
        }

        if (start >= fileLen || start > end) {
            val hdr = "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                "Content-Range: bytes */$fileLen\r\n" +
                "Connection: close\r\n\r\n"
            output.write(hdr.toByteArray(StandardCharsets.UTF_8))
            return
        }

        val contentLen = end - start + 1
        val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
        val hdr = buildString {
            append("$statusLine\r\n")
            append("Content-Type: $mimeType\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $contentLen\r\n")
            if (isPartial) {
                append("Content-Range: bytes $start-$end/$fileLen\r\n")
            }
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(hdr.toByteArray(StandardCharsets.UTF_8))
        if (headOnly) return

        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            val buf = ByteArray(64 * 1024)
            var remaining = contentLen
            while (remaining > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n <= 0) break
                output.write(buf, 0, n)
                remaining -= n
            }
        }
    }

    private fun serveSmallFile(output: OutputStream, file: File, mimeType: String, cacheSeconds: Int = 0) {
        val bytes = file.readBytes()
        val hdr = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $mimeType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            if (cacheSeconds > 0) append("Cache-Control: public, max-age=$cacheSeconds\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(hdr.toByteArray(StandardCharsets.UTF_8))
        output.write(bytes)
    }

    private fun serveAsset(output: OutputStream, assetName: String, mimeType: String) {
        val bytes = context.assets.open(assetName).use { it.readBytes() }
        val hdr = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $mimeType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(hdr.toByteArray(StandardCharsets.UTF_8))
        output.write(bytes)
    }

    private fun sendJson(output: OutputStream, code: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        val statusText = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            else -> "Error"
        }
        val hdr = buildString {
            append("HTTP/1.1 $code $statusText\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Content-Type, X-Filename, X-Title, X-Category\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(hdr.toByteArray(StandardCharsets.UTF_8))
        output.write(bytes)
    }

    private fun sendText(output: OutputStream, code: Int, statusText: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val hdr = "HTTP/1.1 $code $statusText\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(hdr.toByteArray(StandardCharsets.UTF_8))
        output.write(bytes)
    }

    private fun sendEmpty(output: OutputStream, code: Int, statusText: String) {
        val hdr = "HTTP/1.1 $code $statusText\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Content-Type, X-Filename, X-Title, X-Category\r\n" +
            "Content-Length: 0\r\n" +
            "Connection: close\r\n\r\n"
        output.write(hdr.toByteArray(StandardCharsets.UTF_8))
    }

    private fun readLineCrLf(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString(StandardCharsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, StandardCharsets.UTF_8)
            }
            baos.write(b)
            prev = b
        }
    }

    private fun readBodyString(input: InputStream, headers: Map<String, String>): String {
        val len = headers["content-length"]?.toIntOrNull()?.coerceAtMost(2 * 1024 * 1024) ?: return ""
        if (len <= 0) return ""
        val buf = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = input.read(buf, read, len - read)
            if (n < 0) break
            read += n
        }
        return String(buf, 0, read, StandardCharsets.UTF_8)
    }

    private fun decodeHeaderValue(raw: String): String {
        return try {
            URLDecoder.decode(raw, "UTF-8")
        } catch (_: Throwable) {
            raw
        }
    }

    private fun parseQueryParam(query: String, key: String): String? {
        if (query.isBlank()) return null
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx > 0 && pair.substring(0, idx) == key) {
                return decodeHeaderValue(pair.substring(idx + 1))
            }
        }
        return null
    }

    private fun guessVideoMime(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            else -> "application/octet-stream"
        }
    }

    private fun videoToJson(v: VideoItem): JSONObject {
        return JSONObject().apply {
            put("id", v.id)
            put("title", v.title)
            put("category", v.category)
            put("durationMs", v.durationMs)
            put("positionMs", v.positionMs)
            put("sizeBytes", v.sizeBytes)
            put("hasThumb", v.thumbPath != null && File(v.thumbPath).exists())
            put("hasSubtitle", v.subtitlePath != null && File(v.subtitlePath).exists())
            put("addedAt", v.addedAt)
            put("lastPlayedAt", v.lastPlayedAt)
            put("mediaUrl", "/media/${v.id}")
            put("thumbUrl", "/thumb/${v.id}")
            put("subtitleUrl", "/subtitle/${v.id}")
        }
    }

    private fun youtubeToJson(y: YoutubeFavorite): JSONObject {
        return JSONObject().apply {
            put("id", y.id)
            put("title", y.title)
            put("url", y.url)
            put("audience", y.audience)
            put("kind", y.kind)
            put("emoji", y.emoji)
            put("accent", y.accent)
        }
    }

    private fun statusToJson(s: DeviceStatus): JSONObject {
        return JSONObject().apply {
            put("ipAddress", s.ipAddress)
            put("port", s.port)
            put("mdnsUrl", "http://${MdnsResponder.DEFAULT_HOSTNAME}:${s.port}/admin")
            put("adminUrl", "http://${s.ipAddress}:${s.port}/admin")
            put("carUrl", "http://127.0.0.1:${s.port}/")
            put("hasInternet", s.hasInternet)
            put("batteryPercent", s.batteryPercent)
            put("isCharging", s.isCharging)
            put("batteryTempC", s.batteryTempC)
            put("libraryBytes", s.libraryBytes)
            put("freeBytes", s.freeBytes)
            put("totalBytes", s.totalBytes)
            put("videoCount", s.videoCount)
            put("kidsCount", s.kidsCount)
            put("moviesCount", s.moviesCount)
            put("youtubeCount", s.youtubeCount)
        }
    }

    companion object {
        const val DEFAULT_PORT = 8080
        private const val TAG = "CarCinemaServer"
    }
}
