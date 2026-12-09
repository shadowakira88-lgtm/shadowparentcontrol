package com.shadowparent.parent

import android.app.Application
import com.shadowparent.core.Repo

class ParentApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this, BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY)
    }
}
