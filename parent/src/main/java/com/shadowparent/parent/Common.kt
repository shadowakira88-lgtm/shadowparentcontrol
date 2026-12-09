package com.shadowparent.parent

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shadowparent.core.Child
import com.shadowparent.core.Policy
import com.shadowparent.core.Reason
import com.shadowparent.core.TrustedClock
import com.shadowparent.core.fmtClock
import com.shadowparent.core.fmtDuration
import com.shadowparent.core.ui.ShadowGreen
import com.shadowparent.core.ui.ShadowRed
import kotlinx.coroutines.delay
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import androidx.core.content.ContextCompat
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.collectAsState

@Composable
fun nowTicker(period: Long = 15_000L): State<Long> =
    produceState(TrustedClock.now()) {
        while (true) {
            value = TrustedClock.now()
            delay(period)
        }
    }

/** Human text + colour for the child's current lock state. */
fun describeState(ctx: Context, c: Child, now: Long): Pair<String, Color> {
    val e = Policy.effective(c, now)
    return when (e.reason) {
        Reason.PARENT_LOCK -> ctx.getString(R.string.st_parent_lock) to ShadowRed
        Reason.PARENT_UNLOCK -> ctx.getString(R.string.st_parent_unlock) to ShadowGreen
        Reason.SCHEDULE -> ctx.getString(R.string.st_schedule, e.schedule?.label ?: "", fmtClock(e.untilMs)) to ShadowRed
        Reason.TIME_LEFT ->
            ctx.getString(R.string.st_time_left, fmtDuration(ctx, e.untilMs - now), fmtClock(e.untilMs)) to ShadowGreen
        Reason.NO_TIME -> ctx.getString(R.string.st_no_time) to ShadowRed
        Reason.TASK -> ctx.getString(R.string.st_task) to ShadowRed
        Reason.APP_LOCK, Reason.NEW_APP -> ctx.getString(R.string.st_app_lock) to ShadowRed
    }
}

@Composable
fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, actionLabel: String? = null, onAction: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            TextButton(onClick = onBack) { Text("←", style = MaterialTheme.typography.titleLarge) }
        } else {
            Spacer(Modifier.width(8.dp))
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f)
        )
        if (actionLabel != null) {
            TextButton(onClick = onAction) { Text(actionLabel, style = MaterialTheme.typography.titleLarge) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(title: String, initH: Int, initM: Int, onDismiss: () -> Unit, onOk: (Int, Int) -> Unit) {
    val st = rememberTimePickerState(initialHour = initH, initialMinute = initM, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { TimePicker(state = st) }
        },
        confirmButton = {
            TextButton(onClick = { onOk(st.hour, st.minute) }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

/** Give minutes now, or unlock until a clock time. */
@Composable
fun GrantDialog(onGrant: (Int) -> Unit, onUntil: (Int, Int) -> Unit, onDismiss: () -> Unit) {
    var custom by remember { mutableStateOf("") }
    var pickTime by remember { mutableStateOf(false) }
    if (pickTime) {
        TimeDialog(
            title = stringResource(R.string.unlock_until_title),
            initH = 20,
            initM = 0,
            onDismiss = { pickTime = false },
            onOk = { h, m ->
                onUntil(h, m)
                onDismiss()
            }
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.grant_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.grant_minutes))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(15, 30, 60, 120).forEach { m ->
                            FilledTonalButton(
                                onClick = {
                                    onGrant(m)
                                    onDismiss()
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
                            ) { Text("$m") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = custom,
                            onValueChange = { custom = it.filter { ch -> ch.isDigit() }.take(4) },
                            label = { Text(stringResource(R.string.grant_custom)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            enabled = (custom.toIntOrNull() ?: 0) > 0,
                            onClick = {
                                onGrant(custom.toInt())
                                onDismiss()
                            }
                        ) { Text(stringResource(R.string.give)) }
                    }
                    HorizontalDivider()
                    TextButton(onClick = { pickTime = true }) { Text(stringResource(R.string.unlock_until)) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

// ------------------------------------------------------------------ new app approvals

/** Cards for apps installed on a kid phone that wait for a decision. [childId] = null shows every child. */
@Composable
fun RequestCards(vm: ParentVM, childId: String?) {
    val list by vm.requests.collectAsState()
    val kids by vm.children.collectAsState()
    val shown = list.filter { childId == null || it.childId == childId }
    if (shown.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        shown.forEach { r ->
            val who = kids.firstOrNull { it.id == r.childId }?.name ?: ""
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("📲 " + stringResource(R.string.req_title), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.req_text, who, r.label.ifBlank { r.pkg }))
                    Text(r.pkg, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.decideApp(r, true) }) { Text(stringResource(R.string.req_approve)) }
                        OutlinedButton(onClick = { vm.decideApp(r, false) }) { Text(stringResource(R.string.req_reject)) }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ biometric

fun biometricAvailable(ctx: Context): Boolean = try {
    BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
} catch (e: Throwable) {
    false
}

fun promptBiometric(act: FragmentActivity, title: String, cancel: String, onOk: () -> Unit) {
    try {
        showBiometric(act, title, cancel, onOk)
    } catch (e: Throwable) {
        // the PIN keypad is always there
    }
}

private fun showBiometric(act: FragmentActivity, title: String, cancel: String, onOk: () -> Unit) {
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setNegativeButtonText(cancel)
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        .build()
    BiometricPrompt(act, ContextCompat.getMainExecutor(act), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onOk() }
    }).authenticate(info)
}

// ------------------------------------------------------------------ tasks

/** Tasks the kids say are done, waiting for a parent. */
@Composable
fun TaskCards(vm: ParentVM) {
    val list by vm.tasks.collectAsState()
    val kids by vm.children.collectAsState()
    val shown = list.filter { it.status == "done" }
    if (shown.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        shown.forEach { t ->
            val who = kids.firstOrNull { it.id == t.childId }?.name ?: ""
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("✅ " + stringResource(R.string.task_card_title), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.task_card_text, who, t.title))
                    Text(rewardText(t), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.decideTask(t, true) }) { Text(stringResource(R.string.task_approve)) }
                        OutlinedButton(onClick = { vm.decideTask(t, false) }) { Text(stringResource(R.string.task_not_done)) }
                    }
                }
            }
        }
    }
}

fun rewardText(t: com.shadowparent.core.Task): String =
    listOfNotNull(
        if (t.stars > 0) "+${t.stars} ⭐" else null,
        if (t.gems > 0) "+${t.gems} 💎" else null
    ).joinToString("  ")
