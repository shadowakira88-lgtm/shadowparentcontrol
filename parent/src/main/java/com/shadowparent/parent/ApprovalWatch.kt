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
        val sp = ctx.getSharedPreferences("approval_watch", Context.MODE_PRIVATE)

        val pending = Repo.pendingRequests(fid)
        val fresh = unseen(sp, "told", pending.map { it.id })
        if (fresh.isNotEmpty()) {
            val names = pending.filter { it.id in fresh }.joinToString(", ") { it.label.ifBlank { it.pkg } }
            notify(
                ctx, 2001, ctx.getString(R.string.watch_title),
                ctx.getString(R.string.watch_text, fresh.size, names)
            )
        }

        val done = Repo.activeTasks(fid).filter { it.status == "done" }
        val freshTasks = unseen(sp, "told_tasks", done.map { it.id })
        if (freshTasks.isNotEmpty()) {
            val names = done.filter { it.id in freshTasks }.joinToString(", ") { it.title }
            notify(ctx, 2002, ctx.getString(R.string.watch_task_title), ctx.getString(R.string.watch_task_text, names))
        }
    }

    /** Ids not told before. The stored set keeps only ids that are still current, so it never grows forever. */
    private fun unseen(sp: android.content.SharedPreferences, key: String, current: List<String>): Set<String> {
        val told = sp.getStringSet(key, emptySet()) ?: emptySet()
        val fresh = current.filter { it !in told }.toSet()
        sp.edit().putStringSet(key, (told.filter { it in current } + fresh).toSet()).apply()
        return fresh
    }

    private fun notify(ctx: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (e: SecurityException) { /* off */ }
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
