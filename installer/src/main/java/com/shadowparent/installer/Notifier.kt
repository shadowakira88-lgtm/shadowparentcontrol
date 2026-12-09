package com.shadowparent.installer

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Tells the family when a new app appears in the list or an installed app has a newer version.
 * Runs in the background every few hours (WorkManager) and only notifies once per new version.
 */
object Notifier {
    private const val CHANNEL = "family_updates"
    private const val PREFS = "fi_prefs"
    private const val SEEN = "seen_pkgs"
    private const val NOTIFIED = "notified"

    fun createChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.channel_name), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun schedule(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(3, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("family_update_check", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Apps the family has already seen in the list: they are never announced as "new". */
    fun markSeen(ctx: Context, entries: List<AppEntry>) {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = (sp.getStringSet(SEEN, emptySet()) ?: emptySet()).toMutableSet()
        seen.addAll(entries.map { it.pkg })
        sp.edit().putStringSet(SEEN, seen).apply()
    }

    /** One background check. Returns false when the network failed, so WorkManager retries. */
    fun check(ctx: Context): Boolean {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val firstRun = !sp.contains(SEEN)
        val seen = (sp.getStringSet(SEEN, emptySet()) ?: emptySet()).toMutableSet()
        val notified = (sp.getStringSet(NOTIFIED, emptySet()) ?: emptySet()).toMutableSet()

        val entries = Catalog.load(ctx)
        val lines = ArrayList<String>()
        var anyOk = false
        for (e in entries) {
            val installed = Store.installedVersion(ctx, e.pkg)
            val tag = runCatching { Net.latestTag(e.repo) }.getOrNull()
            if (tag != null) anyOk = true
            val isNew = e.pkg !in seen && installed == null
            if (isNew && !firstRun) {
                lines.add(ctx.getString(R.string.notif_new, e.name))
            } else if (installed != null && tag != null && Versions.isNewer(tag, installed)) {
                val key = "${e.pkg}=$tag"
                if (key !in notified) {
                    lines.add(ctx.getString(R.string.notif_update, e.name, Versions.show(tag)))
                    notified.add(key)
                }
            }
            seen.add(e.pkg)
        }
        sp.edit().putStringSet(SEEN, seen).putStringSet(NOTIFIED, notified).apply()
        if (lines.isNotEmpty()) show(ctx, lines)
        return anyOk
    }

    private fun show(ctx: Context, lines: List<String>) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        createChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.notif_title))
            .setContentText(if (lines.size == 1) lines[0] else ctx.getString(R.string.notif_summary, lines.size))
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(1001, n)
        } catch (e: SecurityException) {
            // notifications switched off
        }
    }
}

class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = try {
        if (Notifier.check(applicationContext)) Result.success() else Result.retry()
    } catch (e: Exception) {
        Result.retry()
    }
}
