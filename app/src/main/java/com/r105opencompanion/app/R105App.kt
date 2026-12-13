package com.r105opencompanion.app

import android.app.Application
import com.r105opencompanion.app.link.CameraController

class R105App : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        controller = CameraController(this)
    }

    companion object {
        lateinit var instance: R105App
            private set
        lateinit var controller: CameraController
            private set
    }
}
