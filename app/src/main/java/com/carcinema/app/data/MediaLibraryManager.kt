package com.carcinema.app.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

class MediaLibraryManager(
    private val context: Context,
    val db: CinemaDatabase
) {
    private val appMediaRoot: File by lazy {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
        File(base, "CarCinema").apply { mkdirs() }
    }

    val kidsDir: File get() = File(appMediaRoot, "kids").apply { mkdirs() }
    val moviesDir: File get() = File(appMediaRoot, "movies").apply { mkdirs() }
    val thumbsDir: File get() = File(context.filesDir, "thumbs").apply { mkdirs() }

    private val videoExtensions = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi")

    fun directoryForCategory(category: String): File {
        return if (category == VideoItem.CATEGORY_MOVIES) moviesDir else kidsDir
    }

    fun sanitizeFilename(raw: String): String {
        val clean = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^a-zA-Z0-9._\\- ()áéíóúÁÉÍÓÚñÑ]"), "_")
            .trim()
        return clean.ifBlank { "video_${System.currentTimeMillis()}.mp4" }
    }

    fun prettyTitleFromFilename(fileName: String): String {
        return fileName.substringBeforeLast('.')
            .replace('_', ' ')
            .replace('.', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { "Video sin título" }
    }

    fun registerFile(
        file: File,
        category: String,
        customTitle: String? = null,
        subtitleFile: File? = null
    ): VideoItem {
        val existing = db.getVideoByPath(file.absolutePath)
        val title = customTitle?.takeIf { it.isNotBlank() }
            ?: existing?.title
            ?: prettyTitleFromFilename(file.name)

        val resolvedSub = subtitleFile?.takeIf { it.exists() }?.absolutePath
            ?: findMatchingSubtitle(file)?.absolutePath
            ?: existing?.subtitlePath

        val durationMs = extractDurationMs(file).takeIf { it > 0 } ?: (existing?.durationMs ?: 0L)
        val thumbPath = existing?.thumbPath?.takeIf { File(it).exists() }
            ?: generateThumbnail(file, durationMs)

        val item = VideoItem(
            id = existing?.id ?: 0,
            title = title,
            filePath = file.absolutePath,
            subtitlePath = resolvedSub,
            category = if (category == VideoItem.CATEGORY_MOVIES) VideoItem.CATEGORY_MOVIES else VideoItem.CATEGORY_KIDS,
            durationMs = durationMs,
            positionMs = existing?.positionMs ?: 0L,
            sizeBytes = file.length(),
            thumbPath = thumbPath,
            addedAt = existing?.addedAt ?: System.currentTimeMillis(),
            lastPlayedAt = existing?.lastPlayedAt ?: 0L
        )
        val id = db.insertVideo(item)
        return item.copy(id = id)
    }

    fun scanAllFolders(): Int {
        // 1. Remove DB entries whose file no longer exists
        for (v in db.getAllVideos()) {
            if (!File(v.filePath).exists()) {
                v.thumbPath?.let { File(it).delete() }
                db.deleteVideo(v.id)
            }
        }

        // 2. Scan internal app folders + optional public /Movies/CarCinema folders
        val publicRoot = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
            "CarCinema"
        )
        val scanTargets = listOf(
            kidsDir to VideoItem.CATEGORY_KIDS,
            moviesDir to VideoItem.CATEGORY_MOVIES,
            File(publicRoot, "Nino") to VideoItem.CATEGORY_KIDS,
            File(publicRoot, "Kids") to VideoItem.CATEGORY_KIDS,
            File(publicRoot, "Peliculas") to VideoItem.CATEGORY_MOVIES,
            File(publicRoot, "Movies") to VideoItem.CATEGORY_MOVIES
        )

        var addedOrUpdated = 0
        for ((dir, cat) in scanTargets) {
            if (!dir.exists() || !dir.isDirectory) continue
            val files = dir.listFiles() ?: continue
            for (f in files) {
                if (!f.isFile) continue
                val ext = f.extension.lowercase(Locale.ROOT)
                if (ext !in videoExtensions) continue
                if (db.getVideoByPath(f.absolutePath) == null) {
                    registerFile(f, cat)
                    addedOrUpdated++
                }
            }
        }
        return addedOrUpdated
    }

    fun deleteVideoAndFiles(id: Long): Boolean {
        val video = db.getVideoById(id) ?: return false
        val file = File(video.filePath)
        // Only delete physical media file if it lives inside our app-managed folder
        if (file.absolutePath.startsWith(appMediaRoot.absolutePath)) {
            file.delete()
        }
        video.subtitlePath?.let { sub ->
            val sf = File(sub)
            if (sf.absolutePath.startsWith(appMediaRoot.absolutePath)) sf.delete()
        }
        video.thumbPath?.let { File(it).delete() }
        return db.deleteVideo(id)
    }

    fun findMatchingSubtitle(videoFile: File): File? {
        val base = videoFile.nameWithoutExtension
        val parent = videoFile.parentFile ?: return null
        val candidates = listOf("$base.vtt", "$base.srt", "$base.es.srt", "$base.es.vtt")
        for (name in candidates) {
            val f = File(parent, name)
            if (f.exists() && f.isFile) return f
        }
        return null
    }

    fun convertSrtToVtt(srtText: String): String {
        val trimmed = srtText.trimStart('\uFEFF').trim()
        if (trimmed.startsWith("WEBVTT")) return trimmed
        val normalized = trimmed.replace("\r\n", "\n").replace("\r", "\n")
        val converted = normalized.replace(
            Regex("(\\d{2}:\\d{2}:\\d{2}),(\\d{3})\\s*-->\\s*(\\d{2}:\\d{2}:\\d{2}),(\\d{3})"),
            "$1.$2 --> $3.$4"
        )
        return "WEBVTT\n\n$converted\n"
    }

    private fun extractDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
    }

    private fun generateThumbnail(file: File, durationMs: Long): String? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val targetUs = when {
                durationMs > 10_000L -> (durationMs * 150L) // ~15% into video (in microseconds)
                durationMs > 2_000L -> (durationMs * 500L)
                else -> 1_000_000L
            }
            val rawBitmap = retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null

            val maxWidth = 640
            val scaled = if (rawBitmap.width > maxWidth) {
                val h = (rawBitmap.height * maxWidth.toFloat() / rawBitmap.width).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(rawBitmap, maxWidth, h, true).also {
                    if (it != rawBitmap) rawBitmap.recycle()
                }
            } else {
                rawBitmap
            }

            val thumbFile = File(thumbsDir, "thumb_${file.absolutePath.hashCode()}.jpg")
            FileOutputStream(thumbFile).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            scaled.recycle()
            thumbFile.absolutePath
        } catch (_: Throwable) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
    }

    fun getDeviceStatus(port: Int): DeviceStatus {
        val videos = db.getAllVideos()
        val libraryBytes = videos.sumOf { it.sizeBytes }
        val kidsCount = videos.count { it.category == VideoItem.CATEGORY_KIDS }
        val moviesCount = videos.count { it.category == VideoItem.CATEGORY_MOVIES }
        val ytCount = db.getAllYoutubeFavorites().size

        val stat = StatFs(appMediaRoot.absolutePath)
        val freeBytes = stat.availableBytes
        val totalBytes = stat.totalBytes

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenths / 10.0

        return DeviceStatus(
            ipAddress = getLocalIpAddress(),
            port = port,
            hasInternet = hasValidatedInternet(),
            batteryPercent = batteryPct,
            isCharging = isCharging,
            batteryTempC = tempC,
            libraryBytes = libraryBytes,
            freeBytes = freeBytes,
            totalBytes = totalBytes,
            videoCount = videos.size,
            kidsCount = kidsCount,
            moviesCount = moviesCount,
            youtubeCount = ytCount
        )
    }

    fun getLocalIpAddress(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            var fallback: String? = null
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                val addrs = ni.inetAddresses
                for (addr in addrs) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ni.name.startsWith("wlan") || ni.name.startsWith("ap")) {
                            return ip
                        }
                        if (fallback == null) fallback = ip
                    }
                }
            }
            fallback ?: "127.0.0.1"
        } catch (_: Throwable) {
            "127.0.0.1"
        }
    }

    fun hasValidatedInternet(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Throwable) {
            false
        }
    }
}
