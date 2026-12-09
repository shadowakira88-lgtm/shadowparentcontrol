package com.shadowparent.installer

import android.app.Application

class FamilyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Notifier.createChannel(this)
        Notifier.schedule(this)
    }
}
