package com.tk.network.sample

import android.app.Application

class SampleApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startAuth(this)
    }
}
