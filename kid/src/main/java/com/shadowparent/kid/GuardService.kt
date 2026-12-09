package com.shadowparent.kid

import android.accessibilityservice.AccessibilityService
import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
    private val installerPkgs = setOf(
        "com.google.android.packageinstaller", "com.android.packageinstaller",
        "com.samsung.android.packageinstaller", "com.miui.packageinstaller"
    )
    private val protectedPkgs = installerPkgs + setOf("com.android.settings", "com.samsung.android.settings")

    /** "Lock all apps": apps the parent PIN opened for a while (package -> until). */
    private val appUnlocks = HashMap<String, Long>()

    fun unlockApp(pkg: String, minutes: Int) {
        appUnlocks[pkg] = TrustedClock.now() + minutes * 60_000L
    }

    private var cacheAt = 0L
    private var dynamicAllowed: Set<String> = emptySet()
    private var imes: Set<String> = emptySet()
    private var callPkgs: Set<String> = emptySet()

    /** "Lock phone" (parent pressed Lock) covers the whole phone, even our own app, except the dialer and emergency calls. */
    fun hardLocked(): Boolean {
        val prefs = KidApp.instance.prefs
        if (!prefs.paired) return false
        val now = TrustedClock.now()
        if (now < prefs.parentSessionUntil) return false
        val c = KidApp.child.value ?: return false
        return Policy.effective(c, now).reason == Reason.PARENT_LOCK
    }

    fun isCallPkg(ctx: Context, pkg: String): Boolean {
        refresh(ctx)
        return pkg in systemAllowed || pkg in callPkgs
    }

    data class Block(
        val reason: Reason,
        val protectedApp: Boolean = false,
        val schedule: Schedule? = null,
        val untilMs: Long = 0L,
        val gateStatus: String = ""
    )

    private fun refresh(ctx: Context) {
        val t = SystemClock.elapsedRealtime()
        if (t - cacheAt < 60_000L && dynamicAllowed.isNotEmpty()) return
        val pm = ctx.packageManager
        val set = HashSet<String>()
        val inputs = HashSet<String>()
        val calls = HashSet<String>()
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .forEach { set.add(it.activityInfo.packageName) }
        pm.queryIntentActivities(Intent(GAME_ACTION), 0)
            .forEach { set.add(it.activityInfo.packageName) }
        ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let { set.add(it); calls.add(it) }
        // only the phone's default dialer, not every app that can handle a phone number
        pm.resolveActivity(Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:112")), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName?.takeIf { it != "android" }?.let { set.add(it); calls.add(it) }
        ctx.getSystemService(InputMethodManager::class.java)?.enabledInputMethodList
            ?.forEach { inputs.add(it.packageName) }
        set.add(ctx.packageName)
        dynamicAllowed = set
        callPkgs = calls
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
        if (pkg in installerPkgs && now < prefs.installWindowUntil) return null
        if (pkg in protectedPkgs) return Block(Reason.PARENT_LOCK, protectedApp = true)
        // an app installed after watching started waits for approval, whatever the lock state is
        AppGate.ensure(ctx, pkg)
        AppGate.statusOf(pkg)?.let { if (it != AppGate.APPROVED) return Block(Reason.NEW_APP, gateStatus = it) }
        val c = KidApp.child.value ?: return null
        val e = Policy.effective(c, now)
        if (!e.locked) return null
        if (pkg in c.allowedApps) return null
        if (e.reason == Reason.APP_LOCK && now < (appUnlocks[pkg] ?: 0L)) return null
        return Block(e.reason, schedule = e.schedule, untilMs = e.untilMs)
    }

    fun message(ctx: Context, b: Block): String = when {
        b.protectedApp -> ctx.getString(R.string.block_protected)
        b.reason == Reason.PARENT_LOCK -> ctx.getString(R.string.block_parent_lock)
        b.reason == Reason.NEW_APP -> ctx.getString(R.string.block_new_app)
        b.reason == Reason.APP_LOCK -> ctx.getString(R.string.block_app_lock)
        b.reason == Reason.TASK -> ctx.getString(R.string.block_task)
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
        hideLock()
        handler.removeCallbacks(tick)
        removeBanner()
        return super.onUnbind(intent)
    }

    /** Sends the child home with a short message, or covers the app with the PIN screen (lock all apps / new app). */
    private fun evaluate() {
        val ctx = LocaleHelper.wrap(this)
        if (Guard.hardLocked()) {
            val p = currentPkg
            if (p != null && Guard.isCallPkg(this, p)) hideLock() else showLock(ctx, LockMode.PHONE, null)
            return
        }
        val pkg = currentPkg
        if (pkg == null) {
            hideLock()
            return
        }
        val block = Guard.decide(this, pkg)
        if (block == null) {
            hideLock()
            return
        }
        if (!block.protectedApp && (block.reason == Reason.APP_LOCK || block.reason == Reason.NEW_APP)) {
            showLock(ctx, if (block.reason == Reason.APP_LOCK) LockMode.APP else LockMode.NEW_APP, pkg, block.gateStatus)
            return
        }
        hideLock()
        performGlobalAction(GLOBAL_ACTION_HOME)
        showBanner(Guard.message(ctx, block))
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

    // ---------------------------------------------------------------- full "lock phone" screen with parent PIN

    private enum class LockMode { PHONE, APP, NEW_APP }

    private var lockMode = LockMode.PHONE
    private var lockPkg: String? = null
    private var lockView: View? = null
    private var pinText: TextView? = null
    private var pinMsg: TextView? = null
    private var typed = StringBuilder()
    private var wrongCount = 0
    private var coolUntil = 0L

    private fun appLabel(pkg: String?): String {
        if (pkg == null) return ""
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            AppGate.labelOf(pkg) ?: pkg
        }
    }

    private fun showLock(ctx: Context, mode: LockMode, pkg: String?, gateStatus: String = "") {
        if (lockView != null) {
            if (lockMode == mode && lockPkg == pkg) return
            hideLock()
        }
        lockMode = mode
        lockPkg = pkg
        removeBanner()
        typed = StringBuilder()
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val root = android.widget.LinearLayout(this)
        root.orientation = android.widget.LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER
        root.setBackgroundColor(0xFF2B2358.toInt())
        root.setPadding(px(24), px(32), px(24), px(24))

        fun label(text: String, size: Float, bold: Boolean = false): TextView {
            val t = TextView(this)
            t.text = text
            t.setTextColor(Color.WHITE)
            t.textSize = size
            t.gravity = Gravity.CENTER
            if (bold) t.setTypeface(t.typeface, android.graphics.Typeface.BOLD)
            return t
        }
        root.addView(label("🔒", 44f))
        val title = when (mode) {
            LockMode.PHONE -> ctx.getString(R.string.lock_screen_title)
            LockMode.APP -> ctx.getString(R.string.lock_app_title)
            LockMode.NEW_APP -> ctx.getString(R.string.lock_new_title)
        }
        val hint = when (mode) {
            LockMode.PHONE -> ctx.getString(R.string.lock_screen_hint)
            LockMode.APP -> ctx.getString(R.string.lock_app_hint)
            LockMode.NEW_APP ->
                if (gateStatus == AppGate.REJECTED) ctx.getString(R.string.lock_new_rejected) else ctx.getString(R.string.lock_new_hint)
        }
        root.addView(label(title, 22f, true))
        if (mode != LockMode.PHONE) root.addView(label(appLabel(pkg), 18f))
        root.addView(label(hint, 14f).also { it.setPadding(0, px(6), 0, px(14)) })
        val dots = label("", 28f)
        dots.minHeight = px(40)
        pinText = dots
        root.addView(dots)
        val msg = label("", 14f)
        msg.setTextColor(0xFFFFB4B4.toInt())
        msg.minHeight = px(24)
        pinMsg = msg
        root.addView(msg)

        fun key(text: String, onClick: () -> Unit): android.widget.Button {
            val b = android.widget.Button(this)
            b.text = text
            b.textSize = 22f
            b.setTextColor(Color.WHITE)
            b.setBackgroundColor(0x33FFFFFF)
            b.setOnClickListener { onClick() }
            val lp = android.widget.LinearLayout.LayoutParams(0, px(58), 1f)
            lp.setMargins(px(5), px(5), px(5), px(5))
            b.layoutParams = lp
            return b
        }
        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "OK"))
        for (r in rows) {
            val row = android.widget.LinearLayout(this)
            row.orientation = android.widget.LinearLayout.HORIZONTAL
            for (k in r) {
                row.addView(key(k) {
                    when (k) {
                        "⌫" -> if (typed.isNotEmpty()) typed.deleteCharAt(typed.length - 1)
                        "OK" -> submitPin(ctx)
                        else -> if (typed.length < 8) typed.append(k)
                    }
                    pinText?.text = "●".repeat(typed.length).chunked(1).joinToString(" ")
                })
            }
            root.addView(row, android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val call = android.widget.Button(this)
        call.text = if (mode == LockMode.PHONE) "📞 " + ctx.getString(R.string.lock_call) else "🏠 " + ctx.getString(R.string.lock_home)
        call.setTextColor(Color.WHITE)
        call.setBackgroundColor(0x33FFFFFF)
        call.setOnClickListener {
            if (mode == LockMode.PHONE) {
                try {
                    startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) { /* no dialer */ }
            } else {
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
        }
        val clp = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52))
        clp.topMargin = px(14)
        root.addView(call, clp)

        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE
        )
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(root, lp)
            lockView = root
        } catch (e: Exception) {
            lockView = null
        }
    }

    private fun submitPin(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now < coolUntil) {
            pinMsg?.text = ctx.getString(R.string.lock_wait, ((coolUntil - now) / 1000L).toInt() + 1)
            return
        }
        val c = KidApp.child.value
        val ok = c != null && typed.isNotEmpty() && com.shadowparent.core.Pin.verify(typed.toString(), c.pinSalt, c.pinHash)
        if (ok) {
            wrongCount = 0
            val pkg = lockPkg
            when (lockMode) {
                LockMode.PHONE -> KidApp.instance.prefs.parentSessionUntil = TrustedClock.now() + 15 * 60_000L
                LockMode.APP -> if (pkg != null) Guard.unlockApp(pkg, 15)
                LockMode.NEW_APP -> if (pkg != null) {
                    AppGate.approveByPin(pkg)
                    KidApp.instance.kickSync()
                }
            }
            hideLock()
            return
        }
        typed = StringBuilder()
        pinText?.text = ""
        wrongCount++
        if (wrongCount >= 5) {
            wrongCount = 0
            coolUntil = now + 30_000L
            pinMsg?.text = ctx.getString(R.string.lock_wait, 30)
        } else {
            pinMsg?.text = ctx.getString(R.string.pin_wrong)
        }
    }

    private fun hideLock() {
        val v = lockView ?: return
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v)
        } catch (e: Exception) {
            // already gone
        }
        lockView = null
        lockPkg = null
        pinText = null
        pinMsg = null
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
