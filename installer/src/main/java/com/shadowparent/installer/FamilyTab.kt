package com.shadowparent.installer

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shadowparent.core.Child
import com.shadowparent.core.Repo
import com.shadowparent.core.TrustedClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val CardBg = Color(0xFF2B2358)
private val MutedC = Color(0xFFB9B0E8)
private val Accent = Color(0xFF6C4DF6)
private val GreenC = Color(0xFF2EAD5B)
private val WarnC = Color(0xFFFFB74D)
private val BadC = Color(0xFFFF8A80)

const val KID_PKG = "com.shadowparent.kid"

/** "Keluarga" tab: sign in with the Shadow Parent account, see the phones of the family and update Shadow Kid remotely. */
@Composable
fun FamilyTab() {
    val uid by Repo.authFlow().collectAsState(initial = Repo.uid)
    if (uid == null) LoginForm() else FamilyList(uid.orEmpty())
}

@Composable
private fun LoginForm() {
    var email by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Log masuk dengan akaun Shadow Parent", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        Text("E-mel dan kata laluan yang sama seperti di Shadow Parent.", fontSize = 13.sp, color = MutedC)
        OutlinedTextField(
            value = email, onValueChange = { email = it }, singleLine = true,
            label = { Text("E-mel") }, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = pw, onValueChange = { pw = it }, singleLine = true,
            label = { Text("Kata laluan") }, visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        if (error != null) Text(error.orEmpty(), color = BadC, fontSize = 13.sp)
        FocusButton(if (busy) "Sila tunggu..." else "Log masuk", Accent, enabled = !busy && email.isNotBlank() && pw.isNotEmpty()) {
            busy = true
            error = null
            scope.launch {
                try {
                    Repo.signIn(email.trim(), pw)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.localizedMessage ?: "Gagal log masuk"
                }
                busy = false
            }
        }
    }
}

@Composable
private fun FamilyList(uid: String) {
    var kids by remember { mutableStateOf<List<Child>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val apps by Store.apps.collectAsState()
    val scope = rememberCoroutineScope()
    var asked by remember { mutableStateOf(setOf<String>()) }
    var info by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(uid) {
        try {
            val fid = Repo.findFamilyId(uid)
            if (fid == null) error = "Belum ada keluarga. Sediakan dahulu di Shadow Parent." else Repo.observeChildren(fid).collect { kids = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.localizedMessage ?: "Tak dapat muat keluarga"
        }
    }

    val latestKid = apps.firstOrNull { it.entry.pkg == KID_PKG }?.latest

    LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg).padding(14.dp)
            ) {
                Text("📱 Telefon ini", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text(Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + Build.MODEL, fontSize = 13.sp, color = MutedC)
                apps.filter { it.installed != null }.forEach {
                    Text("${it.entry.name}  ${it.installed}", fontSize = 12.sp, color = MutedC)
                }
            }
        }
        if (error != null) item { Text(error.orEmpty(), color = BadC, fontSize = 13.sp) }
        if (info != null) item { Text(info.orEmpty(), color = WarnC, fontSize = 13.sp) }
        val list = kids
        if (list == null && error == null) item { Text("Memuat telefon keluarga...", color = MutedC, fontSize = 13.sp) }
        items(list.orEmpty(), key = { it.id }) { c ->
            val needsUpdate = c.paired() && c.appVersion.isNotBlank() && latestKid != null && Versions.isNewer(latestKid, c.appVersion)
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text("${c.emoji} ${c.name}", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                if (!c.paired()) {
                    Text("Belum dipasangkan dengan telefon", fontSize = 13.sp, color = MutedC)
                } else {
                    Text(c.deviceName.ifBlank { "Telefon anak" }, fontSize = 13.sp, color = MutedC)
                    Text(seenText(c), fontSize = 12.sp, color = MutedC)
                    Text(
                        if (c.protection) "✅ Perlindungan aktif" else "⚠️ Perlindungan tidak aktif",
                        fontSize = 12.sp, color = if (c.protection) Color(0xFF7BE0A0) else BadC
                    )
                    Text(
                        "Shadow Kid ${c.appVersion.ifBlank { "?" }}" + if (latestKid != null) "  |  terkini ${Versions.show(latestKid)}" else "",
                        fontSize = 13.sp, color = if (needsUpdate) WarnC else Color(0xFF7BE0A0)
                    )
                    Spacer(Modifier.height(6.dp))
                    when {
                        c.id in asked || (needsUpdate && c.updateReq > 0 && TrustedClock.now() - c.updateReq < 10 * 60_000L) ->
                            Text("Permintaan dihantar. Telefon anak akan memuat turun dan menyiapkan kemas kini.", fontSize = 12.sp, color = WarnC)
                        needsUpdate -> FocusButton("Kemas kini Shadow Kid", GreenC) {
                            scope.launch {
                                try {
                                    Repo.requestKidUpdate(c.id)
                                    asked = asked + c.id
                                    info = null
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    info = "Gagal hantar permintaan: ${e.localizedMessage}"
                                }
                            }
                        }
                        latestKid != null && c.appVersion.isNotBlank() -> Text("Terkini", fontSize = 12.sp, color = Color(0xFF7BE0A0))
                    }
                }
            }
        }
        item {
            FocusButton("Log keluar", Color(0xFF4A3AA8)) { Repo.signOut() }
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun Child.paired() = deviceUid != null

private fun seenText(c: Child): String {
    if (c.lastSeen <= 0L) return "Belum pernah dilihat"
    val min = ((System.currentTimeMillis() - c.lastSeen) / 60_000L).coerceAtLeast(0L)
    return when {
        min < 1 -> "Dilihat sebentar tadi"
        min < 60 -> "Dilihat $min minit lalu"
        min < 1440 -> "Dilihat ${min / 60} jam lalu"
        else -> "Dilihat " + SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(c.lastSeen))
    }
}
