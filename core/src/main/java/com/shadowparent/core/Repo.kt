package com.shadowparent.core

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

data class PairResult(val familyId: String, val childId: String)

/** Thrown by [Repo.signUp] when Supabase wants the e-mail address confirmed before the first login. */
class ConfirmEmailException : Exception("confirm_email")

class ApiException(val status: Int, val code: String, message: String) : Exception(message)

/**
 * All Supabase access for both apps, over plain REST (no extra SDK).
 *
 *  - Parents sign in with e-mail + password (Supabase Auth). Row level security lets them see only their own family.
 *  - Kid phones have no login. After pairing they hold a secret device token and talk only to the sp_kid_* functions.
 *  - Redeem / earn on the kid phone are queued locally first (so they work offline) and applied on the next sync.
 *
 * Tables: sp_families, sp_members, sp_children, sp_ledger (see supabase/migrations).
 */
object Repo {
    private lateinit var app: Context
    private var baseUrl = ""
    private var apiKey = ""

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val refreshLock = Mutex()
    private val uidState = MutableStateFlow<String?>(null)
    val uid: String? get() = uidState.value

    /** Parent app: polling pauses while the app is in the background. */
    @Volatile var foreground: Boolean = true

    private val authPrefs get() = app.getSharedPreferences("sp_auth", Context.MODE_PRIVATE)
    private val kidPrefs get() = app.getSharedPreferences("sp_kid", Context.MODE_PRIVATE)

    @Synchronized
    fun init(ctx: Context, url: String, key: String) {
        app = ctx.applicationContext
        baseUrl = url.trimEnd('/')
        apiKey = key
        val hasSession = authPrefs.getString("refresh", null) != null
        uidState.value = if (hasSession) authPrefs.getString("uid", null) else null
    }

    // ---------------------------------------------------------------- http

    private class Raw(val code: Int, val body: String)

    private suspend fun send(method: String, path: String, body: String?, bearer: String?, prefer: String? = null): Raw =
        withContext(Dispatchers.IO) {
            val b = Request.Builder().url(baseUrl + path).header("apikey", apiKey).header("Accept", "application/json")
            val tok = bearer ?: if (apiKey.startsWith("eyJ")) apiKey else null
            if (tok != null) b.header("Authorization", "Bearer $tok")
            if (prefer != null) b.header("Prefer", prefer)
            val rb = when {
                body != null -> body.toRequestBody(jsonType)
                method == "GET" || method == "DELETE" || method == "HEAD" -> null
                else -> "".toRequestBody(jsonType)
            }
            b.method(method, rb)
            http.newCall(b.build()).execute().use { r -> Raw(r.code, r.body?.string() ?: "") }
        }

    private fun fail(r: Raw): Nothing {
        var msg = r.body
        var code = ""
        try {
            val o = JSONObject(r.body)
            msg = firstNonBlank(o.optString("message"), o.optString("msg"), o.optString("error_description"), msg)
            code = firstNonBlank(o.optString("code"), o.optString("error_code"), o.optString("error"))
        } catch (e: Exception) { /* not json */ }
        throw ApiException(r.code, code, msg.ifBlank { "HTTP ${r.code}" })
    }

    private fun firstNonBlank(vararg s: String): String = s.firstOrNull { it.isNotBlank() } ?: ""

    /** No login: only the publishable key. Used for pairing and for the kid phone's own functions. */
    private suspend fun open(method: String, path: String, body: String? = null): String {
        val r = send(method, path, body, null)
        if (r.code !in 200..299) fail(r)
        return r.body
    }

    private suspend fun rpcOpen(fn: String, args: JSONObject): String = open("POST", "/rest/v1/rpc/$fn", args.toString())

    // ---------------------------------------------------------------- auth (parent)

    private fun nowSec() = System.currentTimeMillis() / 1000

    private fun saveSession(o: JSONObject) {
        val id = o.optJSONObject("user")?.optString("id")?.takeIf { it.isNotBlank() }
        val exp = if (o.has("expires_at")) o.optLong("expires_at") else nowSec() + o.optLong("expires_in", 3600L)
        authPrefs.edit()
            .putString("access", o.getString("access_token"))
            .putString("refresh", o.getString("refresh_token"))
            .putLong("exp", exp)
            .putString("uid", id ?: authPrefs.getString("uid", null))
            .apply()
        uidState.value = id ?: authPrefs.getString("uid", null)
    }

