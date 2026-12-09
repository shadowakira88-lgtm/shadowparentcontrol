package com.shadowparent.kid

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.shadowparent.core.Repo
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Door for the other apps we will build (Math World, English, ...).
 *
 *  authority : com.shadowparent.kid.link
 *  permission: com.shadowparent.permission.KIDLINK  (signature - the game must be signed with the same key)
 *
 *  call("getWallet")                         -> ok, name, stars, gems, earnRoom
 *  call("earn", extras{amount:Int, note})    -> ok, granted, stars, earnRoom   (stars only, daily cap applies)
 *
 * See docs/KIDLINK.md for a copy-paste Kotlin example.
 */
class KidLinkProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val out = Bundle()
        val ctx = context
        if (ctx == null || ctx.checkCallingPermission("com.shadowparent.permission.KIDLINK") != PackageManager.PERMISSION_GRANTED) {
            out.putBoolean("ok", false)
            out.putString("error", "permission_denied")
            return out
        }
        val child = runBlocking {
            withTimeoutOrNull(4000L) { KidApp.child.filterNotNull().first() }
        }
        if (child == null) {
            out.putBoolean("ok", false)
            out.putString("error", "not_paired")
            return out
        }
        when (method) {
            "getWallet" -> {
                out.putBoolean("ok", true)
                out.putString("name", child.name)
                out.putLong("stars", child.stars)
                out.putLong("gems", child.gems)
                out.putLong("earnRoom", Repo.earnRoom(child))
            }
            "earn" -> {
                val amount = extras?.getInt("amount", 0) ?: 0
                val note = extras?.getString("note") ?: ""
                val source = callingPackage ?: "unknown"
                val granted = if (amount > 0) Repo.earn(child, amount, source, note) else 0
                out.putBoolean("ok", true)
                out.putInt("granted", granted)
                out.putLong("stars", child.stars + granted)
                out.putLong("earnRoom", (Repo.earnRoom(child) - granted).coerceAtLeast(0L))
            }
            else -> {
                out.putBoolean("ok", false)
                out.putString("error", "unknown_method")
            }
        }
        return out
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}

/** Games that the kid app can list and open (any app exposing an activity for this action). */
data class LinkedGame(val label: String, val pkg: String, val intent: Intent)

object Games {
    fun linked(ctx: android.content.Context): List<LinkedGame> {
        val pm = ctx.packageManager
        return pm.queryIntentActivities(Intent(Guard.GAME_ACTION), 0).map { ri ->
            val i = Intent(Guard.GAME_ACTION)
            i.setClassName(ri.activityInfo.packageName, ri.activityInfo.name)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            LinkedGame(ri.loadLabel(pm).toString(), ri.activityInfo.packageName, i)
        }.sortedBy { it.label.lowercase() }
    }
}
