package com.shadowparent.installer

import android.app.Application
import com.shadowparent.core.Repo

class FamilyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Repo.init(this, BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY)
        Notifier.createChannel(this)
        Notifier.schedule(this)
    }
}
