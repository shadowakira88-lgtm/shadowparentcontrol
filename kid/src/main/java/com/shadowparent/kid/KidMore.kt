package com.shadowparent.kid

import android.app.admin.DevicePolicyManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shadowparent.core.Child
import com.shadowparent.core.Pin
import com.shadowparent.core.Repo
import com.shadowparent.core.TrustedClock
import com.shadowparent.core.ui.LanguagePicker
import com.shadowparent.core.ui.PinPad
import com.shadowparent.core.ui.SectionTitle
import com.shadowparent.core.ui.ShadowGreen
import com.shadowparent.core.ui.ShadowRed
import com.shadowparent.core.ui.UpdateCard
import kotlin.random.Random

// ------------------------------------------------------------------ games hub

@Composable
fun GamesScreen(c: Child, onBack: () -> Unit, onQuiz: () -> Unit) {
    val ctx = LocalContext.current
    val linked = remember { Games.linked(ctx) }
    Column(Modifier.fillMaxSize()) {
        KidTopBar(stringResource(R.string.play_earn), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.earn_info, Repo.earnRoom(c)), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onQuiz, modifier = Modifier.fillMaxWidth().height(64.dp)) {
                Text("🧮 " + stringResource(R.string.game_math), fontSize = 18.sp)
            }
            linked.forEach { g ->
                OutlinedButton(
                    onClick = { try { ctx.startActivity(g.intent) } catch (e: Exception) { /* app removed */ } },
                    modifier = Modifier.fillMaxWidth().height(64.dp)
                ) { Text("🎮 " + g.label, fontSize = 18.sp) }
            }
            if (linked.isEmpty()) {
                Text(stringResource(R.string.games_more_soon), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// ------------------------------------------------------------------ built-in maths quiz (Year 1 level)

private data class Q(val text: String, val answer: Int, val options: List<Int>)

private fun makeQuiz(level: Int): List<Q> {
    val max = when (level) {
        1 -> 10
        2 -> 20
        else -> 100
    }
    return List(10) {
        val a = Random.nextInt(0, max + 1)
        val add = Random.nextBoolean()
        val b: Int
        val ans: Int
        val text: String
        if (add) {
            b = Random.nextInt(0, max - a + 1)
            ans = a + b
            text = "$a + $b = ?"
        } else {
            b = Random.nextInt(0, a + 1)
            ans = a - b
            text = "$a − $b = ?"
        }
        val opts = mutableSetOf(ans)
        while (opts.size < 4) {
            opts.add((ans + Random.nextInt(-5, 6)).coerceAtLeast(0))
        }
        Q(text, ans, opts.toList().shuffled())
    }
}

@Composable
fun MathQuiz(c: Child, onBack: () -> Unit) {
    var level by remember { mutableIntStateOf(0) }
    var round by remember { mutableIntStateOf(0) }
    var idx by remember { mutableIntStateOf(0) }
    var score by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<Int?>(null) }
    var granted by remember { mutableStateOf<Int?>(null) }
    val questions = remember(level, round) { if (level == 0) emptyList<Q>() else makeQuiz(level) }
    val finished = level != 0 && idx >= 10

    LaunchedEffect(finished, round) {
        if (finished && granted == null) {
            granted = if (score >= 8) Repo.earn(c, 1, "builtin-math", "Math $score/10") else 0
        }
    }

    Column(Modifier.fillMaxSize()) {
        KidTopBar(stringResource(R.string.game_math), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (level == 0) {
                Text(stringResource(R.string.quiz_pick_level), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.quiz_rule), textAlign = TextAlign.Center)
                listOf(1 to R.string.quiz_l1, 2 to R.string.quiz_l2, 3 to R.string.quiz_l3).forEach { (l, label) ->
                    Button(onClick = { level = l }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text(stringResource(label), fontSize = 18.sp)
                    }
                }
            } else if (!finished) {
                val q = questions[idx]
                Text(stringResource(R.string.quiz_progress, idx + 1, 10), style = MaterialTheme.typography.bodyMedium)
                Text(q.text, fontSize = 44.sp, fontWeight = FontWeight.Bold)
                q.options.forEach { o ->
                    val p = picked
                    val bg = when {
                        p == null -> MaterialTheme.colorScheme.primary
                        o == q.answer -> ShadowGreen
                        o == p -> ShadowRed
                        else -> Color.Gray
                    }
                    Button(
                        enabled = p == null,
                        onClick = {
                            picked = o
                            if (o == q.answer) score++
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = bg, disabledContainerColor = bg),
                        modifier = Modifier.fillMaxWidth().height(60.dp)
                    ) { Text("$o", fontSize = 24.sp) }
                }
                if (picked != null) {
                    Button(onClick = { picked = null; idx++ }) { Text(stringResource(R.string.quiz_next)) }
                }
            } else {
                Text("🎉", fontSize = 64.sp)
                Text(stringResource(R.string.quiz_score, score, 10), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                val g = granted
                if (g == null) {
                    Text("…")
                } else if (g > 0) {
                    Text("+$g ⭐", fontSize = 36.sp, fontWeight = FontWeight.Bold, color = ShadowGreen)
                } else if (score >= 8) {
                    Text(stringResource(R.string.quiz_cap_reached), textAlign = TextAlign.Center)
                } else {
                    Text(stringResource(R.string.quiz_try_again), textAlign = TextAlign.Center)
                }
                Button(onClick = {
                    idx = 0; score = 0; picked = null; granted = null; round++
                }) { Text(stringResource(R.string.quiz_again)) }
                OutlinedButton(onClick = onBack) { Text(stringResource(R.string.back)) }
            }
        }
    }
}

// ------------------------------------------------------------------ parent corner (PIN protected)

@Composable
fun ParentCorner(c: Child, onBack: () -> Unit) {
    var ok by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val wrong = stringResource(R.string.pin_wrong)

    if (!ok) {
        Column(Modifier.fillMaxSize()) {
            KidTopBar(stringResource(R.string.parent_corner), onBack)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PinPad(
                    title = stringResource(R.string.pin_enter),
                    error = error,
                    onSubmit = { p ->
                        if (Pin.verify(p, c.pinSalt, c.pinHash)) {
                            error = null
                            ok = true
                            val prefs = KidApp.instance.prefs
                            prefs.parentSessionUntil = maxOf(prefs.parentSessionUntil, TrustedClock.now() + 10 * 60_000L)
                        } else {
                            error = wrong
                        }
                    }
                )
            }
        }
        return
    }
    ParentPanel(onBack)
}

@Composable
private fun SetupRow(
    done: Boolean,
    title: String,
    desc: String,
    action: String,
    extraAction: String? = null,
    onExtra: () -> Unit = {},
    onFix: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (done) Color(0xFFDDF5E6) else Color(0xFFFFF3CD))
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text((if (done) "✅ " else "⚠️ ") + title, fontWeight = FontWeight.Bold)
            Text(desc, style = MaterialTheme.typography.bodySmall)
            if (!done) {
                Button(onClick = onFix) { Text(action) }
                if (extraAction != null) TextButton(onClick = onExtra) { Text(extraAction) }
            }
        }
    }
}

