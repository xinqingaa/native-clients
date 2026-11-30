package dev.nativeclients.harbor

import android.app.Application

class HarborApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        val tracker = StartupTracker()
        tracker.markAppCreate()
        container = AppContainer(this, tracker)
    }
}
