package com.shadowparent.kid

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shadowparent.core.Child
import com.shadowparent.core.Currency
import com.shadowparent.core.LedgerEntry
import com.shadowparent.core.Policy
import com.shadowparent.core.Reason
import com.shadowparent.core.TaskMode
import com.shadowparent.core.Repo
import com.shadowparent.core.TrustedClock
import com.shadowparent.core.fmtClock
import com.shadowparent.core.fmtDateTime
import com.shadowparent.core.fmtDuration
import com.shadowparent.core.ui.LanguagePicker
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.shadowparent.core.School
import com.shadowparent.core.ui.ChildAvatar

@Composable
fun KidRoot() {
    val paired by KidApp.paired.collectAsState()
    if (!paired) PairScreen() else KidMain()
}

@Composable
fun KidTopBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text("←", style = MaterialTheme.typography.titleLarge) }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

// ------------------------------------------------------------------ pairing

@Composable
fun PairScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val deviceName = (Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + Build.MODEL).trim()
    val errInvalid = stringResource(R.string.pair_err_invalid)
    val errExpired = stringResource(R.string.pair_err_expired)
    val errGeneric = stringResource(R.string.pair_err_generic)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(Modifier.height(24.dp))
        Text("⭐", fontSize = 72.sp)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.pair_intro), textAlign = TextAlign.Center)
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) },
            label = { Text(stringResource(R.string.pair_code)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            textStyle = MaterialTheme.typography.headlineSmall.copy(textAlign = TextAlign.Center, letterSpacing = 6.sp),
            modifier = Modifier.fillMaxWidth()
        )
        if (error != null) Text(error ?: "", color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        Button(
            enabled = code.length == 6 && !busy,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            onClick = {
                busy = true
                error = null
                scope.launch {
                    try {
                        val r = Repo.claimPair(code, deviceName)
                        KidApp.instance.onPaired(r)
                    } catch (e: Exception) {
                        error = when (e.message) {
                            "code_invalid" -> errInvalid
                            "code_expired" -> errExpired
                            else -> errGeneric
                        }
                    }
                    busy = false
                }
            }
        ) {
            if (busy) CircularProgressIndicator(Modifier.height(24.dp), strokeWidth = 2.dp, color = Color.White)
            else Text(stringResource(R.string.pair_btn))
        }
        Spacer(Modifier.height(8.dp))
        LanguagePicker()
        Text(ctx.getString(R.string.pair_device, deviceName), style = MaterialTheme.typography.bodySmall)
    }
}

// ------------------------------------------------------------------ main shell

@Composable
fun KidMain() {
    val child by KidApp.child.collectAsState()
    var page by rememberSaveable { mutableStateOf("home") }
    BackHandler(enabled = page != "home") { page = "home" }
    val c = child
    if (c == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    when (page) {
        "games" -> GamesScreen(c, onBack = { page = "home" }, onQuiz = { page = "quiz" })
        "quiz" -> MathQuiz(c, onBack = { page = "games" })
        "history" -> HistoryScreen(c, onBack = { page = "home" })
        "parent" -> ParentCorner(c, onBack = { page = "home" })
        else -> KidHome(c, go = { page = it })
    }
}

private fun countdown(ms: Long): String {
    val s = (ms / 1000L).coerceAtLeast(0L)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

@Composable
fun KidHome(c: Child, go: (String) -> Unit) {
    val ctx = LocalContext.current
    val now by produceState(TrustedClock.now()) {
        while (true) {
            value = TrustedClock.now()
            delay(1000L)
        }
    }
    val e = Policy.effective(c, now)
    var redeem by remember { mutableStateOf(false) }
    var protectionOk by remember { mutableStateOf(Permissions.protectionOk(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { protectionOk = Permissions.protectionOk(ctx) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val homeCtx = LocalContext.current
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChildAvatar(c, 72.dp)
            Column {
                Text(
                    stringResource(R.string.hello, c.name),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                School.summary(homeCtx, c.birthDate)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = if (e.locked) Color(0xFFFBE3E1) else Color(0xFFDDF5E6))
        ) {
            Column(Modifier.padding(20.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (!e.locked) {
                    Text("🔓", fontSize = 48.sp)
                    Text(stringResource(R.string.can_play), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    if (e.reason == Reason.TIME_LEFT) {
                        Text(countdown(e.untilMs - now), fontSize = 38.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.time_left_until, fmtClock(e.untilMs)))
                    } else {
                        Text(stringResource(R.string.free_by_parent))
                    }
                } else {
                    Text("🔒", fontSize = 48.sp)
                    Text(stringResource(R.string.locked_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    val why = when (e.reason) {
                        Reason.PARENT_LOCK -> stringResource(R.string.reason_parent)
                        Reason.TASK -> stringResource(R.string.reason_task)
                        Reason.SCHEDULE -> stringResource(R.string.reason_schedule, e.schedule?.label ?: "", fmtClock(e.untilMs))
                        else -> stringResource(R.string.reason_no_time)
                    }
                    Text(why, textAlign = TextAlign.Center)
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("⭐", fontSize = 40.sp)
                    Text("${c.stars}", fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.star))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("💎", fontSize = 40.sp)
                    Text("${c.gems}", fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.gem))
                }
            }
        }
        TasksCard(c)
        Button(onClick = { redeem = true }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("🕒 " + stringResource(R.string.redeem), fontSize = 18.sp)
        }
        Button(onClick = { go("games") }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("🎮 " + stringResource(R.string.play_earn), fontSize = 18.sp)
        }
        OutlinedButton(onClick = { go("history") }, modifier = Modifier.fillMaxWidth()) {
            Text("📜 " + stringResource(R.string.history))
        }
        Text(
            stringResource(R.string.earn_info, Repo.earnRoom(c)),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
        if (!protectionOk) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3CD))) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("⚠️ " + stringResource(R.string.setup_needed), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.setup_needed_desc), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { go("parent") }) { Text(stringResource(R.string.open_parent_corner)) }
                }
            }
        }
        TextButton(onClick = { go("parent") }, modifier = Modifier.fillMaxWidth()) {
            Text("👨‍👩‍👧 " + stringResource(R.string.parent_corner))
        }
    }
    if (redeem) RedeemDialog(c) { redeem = false }
}

