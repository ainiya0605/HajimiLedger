package com.hajimiledger.app

import android.app.Application
import com.hajimiledger.app.di.AppContainer

class HajimiLedgerApp : Application() {

    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.initializeOnStartup()
    }
}
