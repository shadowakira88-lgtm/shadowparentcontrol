package com.shadowparent.core

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PairResult(val familyId: String, val childId: String)

/**
 * All Firestore / Auth access for both apps.
 *
 * Layout:
 *   families/{fid}                         parent-only: name, parentUids, rates, PIN hash, presets
 *   families/{fid}/children/{cid}          one doc per child (balances, command, schedules, allowed apps)
 *   families/{fid}/children/{cid}/ledger/{id} every star/gem movement (EARN, REDEEM, REWARD, FINE)
 *   pairCodes/{code}                       short lived code used to pair a kid phone
 */
object Repo {
    private val db: FirebaseFirestore get() = FirebaseFirestore.getInstance()
    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()

    val uid: String? get() = auth.currentUser?.uid

    // ---------------------------------------------------------------- auth

    suspend fun signIn(email: String, password: String) {
        auth.signInWithEmailAndPassword(email, password).await()
    }

    suspend fun signUp(email: String, password: String) {
        auth.createUserWithEmailAndPassword(email, password).await()
    }

    suspend fun signInAnonymously() {
        if (auth.currentUser == null) auth.signInAnonymously().await()
    }

    fun signOut() = auth.signOut()

    fun authFlow(): Flow<String?> = callbackFlow {
        val l = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.uid) }
        auth.addAuthStateListener(l)
        awaitClose { auth.removeAuthStateListener(l) }
    }

    // ---------------------------------------------------------------- refs

    private fun familyRef(fid: String): DocumentReference = db.collection("families").document(fid)
    private fun childRef(fid: String, cid: String): DocumentReference =
        familyRef(fid).collection("children").document(cid)

    // ---------------------------------------------------------------- mapping

    private fun Map<*, *>.str(k: String): String = (this[k] as? String) ?: ""
    private fun Map<*, *>.lng(k: String): Long = (this[k] as? Number)?.toLong() ?: 0L

    private fun parseSchedule(m: Map<*, *>): Schedule = Schedule(
        id = m.str("id"),
        label = m.str("label"),
        days = (m["days"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList(),
        startMin = m.lng("startMin").toInt(),
        endMin = m.lng("endMin").toInt(),
        enabled = (m["enabled"] as? Boolean) ?: true
    )

    private fun scheduleMap(s: Schedule): Map<String, Any> = mapOf(
        "id" to s.id,
        "label" to s.label,
        "days" to s.days,
        "startMin" to s.startMin,
        "endMin" to s.endMin,
        "enabled" to s.enabled
    )

    private fun presetMap(p: Preset): Map<String, Any> =
        mapOf("label" to p.label, "currency" to p.currency.name, "amount" to p.amount)

    private fun parseCurrency(s: String): Currency =
        try { Currency.valueOf(s) } catch (e: Exception) { Currency.STAR }

    private fun DocumentSnapshot.toFamily(): Family {
        val presets = (get("presets") as? List<*>)?.mapNotNull { raw ->
            (raw as? Map<*, *>)?.let { m ->
                Preset(m.str("label"), parseCurrency(m.str("currency")), m.lng("amount").toInt())
            }
        } ?: emptyList()
        return Family(
            id = id,
            name = getString("name") ?: "",
            parentUids = (get("parentUids") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
            starMin = (getLong("starMin") ?: 60L).toInt(),
            gemMin = (getLong("gemMin") ?: 1440L).toInt(),
            dailyCap = (getLong("dailyCap") ?: 3L).toInt(),
            pinSalt = getString("pinSalt") ?: "",
            pinHash = getString("pinHash") ?: "",
            presets = presets
        )
    }

    private fun DocumentSnapshot.toChild(fid: String): Child {
        val cmd = try { Command.valueOf(getString("command") ?: "AUTO") } catch (e: Exception) { Command.AUTO }
        val seen = getTimestamp("lastSeen", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        return Child(
            id = id,
            familyId = fid,
            name = getString("name") ?: "",
            emoji = getString("emoji") ?: "🙂",
            deviceUid = getString("deviceUid"),
            deviceName = getString("deviceName") ?: "",
            lastSeen = seen?.toDate()?.time ?: 0L,
            stars = getLong("stars") ?: 0L,
            gems = getLong("gems") ?: 0L,
            command = cmd,
            unlockUntil = getLong("unlockUntil") ?: 0L,
            schedules = (get("schedules") as? List<*>)
                ?.mapNotNull { (it as? Map<*, *>)?.let { m -> parseSchedule(m) } } ?: emptyList(),
            allowedApps = (get("allowedApps") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
            installedApps = (get("installedApps") as? List<*>)
                ?.mapNotNull { (it as? Map<*, *>)?.let { m -> AppInfo(m.str("p"), m.str("l")) } } ?: emptyList(),
            starMin = (getLong("starMin") ?: 60L).toInt(),
            gemMin = (getLong("gemMin") ?: 1440L).toInt(),
            dailyCap = (getLong("dailyCap") ?: 3L).toInt(),
            earnDay = getString("earnDay") ?: "",
            earnToday = getLong("earnToday") ?: 0L,
            pinSalt = getString("pinSalt") ?: "",
            pinHash = getString("pinHash") ?: "",
            protection = getBoolean("protection") ?: false,
            appVersion = getString("appVersion") ?: "",
            pairCode = getString("pairCode"),
            pairExpires = getLong("pairExpires") ?: 0L
        )
    }

    private fun ledgerMap(kind: String, cur: Currency, amount: Long, note: String, source: String): Map<String, Any> =
        mapOf(
            "kind" to kind,
            "currency" to cur.name,
            "amount" to amount,
            "note" to note,
            "source" to source,
            "at" to FieldValue.serverTimestamp()
        )

    // ---------------------------------------------------------------- family (parent)

    suspend fun findFamilyId(uid: String): String? {
        val q = db.collection("families").whereArrayContains("parentUids", uid).limit(1).get().await()
        return q.documents.firstOrNull()?.id
    }

    suspend fun createFamily(uid: String, name: String, pinSalt: String, pinHash: String, presets: List<Preset>): String {
        val ref = db.collection("families").document()
        ref.set(
            mapOf(
                "name" to name,
                "parentUids" to listOf(uid),
                "starMin" to 60,
                "gemMin" to 1440,
                "dailyCap" to 3,
                "pinSalt" to pinSalt,
                "pinHash" to pinHash,
                "presets" to presets.map { presetMap(it) },
                "createdAt" to FieldValue.serverTimestamp()
            )
        ).await()
        return ref.id
    }

    fun observeFamily(fid: String): Flow<Family?> = callbackFlow {
        val reg = familyRef(fid).addSnapshotListener { snap, err ->
            if (err == null && snap != null) trySend(if (snap.exists()) snap.toFamily() else null)
        }
        awaitClose { reg.remove() }
    }

    suspend fun saveFamily(f: Family, children: List<Child>) {
        val batch = db.batch()
        batch.update(
            familyRef(f.id),
            mapOf(
                "name" to f.name,
                "starMin" to f.starMin,
                "gemMin" to f.gemMin,
                "dailyCap" to f.dailyCap,
                "pinSalt" to f.pinSalt,
                "pinHash" to f.pinHash,
                "presets" to f.presets.map { presetMap(it) }
            )
        )
        // The kid phone cannot read the family doc, so the values it needs are mirrored on each child.
        for (c in children) {
            batch.update(
                childRef(f.id, c.id),
                mapOf(
                    "starMin" to f.starMin,
                    "gemMin" to f.gemMin,
                    "dailyCap" to f.dailyCap,
                    "pinSalt" to f.pinSalt,
                    "pinHash" to f.pinHash
                )
            )
        }
        batch.commit().await()
    }

    /** Parent phone learns the server time so grants are consistent with the kid phone. */
    suspend fun syncClock(fid: String) {
        val ref = familyRef(fid)
        ref.update("ping", FieldValue.serverTimestamp()).await()
        val snap = ref.get(Source.SERVER).await()
        snap.getTimestamp("ping")?.let { TrustedClock.sync(it.toDate().time) }
    }

    // ---------------------------------------------------------------- children (parent)

    fun observeChildren(fid: String): Flow<List<Child>> = callbackFlow {
        val reg = familyRef(fid).collection("children").addSnapshotListener { snap, err ->
            if (err == null && snap != null) {
                trySend(snap.documents.map { it.toChild(fid) }.sortedBy { it.name.lowercase() })
            }
        }
        awaitClose { reg.remove() }
    }

    suspend fun createChild(f: Family, name: String, emoji: String): String {
        val ref = familyRef(f.id).collection("children").document()
        ref.set(
            mapOf(
                "name" to name,
                "emoji" to emoji,
                "deviceUid" to null,
                "deviceName" to "",
                "stars" to 0L,
                "gems" to 0L,
                "command" to "AUTO",
                "unlockUntil" to 0L,
                "schedules" to emptyList<Any>(),
                "allowedApps" to emptyList<String>(),
                "installedApps" to emptyList<Any>(),
                "starMin" to f.starMin,
                "gemMin" to f.gemMin,
                "dailyCap" to f.dailyCap,
                "earnDay" to "",
                "earnToday" to 0L,
                "pinSalt" to f.pinSalt,
                "pinHash" to f.pinHash,
                "protection" to false,
                "appVersion" to "",
                "pairCode" to null,
                "pairExpires" to 0L,
                "createdAt" to FieldValue.serverTimestamp()
            )
        ).await()
        return ref.id
    }

    /** Creates a 6 digit code valid for 10 minutes. Re-pairing resets the old device link. */
    suspend fun createPairCode(fid: String, cid: String): String {
        val codes = db.collection("pairCodes")
        val rnd = SecureRandom()
        var code = ""
        var tries = 0
        while (code.isEmpty() && tries < 10) {
            tries++
            val c = (100000 + rnd.nextInt(900000)).toString()
            if (!codes.document(c).get().await().exists()) code = c
        }
        if (code.isEmpty()) throw IllegalStateException("no_code")
        val exp = System.currentTimeMillis() + 10 * 60_000L
        codes.document(code).set(mapOf("familyId" to fid, "childId" to cid, "expiresAt" to exp)).await()
        childRef(fid, cid).update(
            mapOf("pairCode" to code, "pairExpires" to exp, "deviceUid" to null, "deviceName" to "")
        ).await()
        return code
    }

    suspend fun cleanPairCode(code: String) {
        try { db.collection("pairCodes").document(code).delete().await() } catch (e: Exception) { /* already gone */ }
    }

    suspend fun setCommand(fid: String, cid: String, cmd: Command) {
        childRef(fid, cid).update("command", cmd.name).await()
    }

    suspend fun setUnlockUntil(fid: String, cid: String, untilMs: Long) {
        childRef(fid, cid).update(mapOf("unlockUntil" to untilMs, "command" to "AUTO")).await()
    }

    suspend fun grantMinutes(c: Child, minutes: Int) {
        val base = maxOf(TrustedClock.now(), c.unlockUntil)
        setUnlockUntil(c.familyId, c.id, base + minutes * 60_000L)
    }

    suspend fun saveSchedules(fid: String, cid: String, list: List<Schedule>) {
        childRef(fid, cid).update("schedules", list.map { scheduleMap(it) }).await()
    }

    suspend fun setAppAllowed(fid: String, cid: String, pkg: String, allowed: Boolean) {
        val v = if (allowed) FieldValue.arrayUnion(pkg) else FieldValue.arrayRemove(pkg)
        childRef(fid, cid).update("allowedApps", v).await()
    }

    suspend fun renameChild(fid: String, cid: String, name: String, emoji: String) {
        childRef(fid, cid).update(mapOf("name" to name, "emoji" to emoji)).await()
    }

    suspend fun unpairChild(fid: String, cid: String) {
        childRef(fid, cid).update(mapOf("deviceUid" to null, "deviceName" to "", "protection" to false)).await()
    }

    suspend fun deleteChild(fid: String, cid: String) {
        childRef(fid, cid).delete().await()
    }

    /** Parent gives (delta > 0) or deducts (delta < 0) stars/gems. A fine can never take the balance below 0. */
    suspend fun adjustPoints(c: Child, cur: Currency, delta: Long, note: String) {
        val bal = if (cur == Currency.STAR) c.stars else c.gems
        val d = if (delta < 0) -minOf(-delta, bal) else delta
        if (d == 0L) return
        val ref = childRef(c.familyId, c.id)
        val field = if (cur == Currency.STAR) "stars" else "gems"
        val batch = db.batch()
        batch.update(ref, field, FieldValue.increment(d))
        batch.set(ref.collection("ledger").document(), ledgerMap(if (d > 0) "REWARD" else "FINE", cur, d, note, "parent"))
        batch.commit().await()
    }

    fun observeLedger(fid: String, cid: String, limit: Long = 60): Flow<List<LedgerEntry>> = callbackFlow {
        val reg = childRef(fid, cid).collection("ledger")
            .orderBy("at", Query.Direction.DESCENDING).limit(limit)
            .addSnapshotListener { snap, err ->
                if (err == null && snap != null) {
                    trySend(snap.documents.map { d ->
                        val at = d.getTimestamp("at", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        LedgerEntry(
                            id = d.id,
                            kind = d.getString("kind") ?: "",
                            currency = parseCurrency(d.getString("currency") ?: "STAR"),
                            amount = d.getLong("amount") ?: 0L,
                            note = d.getString("note") ?: "",
                            source = d.getString("source") ?: "",
                            at = at?.toDate()?.time ?: System.currentTimeMillis()
                        )
                    })
                }
            }
        awaitClose { reg.remove() }
    }

    // ---------------------------------------------------------------- kid phone

    /** Emits null when the child doc is gone or this phone is no longer allowed to read it (= unpaired). */
    fun observeChildAsKid(fid: String, cid: String): Flow<Child?> = callbackFlow {
        val reg = childRef(fid, cid).addSnapshotListener { snap, err ->
            if (err != null) {
                if (err.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) trySend(null)
            } else if (snap != null) {
                if (snap.exists()) trySend(snap.toChild(fid))
                else if (!snap.metadata.isFromCache) trySend(null)
            }
        }
        awaitClose { reg.remove() }
    }

    suspend fun claimPair(code: String, deviceName: String): PairResult {
        signInAnonymously()
        val doc = db.collection("pairCodes").document(code).get().await()
        if (!doc.exists()) throw IllegalStateException("code_invalid")
        val fid = doc.getString("familyId") ?: throw IllegalStateException("code_invalid")
        val cid = doc.getString("childId") ?: throw IllegalStateException("code_invalid")
        val exp = doc.getLong("expiresAt") ?: 0L
        if (exp < System.currentTimeMillis()) throw IllegalStateException("code_expired")
        val me = uid ?: throw IllegalStateException("no_auth")
        childRef(fid, cid).update(
            mapOf(
                "claimCode" to code,
                "deviceUid" to me,
                "deviceName" to deviceName,
                "pairCode" to null,
                "pairExpires" to 0L
            )
        ).await()
        try { doc.reference.delete().await() } catch (e: Exception) { /* parent app cleans up */ }
        return PairResult(fid, cid)
    }

    /** Heartbeat + server time sync. Safe to call when offline (just times out). */
    suspend fun heartbeat(fid: String, cid: String, protection: Boolean, appVersion: String) {
        val ref = childRef(fid, cid)
        withTimeoutOrNull(25_000L) {
            ref.update(
                mapOf(
                    "lastSeen" to FieldValue.serverTimestamp(),
                    "protection" to protection,
                    "appVersion" to appVersion
                )
            ).await()
            val snap = ref.get(Source.SERVER).await()
            snap.getTimestamp("lastSeen")?.let { TrustedClock.sync(it.toDate().time) }
        }
    }

    suspend fun updateInstalledApps(fid: String, cid: String, apps: List<AppInfo>) {
        childRef(fid, cid).update(
            "installedApps",
            apps.map { mapOf("p" to it.pkg, "l" to it.label) }
        ).await()
    }

    /** Spend stars/gems to extend unlock time. Works offline (queued) thanks to Firestore's local cache. */
    fun redeem(c: Child, cur: Currency, count: Int): Long {
        require(count > 0)
        val bal = if (cur == Currency.STAR) c.stars else c.gems
        if (bal < count) throw IllegalStateException("not_enough")
        val perUnit = if (cur == Currency.STAR) c.starMin else c.gemMin
        val minutes = count.toLong() * perUnit
        val newUntil = maxOf(TrustedClock.now(), c.unlockUntil) + minutes * 60_000L
        val ref = childRef(c.familyId, c.id)
        val field = if (cur == Currency.STAR) "stars" else "gems"
        val batch = db.batch()
        batch.update(ref, mapOf(field to FieldValue.increment(-count.toLong()), "unlockUntil" to newUntil))
        batch.set(
            ref.collection("ledger").document(),
            ledgerMap("REDEEM", cur, -count.toLong(), "+$minutes min", "kid")
        )
        batch.commit()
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
        val used = if (c.earnDay == today()) c.earnToday else 0L
        val grant = minOf(amount.toLong(), earnRoom(c), 10L).toInt()
        if (grant <= 0) return 0
        val ref = childRef(c.familyId, c.id)
        val batch = db.batch()
        batch.update(
            ref,
            mapOf(
                "stars" to FieldValue.increment(grant.toLong()),
                "earnDay" to today(),
                "earnToday" to used + grant
            )
        )
        batch.set(ref.collection("ledger").document(), ledgerMap("EARN", Currency.STAR, grant.toLong(), note, source))
        batch.commit()
        return grant
    }
}