@Composable
fun TasksCard(c: Child) {
    if (c.tasks.isEmpty()) return
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var sent by remember { mutableStateOf(setOf<String>()) }
    val okMsg = stringResource(R.string.task_sent)
    val failMsg = stringResource(R.string.task_fail)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("📝 " + stringResource(R.string.tasks_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            c.tasks.forEach { t ->
                val waiting = t.status == "done" || t.id in sent
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t.title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    val reward = listOfNotNull(
                        if (t.stars > 0) "+${t.stars} ⭐" else null,
                        if (t.gems > 0) "+${t.gems} 💎" else null
                    ).joinToString("   ")
                    if (reward.isNotEmpty()) Text(reward, fontSize = 16.sp)
                    Text(
                        stringResource(if (t.mode == TaskMode.UNLOCK) R.string.task_unlock_tag else R.string.task_reward_tag),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (waiting) {
                        Text(stringResource(R.string.task_waiting), fontWeight = FontWeight.Medium)
                    } else {
                        Button(onClick = {
                            scope.launch {
                                try {
                                    if (Repo.kidTaskDone(c.id, t.id)) {
                                        sent = sent + t.id
                                        Toast.makeText(ctx, okMsg, Toast.LENGTH_SHORT).show()
                                        KidApp.instance.kickSync()
                                    } else {
                                        Toast.makeText(ctx, failMsg, Toast.LENGTH_SHORT).show()
                                    }
                                } catch (e: Exception) {
                                    Toast.makeText(ctx, failMsg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) { Text(stringResource(R.string.task_done_btn)) }
                    }
                }
            }
        }
    }
}

@Composable
fun RedeemDialog(c: Child, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var cur by remember { mutableStateOf(Currency.STAR) }
    var n by remember { mutableIntStateOf(1) }
    val bal = if (cur == Currency.STAR) c.stars else c.gems
    val per = if (cur == Currency.STAR) c.starMin else c.gemMin
    val done = stringResource(R.string.redeem_done)
    val notEnough = stringResource(R.string.redeem_not_enough)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.redeem)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = cur == Currency.STAR, onClick = { cur = Currency.STAR; n = 1 }, label = { Text("⭐ ${c.stars}") })
                    FilterChip(selected = cur == Currency.GEM, onClick = { cur = Currency.GEM; n = 1 }, label = { Text("💎 ${c.gems}") })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    OutlinedButton(onClick = { if (n > 1) n-- }) { Text("−", fontSize = 20.sp) }
                    Text("$n", fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { if (n < bal) n++ }) { Text("+", fontSize = 20.sp) }
                }
                Text("= " + fmtDuration(ctx, n.toLong() * per * 60_000L), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                if (bal <= 0) Text(stringResource(R.string.redeem_none), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(
                enabled = bal >= n && n >= 1,
                onClick = {
                    try {
                        Repo.redeem(c, cur, n)
                        Toast.makeText(ctx, done, Toast.LENGTH_SHORT).show()
                        onDismiss()
                    } catch (e: Exception) {
                        Toast.makeText(ctx, notEnough, Toast.LENGTH_SHORT).show()
                    }
                }
            ) { Text(stringResource(R.string.redeem_do)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

// ------------------------------------------------------------------ history

@Composable
fun HistoryScreen(c: Child, onBack: () -> Unit) {
    val ledger by produceState(emptyList<LedgerEntry>(), c.id) {
        Repo.observeLedger(c.familyId, c.id).collect { value = it }
    }
    Column(Modifier.fillMaxSize()) {
        KidTopBar(stringResource(R.string.history), onBack)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(ledger, key = { it.id }) { e ->
                val kind = when (e.kind) {
                    "EARN" -> stringResource(R.string.kind_earn)
                    "REDEEM" -> stringResource(R.string.kind_redeem)
                    "REWARD" -> stringResource(R.string.kind_reward)
                    "FINE" -> stringResource(R.string.kind_fine)
                    else -> e.kind
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(kind, fontWeight = FontWeight.Bold)
                        Text(e.note + " · " + fmtDateTime(e.at), style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        (if (e.amount > 0) "+" else "") + e.amount + (if (e.currency == Currency.STAR) " ⭐" else " 💎"),
                        fontWeight = FontWeight.Bold,
                        color = if (e.amount > 0) Color(0xFF2E9E5B) else Color(0xFFD9473F)
                    )
                }
            }
        }
    }
}
