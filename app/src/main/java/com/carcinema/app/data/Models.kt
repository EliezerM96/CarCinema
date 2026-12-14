package com.carcinema.app.data

data class VideoItem(
    val id: Long = 0,
    val title: String,
    val filePath: String,
    val subtitlePath: String? = null,
    val category: String = CATEGORY_KIDS, // "kids" or "movies"
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    val sizeBytes: Long = 0,
    val thumbPath: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val lastPlayedAt: Long = 0
) {
    companion object {
        const val CATEGORY_KIDS = "kids"
        const val CATEGORY_MOVIES = "movies"
    }
}

data class YoutubeFavorite(
    val id: Long = 0,
    val title: String,
    val url: String,
    val audience: String = "Niño", // "Niño" or "Míos"
    val kind: String = "Canal",    // "Canal", "Playlist", "Video"
    val emoji: String = "▶️",
    val accent: String = "#dc2626",
    val createdAt: Long = System.currentTimeMillis()
)

data class DeviceStatus(
    val ipAddress: String,
    val port: Int,
    val hasInternet: Boolean,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val batteryTempC: Double,
    val libraryBytes: Long,
    val freeBytes: Long,
    val totalBytes: Long,
    val videoCount: Int,
    val kidsCount: Int,
    val moviesCount: Int,
    val youtubeCount: Int
)
