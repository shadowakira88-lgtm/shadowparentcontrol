package com.shadowparent.parent

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shadowparent.core.Child
import com.shadowparent.core.Command
import com.shadowparent.core.ConfirmEmailException
import com.shadowparent.core.Currency
import com.shadowparent.core.Family
import com.shadowparent.core.Pin
import com.shadowparent.core.Policy
import com.shadowparent.core.Preset
import com.shadowparent.core.Repo
import com.shadowparent.core.Schedule
import com.shadowparent.core.TrustedClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.net.Uri
import com.shadowparent.core.Avatars
import com.shadowparent.core.ApiException
import com.shadowparent.core.AppRequest
import com.shadowparent.core.Member
import com.shadowparent.core.Task
import com.shadowparent.core.TaskMode

data class PairingUi(val childId: String, val code: String?, val error: Boolean)

class ParentVM(app: Application) : AndroidViewModel(app) {

    sealed interface Auth {
        data object Loading : Auth
        data object SignedOut : Auth
        data object NoFamily : Auth
        data class Failed(val msg: String) : Auth
        data object Ready : Auth
    }

    val auth = MutableStateFlow<Auth>(Auth.Loading)
    val family = MutableStateFlow<Family?>(null)
    val children = MutableStateFlow<List<Child>>(emptyList())
    val childrenLoaded = MutableStateFlow(false)
    val requests = MutableStateFlow<List<AppRequest>>(emptyList())
    val tasks = MutableStateFlow<List<Task>>(emptyList())
    val members = MutableStateFlow<List<Member>>(emptyList())
    private var rawKids: List<Child> = emptyList()
    val pairing = MutableStateFlow<PairingUi?>(null)
    val toast = MutableStateFlow<String?>(null)

    /** Family PIN gate. Reset when the app stays in the background for a while. */
    var unlocked by mutableStateOf(false)

    private val jobs = mutableListOf<Job>()
    private var uidNow: String? = null

    init {
        viewModelScope.launch {
            Repo.authFlow().collect { onUid(it) }
        }
    }

    private fun onUid(uid: String?) {
        jobs.forEach { it.cancel() }
        jobs.clear()
        uidNow = uid
        if (uid == null) {
            auth.value = Auth.SignedOut
            family.value = null
            children.value = emptyList()
            requests.value = emptyList()
            tasks.value = emptyList()
            members.value = emptyList()
            rawKids = emptyList()
            childrenLoaded.value = false
            unlocked = false
            return
        }
        auth.value = Auth.Loading
        viewModelScope.launch { loadFamily(uid) }
    }

    fun retry() {
        val u = uidNow ?: return
        auth.value = Auth.Loading
        viewModelScope.launch { loadFamily(u) }
    }

    private suspend fun loadFamily(uid: String) {
        try {
            val fid = Repo.findFamilyId(uid)
            if (fid == null) auth.value = Auth.NoFamily else startFamily(fid)
        } catch (e: ApiException) {
            // the saved login is no longer valid: go to the sign in screen instead of a dead end
            auth.value = if (e.code == "no_session") Auth.SignedOut else Auth.Failed(e.localizedMessage ?: "error")
        } catch (e: Exception) {
            auth.value = Auth.Failed(e.localizedMessage ?: "error")
        }
    }

    private fun startFamily(fid: String) {
        jobs += viewModelScope.launch {
            Repo.observeFamily(fid).collect {
                if (it == null && family.value != null) {
                    // this parent was removed from the family: start again from the family check
                    family.value = null
                    uidNow?.let { u -> onUid(u) }
                } else {
                    family.value = it
                }
            }
        }
        jobs += viewModelScope.launch {
            Repo.observeChildren(fid).collect {
                rawKids = it
                publishKids()
                childrenLoaded.value = true
            }
        }
        jobs += viewModelScope.launch {
            Repo.observeTasks(fid).collect {
                tasks.value = it
                publishKids()
            }
        }
        jobs += viewModelScope.launch {
            Repo.observeRequests(fid).collect { requests.value = it }
        }
        jobs += viewModelScope.launch {
            while (true) {
                try { Repo.syncClock(fid) } catch (e: Exception) { /* offline: keep device clock */ }
                delay(600_000L)
            }
        }
        auth.value = Auth.Ready
    }