    private fun clearSession() {
        authPrefs.edit().clear().apply()
        uidState.value = null
    }

    private suspend fun refreshSession(): String? {
        refreshLock.withLock {
            val tok = authPrefs.getString("access", null)
            if (tok != null && authPrefs.getLong("exp", 0L) - nowSec() > 60) return tok
            val rt = authPrefs.getString("refresh", null)
            if (rt == null) {
                clearSession()
                return null
            }
            val r = send(
                "POST", "/auth/v1/token?grant_type=refresh_token",
                JSONObject().put("refresh_token", rt).toString(), null
            )
            if (r.code in 200..299) {
                saveSession(JSONObject(r.body))
                return authPrefs.getString("access", null)
            }
            if (r.code == 400 || r.code == 401 || r.code == 403) {
                clearSession()
                return null
            }
            fail(r)
        }
    }

    private suspend fun accessToken(): String {
        val tok = authPrefs.getString("access", null)
        if (tok != null && authPrefs.getLong("exp", 0L) - nowSec() > 60) return tok
        return refreshSession() ?: throw ApiException(401, "no_session", "Please sign in again")
    }

    /** Request as the signed in parent. */
    private suspend fun authed(method: String, path: String, body: String? = null, prefer: String? = null): String {
        var r = send(method, path, body, accessToken(), prefer)
        if (r.code == 401) {
            authPrefs.edit().putLong("exp", 0L).apply()
            val t = refreshSession() ?: throw ApiException(401, "no_session", "Please sign in again")
            r = send(method, path, body, t, prefer)
        }
        if (r.code !in 200..299) fail(r)
        return r.body
    }

    private suspend fun rpc(fn: String, args: JSONObject): String = authed("POST", "/rest/v1/rpc/$fn", args.toString())

    suspend fun signIn(email: String, password: String) {
        val body = JSONObject().put("email", email).put("password", password).toString()
        val r = send("POST", "/auth/v1/token?grant_type=password", body, null)
        if (r.code !in 200..299) fail(r)
        saveSession(JSONObject(r.body))
    }

    suspend fun signUp(email: String, password: String) {
        val body = JSONObject().put("email", email).put("password", password).toString()
        val r = send("POST", "/auth/v1/signup", body, null)
        if (r.code !in 200..299) fail(r)
        val o = JSONObject(r.body)
        if (o.has("access_token") && o.has("refresh_token")) saveSession(o) else throw ConfirmEmailException()
    }

    fun signOut() {
        val tok = authPrefs.getString("access", null)
        clearSession()
        if (tok != null) {
            Thread {
                try {
                    val b = Request.Builder().url("$baseUrl/auth/v1/logout").header("apikey", apiKey)
                        .header("Authorization", "Bearer $tok").post("".toRequestBody(jsonType)).build()
                    http.newCall(b).execute().close()
                } catch (e: Exception) { /* best effort */ }
            }.start()
        }
    }

    fun authFlow(): Flow<String?> = uidState

    // ---------------------------------------------------------------- polling

