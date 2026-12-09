package com.shadowparent.kid

import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.shadowparent.core.AppInfo
import com.shadowparent.core.Child
import com.shadowparent.core.Command
import com.shadowparent.core.PairResult
import com.shadowparent.core.Repo
import com.shadowparent.core.TrustedClock
import com.shadowparent.core.UpdateManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Tiny wrapper around SharedPreferences for the pairing + the "parent session" (temporary full unlock via PIN). */
class KidPrefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("kid_prefs", Context.MODE_PRIVATE)

    var familyId: String?
        get() = sp.getString("fid", null)
        set(v) { sp.edit().putString("fid", v).apply() }

    var childId: String?
        get() = sp.getString("cid", null)
        set(v) { sp.edit().putString("cid", v).apply() }

    val paired: Boolean get() = !familyId.isNullOrEmpty() && !childId.isNullOrEmpty()

    /** While TrustedClock.now() < this, nothing is blocked (a parent entered the PIN on this phone). */
    var parentSessionUntil: Long
        get() = sp.getLong("psu", 0L)
        set(v) { sp.edit().putLong("psu", v).apply() }

    /** Last parent command we saw, so a NEW "Lock" can end a local PIN session and switch the screen off once. */
    var lastCmd: String
        get() = sp.getString("lcmd", "") ?: ""
        set(v) { sp.edit().putString("lcmd", v).apply() }

    /** Launchable apps that were on the phone before watching started (trusted). null = not taken yet. */
    var baseline: Set<String>?
        get() = sp.getStringSet("base", null)?.toSet()
        set(v) { sp.edit().putStringSet("base", v).apply() }

    /** New apps and their decision: {"pkg": {"s": status, "l": label}} */
    var gateJson: String
        get() = sp.getString("gate", "{}") ?: "{}"
        set(v) { sp.edit().putString("gate", v).apply() }

    /** Apps approved with the parent PIN on this phone, not yet reported to the server. */
    var pinQueue: List<String>
        get() = (sp.getStringSet("pinq", emptySet()) ?: emptySet()).toList()
        set(v) { sp.edit().putStringSet("pinq", v.toSet()).apply() }

    /** Last remote "update Shadow Kid" request we handled. */
    var lastUpdateReq: Long
        get() = sp.getLong("ureq", 0L)
        set(v) { sp.edit().putLong("ureq", v).apply() }

    /** Until then the system installer screens are not blocked (remote update). */
    var installWindowUntil: Long
        get() = sp.getLong("iwu", 0L)
        set(v) { sp.edit().putLong("iwu", v).apply() }

    fun clearPairing() {
        sp.edit().remove("fid").remove("cid").remove("psu").remove("lcmd").remove("base").remove("gate")
            .remove("pinq").remove("ureq").remove("iwu").apply()
    }
}

