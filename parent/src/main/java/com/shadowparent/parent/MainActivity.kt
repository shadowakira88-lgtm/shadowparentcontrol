package com.shadowparent.parent

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.shadowparent.core.LocaleHelper
import com.shadowparent.core.Repo
import com.shadowparent.core.ui.ShadowTheme

class MainActivity : ComponentActivity() {
    private val vm: ParentVM by viewModels()
    private var leftAt = 0L

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ShadowTheme {
                ParentRoot(vm)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        Repo.foreground = false
        leftAt = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        Repo.foreground = true
        // Ask for the PIN again if the app was left for more than a minute.
        if (leftAt != 0L && SystemClock.elapsedRealtime() - leftAt > 60_000L) vm.unlocked = false
    }
}
