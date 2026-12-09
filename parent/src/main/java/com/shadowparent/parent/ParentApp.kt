package com.shadowparent.parent

import android.app.Application
import com.shadowparent.core.Repo
import com.shadowparent.core.UpdateManager

class ParentApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this, BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY)
        try { ApprovalWatch.schedule(this) } catch (e: Exception) { /* optional feature */ }
        UpdateManager.start(this, BuildConfig.GITHUB_REPO, BuildConfig.UPDATE_ASSET, BuildConfig.VERSION_CODE)
    }
}