object Permissions {
    fun accessibilityOn(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val me = ComponentName(ctx, GuardService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun adminActive(ctx: Context): Boolean {
        val dpm = ctx.getSystemService(DevicePolicyManager::class.java) ?: return false
        return dpm.isAdminActive(ComponentName(ctx, KidAdminReceiver::class.java))
    }

    fun batteryOk(ctx: Context): Boolean {
        val pm = ctx.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }

    fun protectionOk(ctx: Context): Boolean = accessibilityOn(ctx) && adminActive(ctx)
}

class KidApp : Application() {

    companion object {
        lateinit var instance: KidApp
            private set

        /** Live copy of this child's state from the server plus not-yet-synced local actions (also used by the blocking service). */
        val child = MutableStateFlow<Child?>(null)
        val paired = MutableStateFlow(false)

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var syncJob: Job? = null
    }

    lateinit var prefs: KidPrefs
        private set

    /** Wakes the sync loop early (screen on, local redeem/earn). */
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private var serverChild: Child? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        Repo.init(this, BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY)
        UpdateManager.start(this, BuildConfig.GITHUB_REPO, BuildConfig.UPDATE_ASSET, BuildConfig.VERSION_CODE)
        prefs = KidPrefs(this)
        paired.value = prefs.paired
        ContextCompat.registerReceiver(
            this,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) { kick.trySend(Unit) }
            },
            IntentFilter(Intent.ACTION_SCREEN_ON),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        // a new app was installed: check it at once
        ContextCompat.registerReceiver(
            this,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (prefs.paired) {
                        AppGate.scan(instance)
                        kick.trySend(Unit)
                    }
                }
            },
            IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        startSync()
    }

    fun onPaired(r: PairResult) {
        prefs.familyId = r.familyId
        prefs.childId = r.childId
        // A parent is holding the phone right now: leave 15 minutes to finish setup (accessibility etc.).
        prefs.parentSessionUntil = TrustedClock.now() + 15 * 60_000L
        paired.value = true
        startSync()
    }

    /** A new parent "Lock" ends any PIN session on this phone and switches the screen off once. */
    fun kickSync() { kick.trySend(Unit) }

    private var gateTick = 0

    /** New apps: report to the parent, bring back decisions. */
    private suspend fun syncGate(cid: String) {
        AppGate.scan(instance)
        gateTick++
        if (!AppGate.needsServer(gateTick)) return
        val pin = AppGate.pinQueue()
        val res = Repo.kidApps(cid, AppGate.openItems(), pin) ?: return
        AppGate.applyServer(res, pin)
    }

    /** The parent asked (Family Installer) for the newest Shadow Kid. */
    private fun handleUpdateRequest(c: Child) {
        if (c.updateReq <= prefs.lastUpdateReq) return
        prefs.lastUpdateReq = c.updateReq
        scope.launch(Dispatchers.Default) { KidInstaller.updateNow(instance) }
    }

    private fun onCommandSeen(cmd: Command) {
        if (prefs.lastCmd == cmd.name) return
        prefs.lastCmd = cmd.name
        if (cmd != Command.LOCKED) return
        prefs.parentSessionUntil = 0L
        try {
            if (Permissions.adminActive(this)) getSystemService(DevicePolicyManager::class.java)?.lockNow()
        } catch (e: Exception) { /* admin not allowed to force-lock: the lock screen still covers the phone */ }
    }

    fun unpairLocal() {
        syncJob?.cancel()
        prefs.clearPairing()
        Repo.clearKid()
        serverChild = null
        child.value = null
        paired.value = false
    }

    fun startSync() {
        val fid = prefs.familyId ?: return
        val cid = prefs.childId ?: return
        syncJob?.cancel()
        syncJob = scope.launch {
            // local redeem / earn: show the result at once and push it to the server soon
            launch {
                Repo.pendingVersion.collect {
                    serverChild?.let { child.value = Repo.withPending(it) }
                    kick.trySend(Unit)
                }
            }
            // heartbeat + state + queued actions in one round trip (about every 10 s while the screen is on)
            launch {
                while (isActive) {
                    val ok = Permissions.protectionOk(instance)
                    try {
                        val c = Repo.kidSync(fid, cid, ok, BuildConfig.VERSION_NAME)
                        if (c == null) {
                            unpairLocal()
                            return@launch
                        }
                        serverChild = c
                        child.value = Repo.withPending(c)
                        onCommandSeen(c.command)
                        handleUpdateRequest(c)
                        try { syncGate(cid) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* later */ }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) { /* offline: keep the last state, try again */ }
                    val pm = getSystemService(PowerManager::class.java)
                    val wait = if (pm != null && pm.isInteractive) 10_000L else 90_000L
                    withTimeoutOrNull(wait) { kick.receive() }
                }
            }
            launch {
                delay(6_000L)
                while (isActive) {
                    syncApps(fid, cid)
                    delay(6 * 3_600_000L)
                }
            }
        }
    }

    private suspend fun syncApps(fid: String, cid: String) {
        val apps = withContext(Dispatchers.Default) { launchableApps(instance) }
        val known = child.value?.installedApps?.map { it.pkg }?.toSet()
        if (known == apps.map { it.pkg }.toSet()) return
        try { Repo.updateInstalledApps(fid, cid, apps) } catch (e: Exception) { /* retry later */ }
    }

    private fun launchableApps(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0)
            .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg != ctx.packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
            .take(400)
    }
}
