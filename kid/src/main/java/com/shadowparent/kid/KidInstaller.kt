package com.shadowparent.kid

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.shadowparent.core.TrustedClock
import com.shadowparent.core.UpState
import com.shadowparent.core.UpdateManager
import java.io.File

/**
 * Remote update: the parent asks (Family Installer), this phone downloads the newest Shadow Kid and hands it to the
 * system installer. Android may still show one "Update" screen on this phone; it is allowed through for a few minutes.
 */
object KidInstaller {
    const val ACTION = "com.shadowparent.kid.INSTALL_RESULT"

    suspend fun updateNow(ctx: Context) {
        UpdateManager.run(ctx, BuildConfig.GITHUB_REPO, BuildConfig.UPDATE_ASSET, BuildConfig.VERSION_CODE)
        val st = UpdateManager.state.value
        if (st is UpState.Ready) {
            KidApp.instance.prefs.installWindowUntil = TrustedClock.now() + 5 * 60_000L
            try { install(ctx, st.file) } catch (e: Exception) { /* the Parent corner still has the manual button */ }
        }
    }

    private fun install(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("app.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(ctx, KidInstallReceiver::class.java).setAction(ACTION)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(ctx, id, intent, flags).intentSender)
        }
    }
}

@Suppress("DEPRECATION")
private fun confirmIntent(intent: Intent): Intent? =
    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
    else intent.getParcelableExtra(Intent.EXTRA_INTENT)

class KidInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1) != PackageInstaller.STATUS_PENDING_USER_ACTION) return
        val confirm = confirmIntent(intent) ?: return
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(confirm) } catch (e: Exception) { /* background start refused: the notification below opens it */ }
        // fallback that always works when notifications are allowed
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel("kid_update", context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_HIGH)
                )
            }
            val pending = PendingIntent.getActivity(context, 1, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(context, "kid_update")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(context.getString(R.string.update_notif_title))
                .setContentText(context.getString(R.string.update_notif_text))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(3001, n)
        } catch (e: Exception) { /* notifications off */ }
    }
}
