package com.shadowparent.kid

import android.accessibilityservice.AccessibilityService
import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import com.shadowparent.core.LocaleHelper
import com.shadowparent.core.Policy
import com.shadowparent.core.Reason
import com.shadowparent.core.Schedule
import com.shadowparent.core.TrustedClock
import com.shadowparent.core.fmtClock

/** Needed so the app cannot be uninstalled while active (a parent must switch it off with the PIN first). */
class KidAdminReceiver : DeviceAdminReceiver()

/**
 * Decides whether the app in the foreground must be blocked.
 *
 * Always allowed: this app, home screen/launcher, phone/dialer, keyboard, system UI,
 *                 games that declare the earning-game action (so the child can earn time while locked).
 * Always blocked: Settings + package installer (so protection cannot be switched off) unless a parent session is active.
 * Everything else: blocked while locked, except the apps the parent put on the allowed list.
 */
object Guard {
    const val GAME_ACTION = "com.shadowparent.action.GAME"

    private val systemAllowed = setOf(
        "com.android.systemui", "android", "com.android.phone", "com.android.server.telecom",
        "com.android.incallui", "com.google.android.dialer", "com.android.dialer",
        "com.samsung.android.dialer", "com.samsung.android.incallui", "com.android.emergency"
    )
    private val protectedPkgs = setOf(
        "com.android.settings", "com.samsung.android.settings",
        "com.google.android.packageinstaller", "com.android.packageinstaller",
        "com.samsung.android.packageinstaller", "com.miui.packageinstaller"
    )

    private var cacheAt = 0L
    private var dynamicAllowed: Set<String> = emptySet()
    private var imes: Set<String> = emptySet()

    data class Block(
        val reason: Reason,
        val protectedApp: Boolean = false,
        val schedule: Schedule? = null,
        val untilMs: Long = 0L
    )

    private fun refresh(ctx: Context) {
        val t = SystemClock.elapsedRealtime()
        if (t - cacheAt < 60_000L && dynamicAllowed.isNotEmpty()) return
        val pm = ctx.packageManager
        val set = HashSet<String>()
        val inputs = HashSet<String>()
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .forEach { set.add(it.activityInfo.packageName) }
        pm.queryIntentActivities(Intent(Intent.ACTION_DIAL), 0)
            .forEach { set.add(it.activityInfo.packageName) }
        pm.queryIntentActivities(Intent(GAME_ACTION), 0)
            .forEach { set.add(it.activityInfo.packageName) }
        ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let { set.add(it) }
        ctx.getSystemService(InputMethodManager::class.java)?.enabledInputMethodList
            ?.forEach { inputs.add(it.packageName) }
        set.add(ctx.packageName)
        dynamicAllowed = set
        imes = inputs
        cacheAt = t
    }

    /** Keyboard / system UI windows must not count as "the app in front". */
    fun isTransient(ctx: Context, pkg: String): Boolean {
        if (pkg == "com.android.systemui" || pkg == "android") return true
        refresh(ctx)
        return pkg in imes
    }

    fun decide(ctx: Context, pkg: String): Block? {
        val prefs = KidApp.instance.prefs
        if (!prefs.paired) return null
        refresh(ctx)
        if (pkg == ctx.packageName || pkg in systemAllowed || pkg in dynamicAllowed) return null
        val now = TrustedClock.now()
        if (now < prefs.parentSessionUntil) return null
        if (pkg in protectedPkgs) return Block(Reason.PARENT_LOCK, protectedApp = true)
        val c = KidApp.child.value ?: return null
        val e = Policy.effective(c, now)
        if (!e.locked) return null
        if (pkg in c.allowedApps) return null
        return Block(e.reason, schedule = e.schedule, untilMs = e.untilMs)
    }

    fun message(ctx: Context, b: Block): String = when {
        b.protectedApp -> ctx.getString(R.string.block_protected)
        b.reason == Reason.PARENT_LOCK -> ctx.getString(R.string.block_parent_lock)
        b.reason == Reason.SCHEDULE ->
            ctx.getString(R.string.block_schedule, b.schedule?.label ?: "", fmtClock(b.untilMs))
        else -> ctx.getString(R.string.block_no_time)
    }
}

class GuardService : AccessibilityService() {

    companion object {
        @Volatile var running = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var currentPkg: String? = null
    private var banner: View? = null
    private val hideBanner = Runnable { removeBanner() }
    private val tick = object : Runnable {
        override fun run() {
            evaluate()
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
        KidApp.instance.startSync()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (Guard.isTransient(this, pkg)) return
        currentPkg = pkg
        evaluate()
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        running = false
        handler.removeCallbacks(tick)
        removeBanner()
        return super.onUnbind(intent)
    }

    /** Sends the child home and shows a short message at the top of the screen. */
    private fun evaluate() {
        val pkg = currentPkg ?: return
        val block = Guard.decide(this, pkg) ?: return
        performGlobalAction(GLOBAL_ACTION_HOME)
        showBanner(Guard.message(LocaleHelper.wrap(this), block))
    }

    private fun showBanner(text: String) {
        removeBanner()
        val tv = TextView(this)
        tv.text = text
        tv.setTextColor(Color.WHITE)
        tv.textSize = 16f
        tv.gravity = Gravity.CENTER
        tv.setPadding(40, 56, 40, 36)
        tv.setBackgroundColor(0xEE2B2358.toInt())
        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(tv, lp)
            banner = tv
            handler.postDelayed(hideBanner, 3500L)
        } catch (e: Exception) {
            banner = null
        }
    }

    private fun removeBanner() {
        handler.removeCallbacks(hideBanner)
        val b = banner ?: return
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(b)
        } catch (e: Exception) {
            // already gone
        }
        banner = null
    }
}