    private fun <T> poll(intervalMs: Long, block: suspend () -> T): Flow<T> = flow {
        var failures = 0
        while (true) {
            if (!foreground) {
                delay(2_000L)
                continue
            }
            val r: Result<T> = try {
                Result.success(block())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (r.isSuccess) {
                failures = 0
                emit(r.getOrThrow())
            } else {
                failures++
            }
            delay(if (failures > 3) 15_000L else intervalMs)
        }
    }.distinctUntilChanged()

    // ---------------------------------------------------------------- json helpers

    private fun JSONObject.s(k: String): String? = if (isNull(k)) null else optString(k)
    private fun JSONObject.l(k: String, d: Long = 0L): Long = if (isNull(k)) d else optLong(k, d)
    private fun JSONObject.b(k: String, d: Boolean = false): Boolean = if (isNull(k)) d else optBoolean(k, d)

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { i -> if (isNull(i)) null else optString(i) }

    private fun isoMs(s: String?): Long = try {
        if (s.isNullOrEmpty()) 0L else OffsetDateTime.parse(s).toInstant().toEpochMilli()
    } catch (e: Exception) { 0L }

    private fun parseCurrency(s: String?): Currency =
        try { Currency.valueOf(s ?: "STAR") } catch (e: Exception) { Currency.STAR }

    private fun scheduleFrom(o: JSONObject) = Schedule(
        id = o.s("id") ?: "",
        label = o.s("label") ?: "",
        days = (o.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.optInt(it) } }) ?: emptyList(),
        startMin = o.optInt("startMin"),
        endMin = o.optInt("endMin"),
        enabled = o.b("enabled", true)
    )

    private fun scheduleJson(s: Schedule) = JSONObject()
        .put("id", s.id).put("label", s.label).put("days", JSONArray(s.days))
        .put("startMin", s.startMin).put("endMin", s.endMin).put("enabled", s.enabled)

    private fun presetJson(p: Preset) = JSONObject()
        .put("label", p.label).put("currency", p.currency.name).put("amount", p.amount)

    private fun familyFrom(o: JSONObject) = Family(
        id = o.s("id") ?: "",
        name = o.s("name") ?: "",
        parentUids = emptyList(),
        starMin = o.l("star_min", 60L).toInt(),
        gemMin = o.l("gem_min", 1440L).toInt(),
        dailyCap = o.l("daily_cap", 3L).toInt(),
        pinSalt = o.s("pin_salt") ?: "",
        pinHash = o.s("pin_hash") ?: "",
        presets = o.optJSONArray("presets").objects().map {
            Preset(it.s("label") ?: "", parseCurrency(it.s("currency")), it.l("amount").toInt())
        },
        joinCode = o.s("join_code") ?: ""
    )

    private fun taskMode(s: String?) = if (s == "UNLOCK") TaskMode.UNLOCK else TaskMode.REWARD

    /** Row of sp_tasks (parent). */
    private fun taskFrom(o: JSONObject) = Task(
        id = o.s("id") ?: "", familyId = o.s("family_id") ?: "", childId = o.s("child_id") ?: "",
        title = o.s("title") ?: "", stars = o.l("stars").toInt(), gems = o.l("gems").toInt(),
        mode = taskMode(o.s("mode")), status = o.s("status") ?: "open",
        createdBy = o.s("created_by") ?: "", createdMs = isoMs(o.s("created_at"))
    )

    /** Compact form inside sp_kid_state. */
    private fun kidTaskFrom(o: JSONObject, cid: String, fid: String) = Task(
        id = o.s("id") ?: "", familyId = fid, childId = cid,
        title = o.s("t") ?: "", stars = o.l("s").toInt(), gems = o.l("g").toInt(),
        mode = taskMode(o.s("m")), status = o.s("st") ?: "open"
    )

    /** Works for a row of sp_children (with the family embedded as sp_families) and for the kid state from sp_kid_state. */
    private fun childFrom(o: JSONObject): Child {
        val f = o.optJSONObject("sp_families") ?: o
        val cmd = try { Command.valueOf(o.s("command") ?: "AUTO") } catch (e: Exception) { Command.AUTO }
        val seen = if (!o.isNull("last_seen_ms")) o.l("last_seen_ms") else isoMs(o.s("last_seen"))
        return Child(
            id = o.s("id") ?: "",
            familyId = o.s("family_id") ?: "",
            name = o.s("name") ?: "",
            emoji = o.s("emoji") ?: "🙂",
            deviceUid = if (o.b("paired")) "paired" else null,
            deviceName = o.s("device_name") ?: "",
            lastSeen = seen,
            stars = o.l("stars"),
            gems = o.l("gems"),
            command = cmd,
            unlockUntil = o.l("unlock_until"),
            schedules = o.optJSONArray("schedules").objects().map { scheduleFrom(it) },
            allowedApps = o.optJSONArray("allowed_apps").strings(),
            installedApps = o.optJSONArray("installed_apps").objects().map { AppInfo(it.s("p") ?: "", it.s("l") ?: "") },
            starMin = f.l("star_min", 60L).toInt(),
            gemMin = f.l("gem_min", 1440L).toInt(),
            dailyCap = f.l("daily_cap", 3L).toInt(),
            earnDay = o.s("earn_day") ?: "",
            earnToday = o.l("earn_today"),
            pinSalt = f.s("pin_salt") ?: "",
            pinHash = f.s("pin_hash") ?: "",
            protection = o.b("protection"),
            appVersion = o.s("app_version") ?: "",
            pairCode = o.s("pair_code"),
            pairExpires = o.l("pair_expires"),
            birthDate = o.s("birth_date"),
            avatarVer = if (o.has("has_avatar") && !o.b("has_avatar")) 0 else o.l("avatar_ver").toInt(),
            updateReq = o.l("update_req"),
            tasks = o.optJSONArray("tasks").objects().map { kidTaskFrom(it, o.s("id") ?: "", o.s("family_id") ?: "") }
        )
    }

    private const val CHILD_COLS =
        "id,family_id,name,emoji,paired,device_name,last_seen,stars,gems,command,unlock_until,schedules,allowed_apps," +
            "installed_apps,earn_day,earn_today,protection,app_version,pair_code,pair_expires,birth_date,avatar_ver,has_avatar,update_req," +
            "sp_families(star_min,gem_min,daily_cap,pin_salt,pin_hash)"

    private fun ledgerFrom(o: JSONObject, atMs: Long) = LedgerEntry(
        id = o.s("id") ?: "",
        kind = o.s("kind") ?: "",
        currency = parseCurrency(o.s("currency")),
        amount = o.l("amount"),
        note = o.s("note") ?: "",
        source = o.s("source") ?: "",
        at = atMs
    )

    private fun jsonOrNull(body: String): JSONObject? {
        val t = body.trim()
        return if (t.isEmpty() || t == "null") null else JSONObject(t)
    }

    private fun q(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    // ---------------------------------------------------------------- family (parent)

    suspend fun findFamilyId(uid: String): String? {
        val a = JSONArray(authed("GET", "/rest/v1/sp_members?select=family_id&user_id=eq.${q(uid)}&limit=1"))
        return a.optJSONObject(0)?.s("family_id")
    }

    suspend fun createFamily(uid: String, name: String, pinSalt: String, pinHash: String, presets: List<Preset>): String {
        val args = JSONObject()
            .put("p_name", name).put("p_pin_salt", pinSalt).put("p_pin_hash", pinHash)
            .put("p_presets", JSONArray(presets.map { presetJson(it) }))
        return rpc("sp_create_family", args).trim().trim('"')
    }

    fun observeFamily(fid: String): Flow<Family?> = poll(4_000L) {
        val a = JSONArray(authed("GET", "/rest/v1/sp_families?select=*&id=eq.${q(fid)}"))
        a.optJSONObject(0)?.let { familyFrom(it) }
    }

    suspend fun saveFamily(f: Family, children: List<Child>) {
        val body = JSONObject()
            .put("name", f.name).put("star_min", f.starMin).put("gem_min", f.gemMin).put("daily_cap", f.dailyCap)
            .put("pin_salt", f.pinSalt).put("pin_hash", f.pinHash)
            .put("presets", JSONArray(f.presets.map { presetJson(it) }))
        authed("PATCH", "/rest/v1/sp_families?id=eq.${q(f.id)}", body.toString())
    }

    /** Another parent joins this family with its 6 character code. Returns the family id. */
    suspend fun joinFamily(code: String): String {
        val o = jsonOrNull(rpc("sp_join_family", JSONObject().put("p_code", code))) ?: throw IllegalStateException("invalid_code")
        o.s("error")?.let { throw IllegalStateException(it) }
        return o.getString("family_id")
    }

    suspend fun regenJoinCode(fid: String): String =
        rpc("sp_regen_join_code", JSONObject().put("p_family", fid)).trim().trim('"')

    suspend fun familyMembers(fid: String): List<Member> =
        JSONArray(rpc("sp_family_members", JSONObject().put("p_family", fid))).objects()
            .map { Member(it.s("id") ?: "", it.s("email") ?: "", it.b("me")) }

    suspend fun removeMember(fid: String, uid: String) {
        rpc("sp_remove_member", JSONObject().put("p_family", fid).put("p_user", uid))
    }

    // ---------------------------------------------------------------- tasks

    suspend fun activeTasks(fid: String): List<Task> {
        val a = JSONArray(authed("GET", "/rest/v1/sp_tasks?select=*&family_id=eq.${q(fid)}&status=in.(open,done)&order=created_at.desc"))
        return a.objects().map { taskFrom(it) }
    }

    fun observeTasks(fid: String): Flow<List<Task>> = poll(5_000L) { activeTasks(fid) }

    suspend fun giveTask(cid: String, title: String, stars: Int, gems: Int, mode: TaskMode) {
        rpc(
            "sp_give_task",
            JSONObject().put("p_child", cid).put("p_title", title).put("p_stars", stars).put("p_gems", gems).put("p_mode", mode.name)
        )
    }

    suspend fun decideTask(id: String, approve: Boolean) {
        rpc("sp_decide_task", JSONObject().put("p_task", id).put("p_approve", approve))
    }

    suspend fun cancelTask(id: String) {
        rpc("sp_cancel_task", JSONObject().put("p_task", id))
    }

    /** Kid phone: "I did it". Returns false when the task was not open any more. */
    suspend fun kidTaskDone(cid: String, taskId: String): Boolean {
        val token = kidToken ?: return false
        return rpcOpen("sp_kid_task_done", JSONObject().put("p_child", cid).put("p_token", token).put("p_task", taskId))
            .trim() == "true"
    }

    /** Learn the server time so grants are consistent with the kid phone. */
    suspend fun syncClock(fid: String) {
        val t0 = SystemClock.elapsedRealtime()
        val ms = authed("POST", "/rest/v1/rpc/sp_server_ms", "{}").trim().toLong()
        TrustedClock.sync(ms + (SystemClock.elapsedRealtime() - t0) / 2)
    }

    // ---------------------------------------------------------------- children (parent)

    fun observeChildren(fid: String): Flow<List<Child>> = poll(3_000L) {
        val a = JSONArray(authed("GET", "/rest/v1/sp_children?select=$CHILD_COLS&family_id=eq.${q(fid)}"))
        a.objects().map { childFrom(it) }.sortedBy { it.name.lowercase() }
    }

    suspend fun createChild(f: Family, name: String, emoji: String, birthDate: String? = null): String {
        val body = JSONObject().put("family_id", f.id).put("name", name).put("emoji", emoji)
        if (birthDate != null) body.put("birth_date", birthDate)
        val a = JSONArray(authed("POST", "/rest/v1/sp_children", body.toString(), prefer = "return=representation"))
        return a.getJSONObject(0).getString("id")
    }

    /** Creates a 6 digit code valid for 10 minutes. Re-pairing resets the old device link. */
    suspend fun createPairCode(fid: String, cid: String): String =
        rpc("sp_create_pair_code", JSONObject().put("p_child", cid)).trim().trim('"')

    suspend fun cleanPairCode(code: String) {
        val body = JSONObject().put("pair_code", JSONObject.NULL).put("pair_expires", 0)
        authed("PATCH", "/rest/v1/sp_children?pair_code=eq.${q(code)}", body.toString())
    }

    private suspend fun patchChild(cid: String, body: JSONObject) {
        authed("PATCH", "/rest/v1/sp_children?id=eq.${q(cid)}", body.toString())
    }

    suspend fun setCommand(fid: String, cid: String, cmd: Command) {
        patchChild(cid, JSONObject().put("command", cmd.name))
    }

    /** Asks the kid phone to download and install the newest Shadow Kid (used by Family Installer). */
    suspend fun requestKidUpdate(cid: String) {
        patchChild(cid, JSONObject().put("update_req", System.currentTimeMillis()))
    }

    // ---------------------------------------------------------------- new app approvals (parent)

    private fun requestFrom(o: JSONObject) = AppRequest(
        id = o.s("id") ?: "",
        familyId = o.s("family_id") ?: "",
        childId = o.s("child_id") ?: "",
        pkg = o.s("pkg") ?: "",
        label = o.s("label") ?: "",
        status = o.s("status") ?: "pending",
        createdMs = isoMs(o.s("created_at"))
    )

    suspend fun pendingRequests(fid: String): List<AppRequest> {
        val a = JSONArray(authed("GET", "/rest/v1/sp_app_requests?select=*&family_id=eq.${q(fid)}&status=eq.pending&order=created_at.desc"))
        return a.objects().map { requestFrom(it) }
    }

    fun observeRequests(fid: String): Flow<List<AppRequest>> = poll(5_000L) { pendingRequests(fid) }

    suspend fun decideApp(cid: String, pkg: String, approve: Boolean) {
        rpc("sp_decide_app", JSONObject().put("p_child", cid).put("p_pkg", pkg).put("p_approve", approve))
    }

    suspend fun setUnlockUntil(fid: String, cid: String, untilMs: Long) {
        patchChild(cid, JSONObject().put("unlock_until", untilMs).put("command", "AUTO"))
    }

    suspend fun grantMinutes(c: Child, minutes: Int) {
        val base = maxOf(TrustedClock.now(), c.unlockUntil)
        setUnlockUntil(c.familyId, c.id, base + minutes * 60_000L)
    }

    suspend fun saveSchedules(fid: String, cid: String, list: List<Schedule>) {
        patchChild(cid, JSONObject().put("schedules", JSONArray(list.map { scheduleJson(it) })))
    }

    suspend fun setAppAllowed(fid: String, cid: String, pkg: String, allowed: Boolean) {
        rpc("sp_set_app_allowed", JSONObject().put("p_child", cid).put("p_pkg", pkg).put("p_allowed", allowed))
    }

    suspend fun renameChild(fid: String, cid: String, name: String, emoji: String) {
        patchChild(cid, JSONObject().put("name", name).put("emoji", emoji))
    }

    suspend fun saveProfile(cid: String, name: String, emoji: String, birthDate: String?) {
        patchChild(
            cid,
            JSONObject().put("name", name).put("emoji", emoji).put("birth_date", birthDate ?: JSONObject.NULL)
        )
    }

    /** base64 JPEG from [Avatars.encode], or null to remove the photo. */
    suspend fun setAvatar(cid: String, base64: String?) {
        rpc("sp_set_avatar", JSONObject().put("p_child", cid).put("p_data", base64 ?: ""))
    }

    /** Parent reads it from the table; the kid phone asks with its device token. */
    suspend fun fetchAvatar(c: Child): String? {
        val token = kidToken
        if (token != null) {
            val t = rpcOpen("sp_kid_avatar", JSONObject().put("p_child", c.id).put("p_token", token)).trim()
            if (t.isEmpty() || t == "null") return null
            return org.json.JSONTokener(t).nextValue() as? String
        }
        val a = JSONArray(authed("GET", "/rest/v1/sp_children?select=avatar&id=eq.${q(c.id)}"))
        return a.optJSONObject(0)?.s("avatar")
    }

    suspend fun unpairChild(fid: String, cid: String) {
        patchChild(
            cid,
            JSONObject().put("device_token_hash", JSONObject.NULL).put("device_name", "").put("protection", false)
        )
    }

    suspend fun deleteChild(fid: String, cid: String) {
        authed("DELETE", "/rest/v1/sp_children?id=eq.${q(cid)}")
    }

    /** Parent gives (delta > 0) or deducts (delta < 0) stars/gems. A fine can never take the balance below 0. */
    suspend fun adjustPoints(c: Child, cur: Currency, delta: Long, note: String) {
        rpc(
            "sp_adjust_points",
            JSONObject().put("p_child", c.id).put("p_currency", cur.name).put("p_delta", delta).put("p_note", note)
        )
    }

    fun observeLedger(fid: String, cid: String, limit: Long = 60): Flow<List<LedgerEntry>> = poll(4_000L) {
        if (kidToken != null) {
            val body = rpcOpen(
                "sp_kid_ledger",
                JSONObject().put("p_child", cid).put("p_token", kidToken).put("p_limit", limit)
            )
            val t = body.trim()
            if (t.isEmpty() || t == "null") emptyList()
            else JSONArray(t).objects().map { ledgerFrom(it, it.l("at_ms")) }
        } else {
            val a = JSONArray(
                authed(
                    "GET",
                    "/rest/v1/sp_ledger?select=id,kind,currency,amount,note,source,at&child_id=eq.${q(cid)}&order=at.desc&limit=$limit"
                )
            )
            a.objects().map { ledgerFrom(it, isoMs(it.s("at")).takeIf { ms -> ms > 0 } ?: System.currentTimeMillis()) }
        }
    }

    // ---------------------------------------------------------------- kid phone: pairing + sync

    private val kidToken: String? get() = kidPrefs.getString("token", null)

    fun clearKid() {
        synchronized(opsLock) { kidPrefs.edit().clear().apply() }
        pendingVersion.update { it + 1 }
    }

    suspend fun claimPair(code: String, deviceName: String): PairResult {
        val t0 = SystemClock.elapsedRealtime()
        val body = rpcOpen("sp_kid_claim", JSONObject().put("p_code", code).put("p_device_name", deviceName))
        val o = jsonOrNull(body) ?: throw IllegalStateException("code_invalid")
        val err = o.s("error")
        if (err != null) throw IllegalStateException(err)
        val token = o.s("token") ?: throw IllegalStateException("code_invalid")
        kidPrefs.edit().clear().putString("token", token).apply()
        TrustedClock.sync(o.l("server_ms") + (SystemClock.elapsedRealtime() - t0) / 2)
        return PairResult(o.getString("family_id"), o.getString("child_id"))
    }

    private suspend fun kidCall(fn: String, args: JSONObject): JSONObject? {
        val t0 = SystemClock.elapsedRealtime()
        val o = jsonOrNull(rpcOpen(fn, args)) ?: return null
        if (!o.isNull("server_ms")) TrustedClock.sync(o.l("server_ms") + (SystemClock.elapsedRealtime() - t0) / 2)
        return o
    }

    /**
     * One round trip loop of the kid phone: sends queued redeem/earn actions, then heartbeat + fresh state.
     * Returns null when this phone is no longer paired. Throws when offline (caller keeps the last state).
     */
    suspend fun kidSync(fid: String, cid: String, protection: Boolean, appVersion: String): Child? {
        val token = kidToken ?: return null
        val ops = synchronized(opsLock) { loadOps().take(50) }
        var applied: Child? = null
        if (ops.isNotEmpty()) {
            val o = kidCall(
                "sp_kid_apply",
                JSONObject().put("p_child", cid).put("p_token", token).put("p_ops", JSONArray(ops))
            ) ?: return null
            val sent = ops.map { it.optString("id") }.toSet()
            synchronized(opsLock) { saveOps(loadOps().filter { it.optString("id") !in sent }) }
            applied = childFrom(o)
        }
        return try {
            val o = kidCall(
                "sp_kid_sync",
                JSONObject().put("p_child", cid).put("p_token", token)
                    .put("p_protection", protection).put("p_version", appVersion)
            ) ?: return null
            childFrom(o)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            applied ?: throw e
        }
    }

    /**
     * New apps found on this phone + apps approved with the parent PIN go up; the decision for every request comes back
     * as a list of (package, label, status). Returns null when the phone is not paired.
     */
    suspend fun kidApps(cid: String, fresh: List<AppInfo>, pinApproved: List<String>): List<Triple<String, String, String>>? {
        val token = kidToken ?: return null
        val body = rpcOpen(
            "sp_kid_apps",
            JSONObject().put("p_child", cid).put("p_token", token)
                .put("p_new", JSONArray(fresh.map { JSONObject().put("p", it.pkg).put("l", it.label) }))
                .put("p_pin", JSONArray(pinApproved))
        )
        val t = body.trim()
        if (t.isEmpty() || t == "null") return null
        return JSONArray(t).objects().map { Triple(it.s("p") ?: "", it.s("l") ?: "", it.s("s") ?: "pending") }
    }

    suspend fun updateInstalledApps(fid: String, cid: String, apps: List<AppInfo>) {
        val token = kidToken ?: return
        val arr = JSONArray(apps.map { JSONObject().put("p", it.pkg).put("l", it.label) })
        rpcOpen("sp_kid_set_apps", JSONObject().put("p_child", cid).put("p_token", token).put("p_apps", arr))
    }

    // ---------------------------------------------------------------- kid phone: offline-safe actions

    private val opsLock = Any()

    /** Bumped whenever the local queue changes, so the kid app can re-apply it on top of the last server state. */
    val pendingVersion = MutableStateFlow(0)

    private fun loadOps(): MutableList<JSONObject> {
        val a = try { JSONArray(kidPrefs.getString("ops", "[]")) } catch (e: Exception) { JSONArray() }
        return a.objects().toMutableList()
    }

    private fun saveOps(l: List<JSONObject>) {
        kidPrefs.edit().putString("ops", JSONArray(l).toString()).apply()
    }

    private fun enqueue(op: JSONObject) {
        synchronized(opsLock) {
            val l = loadOps()
            l.add(op)
            saveOps(l)
        }
        pendingVersion.update { it + 1 }
    }

    /** The last server state of this child with the not-yet-synced local actions applied on top. */
    fun withPending(c: Child): Child {
        val ops = synchronized(opsLock) { loadOps() }
        var cur = c
        for (op in ops) {
            when (op.optString("type")) {
                "redeem" -> {
                    val star = op.optString("currency") != "GEM"
                    val n = op.optLong("count")
                    val bal = if (star) cur.stars else cur.gems
                    if (n > 0 && bal >= n) {
                        val per = if (star) cur.starMin else cur.gemMin
                        val base = maxOf(cur.unlockUntil, op.optLong("at"))
                        cur = cur.copy(
                            stars = if (star) cur.stars - n else cur.stars,
                            gems = if (star) cur.gems else cur.gems - n,
                            unlockUntil = base + n * per * 60_000L
                        )
                    }
                }
                "earn" -> {
                    val day = op.optString("day")
                    val used = if (cur.earnDay == day) cur.earnToday else 0L
                    val g = minOf(op.optLong("amount"), (cur.dailyCap - used).coerceAtLeast(0L), 10L)
                    if (g > 0) cur = cur.copy(stars = cur.stars + g, earnDay = day, earnToday = used + g)
                }
            }
        }
        return cur
    }

    /** Spend stars/gems to extend unlock time. Works offline: queued locally and applied on the next sync. */
    fun redeem(c: Child, cur: Currency, count: Int): Long {
        require(count > 0)
        val bal = if (cur == Currency.STAR) c.stars else c.gems
        if (bal < count) throw IllegalStateException("not_enough")
        val perUnit = if (cur == Currency.STAR) c.starMin else c.gemMin
        val minutes = count.toLong() * perUnit
        val at = TrustedClock.now()
        val newUntil = maxOf(at, c.unlockUntil) + minutes * 60_000L
        enqueue(
            JSONObject().put("id", UUID.randomUUID().toString()).put("type", "redeem")
                .put("currency", cur.name).put("count", count).put("at", at)
        )
        return newUntil
    }

    fun today(): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(TrustedClock.now()))

    /** How many stars can still be earned from games today. */
    fun earnRoom(c: Child): Long {
        val used = if (c.earnDay == today()) c.earnToday else 0L
        return (c.dailyCap - used).coerceAtLeast(0L)
    }

    /** Games give stars only (gems are given by parents). Returns the number actually granted (daily cap applies). */
    fun earn(c: Child, amount: Int, source: String, note: String): Int {
        val grant = minOf(amount.toLong(), earnRoom(c), 10L).toInt()
        if (grant <= 0) return 0
        enqueue(
            JSONObject().put("id", UUID.randomUUID().toString()).put("type", "earn")
                .put("amount", grant).put("day", today()).put("source", source).put("note", note)
        )
        return grant
    }
}
