package se.sonosdisplay

import android.app.Application

/** The app process: sets up what every screen and server shares, before any of them starts. */
class SonosDisplayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ExtraRoots.install(this)
    }
}
