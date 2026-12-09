package com.shadowparent.parent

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
import com.shadowparent.core.Repo
import java.util.concurrent.TimeUnit

/** Tells the parent (even when the app is closed) that a kid phone installed an app that needs approval. */
object ApprovalWatch {
    private const val CHANNEL = "approvals"

    fun schedule(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.watch_channel), NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val req = PeriodicWorkRequestBuilder<ApprovalWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("approval_watch", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    suspend fun check(ctx: Context) {
        if (Repo.foreground) return
        val uid = Repo.uid ?: return
        val fid = Repo.findFamilyId(uid) ?: return
        val pending = Repo.pendingRequests(fid)
        val sp = ctx.getSharedPreferences("approval_watch", Context.MODE_PRIVATE)
        val told = (sp.getStringSet("told", emptySet()) ?: emptySet()).toMutableSet()
        val fresh = pending.filter { it.id !in told }
        // keep only ids that are still pending so the set does not grow forever
        sp.edit().putStringSet("told", (told.filter { id -> pending.any { it.id == id } } + fresh.map { it.id }).toSet()).apply()
        if (fresh.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val names = fresh.joinToString(", ") { it.label.ifBlank { it.pkg } }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(ctx.getString(R.string.watch_title))
            .setContentText(ctx.getString(R.string.watch_text, fresh.size, names))
            .setStyle(NotificationCompat.BigTextStyle().bigText(ctx.getString(R.string.watch_text, fresh.size, names)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(2001, n) } catch (e: SecurityException) { /* off */ }
    }
}

class ApprovalWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result = try {
        ApprovalWatch.check(applicationContext)
        Result.success()
    } catch (e: Exception) {
        Result.retry()
    }
}
