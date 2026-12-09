package com.shadowparent.kid

import android.content.Context
import android.content.Intent
import com.shadowparent.core.AppInfo
import org.json.JSONObject

/**
 * Apps installed after Shadow Kid started watching are "new": they stay blocked until a parent approves them
 * (in Shadow Parent) or someone types the parent PIN on this phone. Apps that were already on the phone when
 * the watching started (the baseline) are trusted.
 */
object AppGate {
    const val PENDING = "pending"
    const val APPROVED = "approved"
    const val REJECTED = "rejected"

    private class Item(var status: String, var label: String)

    private val gate = LinkedHashMap<String, Item>()
    private var loaded = false

    private fun prefs() = KidApp.instance.prefs

    @Synchronized
    private fun load() {
        if (loaded) return
        loaded = true
        val raw = prefs().gateJson
        try {
            val o = JSONObject(raw)
            o.keys().forEach { k ->
                val v = o.getJSONObject(k)
                gate[k] = Item(v.optString("s", PENDING), v.optString("l", k))
            }
        } catch (e: Exception) { /* empty */ }
    }

    private fun save() {
        val o = JSONObject()
        gate.forEach { (k, v) -> o.put(k, JSONObject().put("s", v.status).put("l", v.label)) }
        prefs().gateJson = o.toString()
    }

    @Synchronized
    fun statusOf(pkg: String): String? {
        load()
        return gate[pkg]?.status
    }

    @Synchronized
    fun labelOf(pkg: String): String? {
        load()
        return gate[pkg]?.label
    }

    private fun launchable(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0)
            .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg != ctx.packageName }
            .distinctBy { it.pkg }
    }

    /** Looks for apps that appeared since the baseline. Returns true when something new was found. */
    @Synchronized
    fun scan(ctx: Context): Boolean {
        load()
        val now = launchable(ctx)
        val base = prefs().baseline
        if (base == null) {
            prefs().baseline = now.map { it.pkg }.toSet()
            return false
        }
        var found = false
        for (a in now) {
            if (a.pkg !in base && a.pkg !in gate) {
                gate[a.pkg] = Item(PENDING, a.label)
                found = true
            }
        }
        if (found) save()
        return found
    }

    /** Cheap check used when an app comes to the front: an unknown launchable app is gated at once. */
    @Synchronized
    fun ensure(ctx: Context, pkg: String) {
        load()
        val base = prefs().baseline ?: return
        if (pkg in base || pkg in gate || pkg == ctx.packageName) return
        val pm = ctx.packageManager
        if (pm.getLaunchIntentForPackage(pkg) == null) return
        val label = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg }
        gate[pkg] = Item(PENDING, label)
        save()
    }

    @Synchronized
    fun needsServer(tick: Int): Boolean {
        load()
        if (prefs().pinQueue.isNotEmpty()) return true
        val pending = gate.values.any { it.status == PENDING }
        val rejected = gate.values.any { it.status == REJECTED }
        return pending || (rejected && tick % 6 == 0)
    }

    @Synchronized
    fun openItems(): List<AppInfo> {
        load()
        return gate.filter { it.value.status != APPROVED }.map { AppInfo(it.key, it.value.label) }
    }

    @Synchronized
    fun pinQueue(): List<String> = prefs().pinQueue.toList()

    /** The parent PIN was typed on this phone: approved right now, reported to the parent later. */
    @Synchronized
    fun approveByPin(pkg: String) {
        load()
        gate[pkg]?.status = APPROVED
        save()
        prefs().pinQueue = prefs().pinQueue + pkg
    }

    /** Decisions from the server. A PIN approval that is not delivered yet is never undone. */
    @Synchronized
    fun applyServer(list: List<Triple<String, String, String>>, sentPin: List<String>) {
        load()
        val queue = prefs().pinQueue
        for ((pkg, label, status) in list) {
            val it = gate[pkg] ?: continue
            if (label.isNotBlank()) it.label = label
            if (it.status == APPROVED && pkg in queue && pkg !in sentPin) continue
            it.status = status
        }
        save()
        prefs().pinQueue = queue - sentPin.toSet()
    }
}
