package com.tellybox.app

import android.app.Application
import com.tellybox.app.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class App : Application() {
    lateinit var repository: Repository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        repository = Repository(this)
        // Re-arm alarms for scheduled recordings and tidy up interrupted ones.
        CoroutineScope(Dispatchers.IO).launch { runCatching { repository.rescheduleRecordings() } }
    }

    companion object {
        lateinit var instance: App
            private set
        val repo: Repository get() = instance.repository
    }
}
