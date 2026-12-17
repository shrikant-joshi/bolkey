package me.itishri.bolkey

import android.app.Application

/** Starts the local crash log for every part of Bolkey (keyboard, Quick Note, spell checker, tile). */
class BolkeyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Health.installCrashLog(this)
    }
}