private fun safeStart(ctx: Context, i: Intent) {
    try {
        ctx.startActivity(i)
    } catch (e: ActivityNotFoundException) {
        // setting not available on this phone
    }
}

@Composable
private fun ParentPanel(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    var confirmUnpair by remember { mutableStateOf(false) }
    val acc = tick >= 0 && Permissions.accessibilityOn(ctx)
    val admin = tick >= 0 && Permissions.adminActive(ctx)
    val battery = tick >= 0 && Permissions.batteryOk(ctx)
    val prefs = KidApp.instance.prefs

    Column(Modifier.fillMaxSize()) {
        KidTopBar(stringResource(R.string.parent_corner), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(stringResource(R.string.parent_session_info), style = MaterialTheme.typography.bodySmall)

            SectionTitle(stringResource(R.string.protection_title))
            // Order matters: device admin and battery first, accessibility last (it starts blocking Settings).
            SetupRow(admin, stringResource(R.string.setup_admin), stringResource(R.string.setup_admin_desc), stringResource(R.string.activate)) {
                val i = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(ctx, KidAdminReceiver::class.java))
                i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, ctx.getString(R.string.admin_explain))
                safeStart(ctx, i)
            }
            SetupRow(battery, stringResource(R.string.setup_battery), stringResource(R.string.setup_battery_desc), stringResource(R.string.activate)) {
                try {
                    ctx.startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                    )
                } catch (e: Exception) {
                    safeStart(ctx, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
            SetupRow(
                acc, stringResource(R.string.setup_access), stringResource(R.string.setup_access_desc), stringResource(R.string.activate),
                extraAction = stringResource(R.string.open_app_info),
                onExtra = {
                    safeStart(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                }
            ) {
                safeStart(ctx, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }

            SectionTitle(stringResource(R.string.session_title))
            Text(stringResource(R.string.session_desc), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 60, 120).forEach { m ->
                    OutlinedButton(
                        onClick = { prefs.parentSessionUntil = TrustedClock.now() + m * 60_000L },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)
                    ) { Text("$m") }
                }
            }
            TextButton(onClick = { prefs.parentSessionUntil = 0L }) { Text(stringResource(R.string.session_end)) }

            SectionTitle(stringResource(R.string.language))
            LanguagePicker()

            SectionTitle(stringResource(R.string.about))
            UpdateCard(
                repo = BuildConfig.GITHUB_REPO,
                asset = BuildConfig.UPDATE_ASSET,
                versionCode = BuildConfig.VERSION_CODE,
                versionName = BuildConfig.VERSION_NAME
            )

            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { confirmUnpair = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.unpair_device), color = ShadowRed)
            }
        }
    }
    if (confirmUnpair) {
        AlertDialog(
            onDismissRequest = { confirmUnpair = false },
            text = { Text(stringResource(R.string.unpair_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnpair = false
                    KidApp.instance.unpairLocal()
                }) { Text(stringResource(R.string.yes)) }
            },
            dismissButton = { TextButton(onClick = { confirmUnpair = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}
