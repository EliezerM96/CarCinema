package com.carcinema.app

import android.app.Application
import com.carcinema.app.data.CinemaDatabase
import com.carcinema.app.data.MediaLibraryManager

class CarCinemaApp : Application() {
    lateinit var database: CinemaDatabase
        private set
    lateinit var mediaManager: MediaLibraryManager
        private set

    override fun onCreate() {
        super.onCreate()
        database = CinemaDatabase(this)
        mediaManager = MediaLibraryManager(this, database)
    }
}