    /** Children with their open tasks, so the lock state shown here matches the kid phone. */
    private fun publishKids() {
        val byKid = tasks.value.groupBy { it.childId }
        children.value = rawKids.map { it.copy(tasks = byKid[it.id] ?: emptyList()) }
    }

    private fun launchSafe(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: Exception) {
                toast.value = e.localizedMessage ?: "Error"
            }
        }
    }

    // ------------------------------------------------------------ account

    fun login(email: String, pw: String) = launchSafe { Repo.signIn(email.trim(), pw) }
    fun register(email: String, pw: String) = viewModelScope.launch {
        try {
            Repo.signUp(email.trim(), pw)
        } catch (e: ConfirmEmailException) {
            toast.value = getApplication<Application>().getString(R.string.confirm_email_sent)
        } catch (e: Exception) {
            toast.value = e.localizedMessage ?: "Error"
        }
    }
    fun signOut() = Repo.signOut()

    fun createFamily(name: String, pin: String, presets: List<Preset>) = launchSafe {
        val uid = Repo.uid ?: return@launchSafe
        val salt = Pin.newSalt()
        val hash = withContext(Dispatchers.Default) { Pin.hash(pin, salt) }
        val fid = Repo.createFamily(uid, name, salt, hash, presets)
        startFamily(fid)
        unlocked = true
    }

    fun joinFamily(code: String) = viewModelScope.launch {
        val app = getApplication<Application>()
        try {
            val fid = Repo.joinFamily(code)
            startFamily(fid)
            unlocked = true
        } catch (e: IllegalStateException) {
            toast.value = app.getString(
                when (e.message) {
                    "too_many" -> R.string.join_err_many
                    "already_member" -> R.string.join_err_member
                    else -> R.string.join_err_invalid
                }
            )
        } catch (e: Exception) {
            toast.value = e.localizedMessage ?: "Error"
        }
    }

    fun refreshMembers() = launchSafe {
        val f = family.value ?: return@launchSafe
        members.value = Repo.familyMembers(f.id)
    }

    fun regenCode() = launchSafe {
        val f = family.value ?: return@launchSafe
        family.value = f.copy(joinCode = Repo.regenJoinCode(f.id))
    }

    fun removeMember(m: Member) = launchSafe {
        val f = family.value ?: return@launchSafe
        Repo.removeMember(f.id, m.id)
        members.value = Repo.familyMembers(f.id)
    }

    fun giveTask(kidIds: List<String>, title: String, stars: Int, gems: Int, mode: TaskMode) = launchSafe {
        kidIds.forEach { Repo.giveTask(it, title, stars, gems, mode) }
        val f = family.value ?: return@launchSafe
        tasks.value = Repo.activeTasks(f.id)
        publishKids()
        toast.value = getApplication<Application>().getString(R.string.task_given)
    }

    fun decideTask(t: Task, approve: Boolean) = launchSafe {
        Repo.decideTask(t.id, approve)
        tasks.value = tasks.value.filter { it.id != t.id || !approve }
        val f = family.value ?: return@launchSafe
        tasks.value = Repo.activeTasks(f.id)
        publishKids()
    }

    fun cancelTask(t: Task) = launchSafe {
        Repo.cancelTask(t.id)
        tasks.value = tasks.value.filter { it.id != t.id }
        publishKids()
    }

    fun checkPin(pin: String): Boolean {
        val f = family.value ?: return false
        return f.pinHash.isEmpty() || Pin.verify(pin, f.pinSalt, f.pinHash)
    }

    fun saveFamily(name: String, starMin: Int, gemMin: Int, cap: Int, newPin: String?, presets: List<Preset>) =
        launchSafe {
            val f = family.value ?: return@launchSafe
            var salt = f.pinSalt
            var hash = f.pinHash
            if (!newPin.isNullOrEmpty()) {
                salt = Pin.newSalt()
                val s = salt
                hash = withContext(Dispatchers.Default) { Pin.hash(newPin, s) }
            }
            Repo.saveFamily(
                f.copy(
                    name = name, starMin = starMin, gemMin = gemMin, dailyCap = cap,
                    pinSalt = salt, pinHash = hash, presets = presets
                ),
                children.value
            )
        }

    // ------------------------------------------------------------ children / pairing

    fun addChild(name: String, emoji: String, birthDate: String?) = launchSafe {
        val f = family.value ?: return@launchSafe
        val id = Repo.createChild(f, name, emoji, birthDate)
        startPairing(id)
    }

    fun startPairing(childId: String) {
        val f = family.value ?: return
        pairing.value = PairingUi(childId, null, false)
        viewModelScope.launch {
            try {
                val code = Repo.createPairCode(f.id, childId)
                pairing.value = PairingUi(childId, code, false)
            } catch (e: Exception) {
                pairing.value = PairingUi(childId, null, true)
            }
        }
    }

    fun closePairing() {
        val p = pairing.value
        pairing.value = null
        val code = p?.code ?: return
        viewModelScope.launch { Repo.cleanPairCode(code) }
    }

    fun saveProfile(c: Child, name: String, emoji: String, birthDate: String?) =
        launchSafe { Repo.saveProfile(c.id, name, emoji, birthDate) }

    /** uri = picture from the gallery, null = remove the photo. */
    fun setAvatar(c: Child, uri: Uri?) = viewModelScope.launch {
        try {
            val app = getApplication<Application>()
            val data = if (uri != null) {
                try {
                    Avatars.encode(app, uri)
                } catch (e: Exception) {
                    toast.value = app.getString(R.string.photo_error)
                    return@launch
                }
            } else null
            Repo.setAvatar(c.id, data)
            if (data != null) toast.value = app.getString(R.string.photo_saved)
        } catch (e: Exception) {
            toast.value = e.localizedMessage ?: "Error"
        }
    }

    fun rename(c: Child, name: String, emoji: String) = launchSafe { Repo.renameChild(c.familyId, c.id, name, emoji) }
    fun unpair(c: Child) = launchSafe { Repo.unpairChild(c.familyId, c.id) }
    fun deleteChild(c: Child) = launchSafe { Repo.deleteChild(c.familyId, c.id) }

    // ------------------------------------------------------------ lock control

    fun decideApp(r: AppRequest, approve: Boolean) = launchSafe {
        Repo.decideApp(r.childId, r.pkg, approve)
        requests.value = requests.value.filter { it.id != r.id }
    }

    fun setCommand(c: Child, cmd: Command) = launchSafe { Repo.setCommand(c.familyId, c.id, cmd) }
    fun grant(c: Child, minutes: Int) = launchSafe { Repo.grantMinutes(c, minutes) }
    fun resetTime(c: Child) = launchSafe { Repo.setUnlockUntil(c.familyId, c.id, 0L) }

    fun unlockUntil(c: Child, hour: Int, minute: Int) = launchSafe {
        Repo.setUnlockUntil(c.familyId, c.id, Policy.nextOccurrence(hour, minute, TrustedClock.now()))
    }

    fun points(c: Child, cur: Currency, delta: Long, note: String) = launchSafe {
        Repo.adjustPoints(c, cur, delta, note)
    }

    fun saveSchedules(c: Child, list: List<Schedule>) = launchSafe { Repo.saveSchedules(c.familyId, c.id, list) }

    fun allowApp(c: Child, pkg: String, allowed: Boolean) = launchSafe {
        Repo.setAppAllowed(c.familyId, c.id, pkg, allowed)
    }
}
