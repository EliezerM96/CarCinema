package com.carcinema.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class CinemaDatabase(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE videos (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                file_path TEXT NOT NULL UNIQUE,
                subtitle_path TEXT,
                category TEXT NOT NULL DEFAULT 'kids',
                duration_ms INTEGER NOT NULL DEFAULT 0,
                position_ms INTEGER NOT NULL DEFAULT 0,
                size_bytes INTEGER NOT NULL DEFAULT 0,
                thumb_path TEXT,
                added_at INTEGER NOT NULL DEFAULT 0,
                last_played_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE youtube_favorites (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                url TEXT NOT NULL,
                audience TEXT NOT NULL DEFAULT 'Niño',
                kind TEXT NOT NULL DEFAULT 'Canal',
                emoji TEXT NOT NULL DEFAULT '▶️',
                accent TEXT NOT NULL DEFAULT '#dc2626',
                created_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        seedDefaultYoutubeFavorites(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future schema migrations go here
    }

    private fun seedDefaultYoutubeFavorites(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        val defaults = listOf(
            YoutubeFavorite(
                title = "Bluey Español",
                url = "https://m.youtube.com/@BlueyEspanol",
                audience = "Niño",
                kind = "Canal",
                emoji = "🐶",
                accent = "#0284c7",
                createdAt = now
            ),
            YoutubeFavorite(
                title = "El Reino Infantil",
                url = "https://m.youtube.com/@ElReinoInfantil",
                audience = "Niño",
                kind = "Canal",
                emoji = "🎵",
                accent = "#059669",
                createdAt = now + 1
            ),
            YoutubeFavorite(
                title = "Plim Plim Oficial",
                url = "https://m.youtube.com/@ElPayasoPlimPlim",
                audience = "Niño",
                kind = "Canal",
                emoji = "🎈",
                accent = "#d97706",
                createdAt = now + 2
            ),
            YoutubeFavorite(
                title = "YouTube Música y Tech",
                url = "https://m.youtube.com/results?search_query=rese%C3%B1as+tecnologia+espa%C3%B1ol",
                audience = "Míos",
                kind = "Playlist",
                emoji = "📱",
                accent = "#7c3aed",
                createdAt = now + 3
            )
        )
        for (fav in defaults) {
            val cv = ContentValues().apply {
                put("title", fav.title)
                put("url", fav.url)
                put("audience", fav.audience)
                put("kind", fav.kind)
                put("emoji", fav.emoji)
                put("accent", fav.accent)
                put("created_at", fav.createdAt)
            }
            db.insert("youtube_favorites", null, cv)
        }
    }

    @Synchronized
    fun getAllVideos(category: String? = null): List<VideoItem> {
        val list = mutableListOf<VideoItem>()
        val db = readableDatabase
        val cursor: Cursor = if (category.isNullOrBlank()) {
            db.query("videos", null, null, null, null, null, "last_played_at DESC, added_at DESC")
        } else {
            db.query(
                "videos",
                null,
                "category = ?",
                arrayOf(category),
                null,
                null,
                "last_played_at DESC, added_at DESC"
            )
        }
        cursor.use { c ->
            while (c.moveToNext()) {
                list.add(cursorToVideo(c))
            }
        }
        return list
    }

    @Synchronized
    fun getVideoById(id: Long): VideoItem? {
        readableDatabase.query(
            "videos",
            null,
            "id = ?",
            arrayOf(id.toString()),
            null,
            null,
            null
        ).use { c ->
            return if (c.moveToFirst()) cursorToVideo(c) else null
        }
    }

    @Synchronized
    fun getVideoByPath(filePath: String): VideoItem? {
        readableDatabase.query(
            "videos",
            null,
            "file_path = ?",
            arrayOf(filePath),
            null,
            null,
            null
        ).use { c ->
            return if (c.moveToFirst()) cursorToVideo(c) else null
        }
    }

    @Synchronized
    fun insertVideo(video: VideoItem): Long {
        val cv = ContentValues().apply {
            put("title", video.title)
            put("file_path", video.filePath)
            put("subtitle_path", video.subtitlePath)
            put("category", video.category)
            put("duration_ms", video.durationMs)
            put("position_ms", video.positionMs)
            put("size_bytes", video.sizeBytes)
            put("thumb_path", video.thumbPath)
            put("added_at", video.addedAt)
            put("last_played_at", video.lastPlayedAt)
        }
        return writableDatabase.insertWithOnConflict(
            "videos",
            null,
            cv,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    @Synchronized
    fun updateProgress(id: Long, positionMs: Long, durationMs: Long? = null): Boolean {
        val cv = ContentValues().apply {
            put("position_ms", positionMs.coerceAtLeast(0L))
            put("last_played_at", System.currentTimeMillis())
            if (durationMs != null && durationMs > 0L) {
                put("duration_ms", durationMs)
            }
        }
        return writableDatabase.update("videos", cv, "id = ?", arrayOf(id.toString())) > 0
    }

    @Synchronized
    fun updateVideoMeta(
        id: Long,
        title: String? = null,
        category: String? = null,
        subtitlePath: String? = null,
        resetProgress: Boolean = false
    ): Boolean {
        val cv = ContentValues()
        if (!title.isNullOrBlank()) cv.put("title", title.trim())
        if (category == VideoItem.CATEGORY_KIDS || category == VideoItem.CATEGORY_MOVIES) {
            cv.put("category", category)
        }
        if (subtitlePath != null) cv.put("subtitle_path", subtitlePath)
        if (resetProgress) {
            cv.put("position_ms", 0L)
            cv.put("last_played_at", 0L)
        }
        if (cv.size() == 0) return false
        return writableDatabase.update("videos", cv, "id = ?", arrayOf(id.toString())) > 0
    }

    @Synchronized
    fun deleteVideo(id: Long): Boolean {
        return writableDatabase.delete("videos", "id = ?", arrayOf(id.toString())) > 0
    }

    @Synchronized
    fun getAllYoutubeFavorites(): List<YoutubeFavorite> {
        val list = mutableListOf<YoutubeFavorite>()
        readableDatabase.query(
            "youtube_favorites",
            null,
            null,
            null,
            null,
            null,
            "created_at DESC"
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    YoutubeFavorite(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        url = c.getString(c.getColumnIndexOrThrow("url")),
                        audience = c.getString(c.getColumnIndexOrThrow("audience")),
                        kind = c.getString(c.getColumnIndexOrThrow("kind")),
                        emoji = c.getString(c.getColumnIndexOrThrow("emoji")),
                        accent = c.getString(c.getColumnIndexOrThrow("accent")),
                        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"))
                    )
                )
            }
        }
        return list
    }

    @Synchronized
    fun insertYoutubeFavorite(fav: YoutubeFavorite): Long {
        val cv = ContentValues().apply {
            put("title", fav.title.trim())
            put("url", fav.url.trim())
            put("audience", fav.audience)
            put("kind", fav.kind)
            put("emoji", fav.emoji)
            put("accent", fav.accent)
            put("created_at", fav.createdAt)
        }
        return writableDatabase.insert("youtube_favorites", null, cv)
    }

    @Synchronized
    fun deleteYoutubeFavorite(id: Long): Boolean {
        return writableDatabase.delete("youtube_favorites", "id = ?", arrayOf(id.toString())) > 0
    }

    private fun cursorToVideo(c: Cursor): VideoItem {
        return VideoItem(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            title = c.getString(c.getColumnIndexOrThrow("title")),
            filePath = c.getString(c.getColumnIndexOrThrow("file_path")),
            subtitlePath = c.getString(c.getColumnIndexOrThrow("subtitle_path")),
            category = c.getString(c.getColumnIndexOrThrow("category")),
            durationMs = c.getLong(c.getColumnIndexOrThrow("duration_ms")),
            positionMs = c.getLong(c.getColumnIndexOrThrow("position_ms")),
            sizeBytes = c.getLong(c.getColumnIndexOrThrow("size_bytes")),
            thumbPath = c.getString(c.getColumnIndexOrThrow("thumb_path")),
            addedAt = c.getLong(c.getColumnIndexOrThrow("added_at")),
            lastPlayedAt = c.getLong(c.getColumnIndexOrThrow("last_played_at"))
        )
    }

    companion object {
        private const val DB_NAME = "carcinema.db"
        private const val DB_VERSION = 1
    }
}
