package com.shadowparent.parent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.shadowparent.core.Child
import com.shadowparent.core.Member
import com.shadowparent.core.Task
import com.shadowparent.core.TaskMode
import com.shadowparent.core.ui.ChildAvatar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.shadowparent.core.Currency
import com.shadowparent.core.Preset
import com.shadowparent.core.ui.LanguagePicker
import com.shadowparent.core.ui.SectionTitle
import com.shadowparent.core.ui.ShadowGreen
import com.shadowparent.core.ui.ShadowRed
import com.shadowparent.core.ui.UpdateCard

@Composable
fun SettingsScreen(vm: ParentVM, onBack: () -> Unit, onOpenChild: (String) -> Unit) {
    val fam by vm.family.collectAsState()
    val family = fam ?: return
    val ctx = LocalContext.current
    val members by vm.members.collectAsState()
    val kids by vm.children.collectAsState()
    val tasks by vm.tasks.collectAsState()
    var taskFor by remember { mutableStateOf<String?>(null) }
    var giveOpen by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Member?>(null) }
    var newCodeAsk by remember { mutableStateOf(false) }
    LaunchedEffect(family.id) { vm.refreshMembers() }

    var name by remember(family.id) { mutableStateOf(family.name) }
    var starMin by remember(family.id) { mutableStateOf(family.starMin.toString()) }
    var gemMin by remember(family.id) { mutableStateOf(family.gemMin.toString()) }
    var cap by remember(family.id) { mutableStateOf(family.dailyCap.toString()) }
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var presets by remember(family.id) { mutableStateOf(family.presets) }
    var pLabel by remember { mutableStateOf("") }
    var pAmount by remember { mutableStateOf("") }
    var pNegative by remember { mutableStateOf(false) }
    var pCur by remember { mutableStateOf(Currency.STAR) }

    val pinOk = pin.isEmpty() || (pin.length in 4..8 && pin == pin2)
    val ratesOk = (starMin.toIntOrNull() ?: 0) > 0 && (gemMin.toIntOrNull() ?: 0) > 0 && (cap.toIntOrNull() ?: -1) >= 0

    Column(Modifier.fillMaxSize()) {
        TopBar(stringResource(R.string.settings), onBack = onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text(stringResource(R.string.family_name)) },
                    singleLine = true, modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = family.joinCode, onValueChange = {}, readOnly = true,
                    label = { Text(stringResource(R.string.join_code_label)) },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp),
                    modifier = Modifier.width(136.dp)
                )
            }

            SectionTitle(stringResource(R.string.parents_title))
            members.forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "👤 " + m.email.ifBlank { "?" } + if (m.me) " " + stringResource(R.string.parent_you) else "",
                        modifier = Modifier.weight(1f)
                    )
                    if (!m.me) TextButton(onClick = { removing = m }) { Text("🗑") }
                }
            }
            Text(stringResource(R.string.parents_hint), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                val tight = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
                OutlinedButton(
                    onClick = {
                        val cm = ctx.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("code", family.joinCode))
                        Toast.makeText(ctx, ctx.getString(R.string.join_code_copied), Toast.LENGTH_SHORT).show()
                    },
                    contentPadding = tight, modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.code_copy), maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        val i = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, ctx.getString(R.string.code_share_text, family.joinCode))
                        }
                        ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    },
                    contentPadding = tight, modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.code_share), maxLines = 1) }
                OutlinedButton(
                    onClick = { newCodeAsk = true },
                    contentPadding = tight, modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.code_new), maxLines = 1) }
            }
            Button(
                enabled = kids.isNotEmpty(),
                onClick = { taskFor = null; giveOpen = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.give_task)) }
            Text(stringResource(R.string.tasks_title), fontWeight = FontWeight.Bold)
            if (tasks.isEmpty()) Text(stringResource(R.string.task_none), style = MaterialTheme.typography.bodySmall)
            tasks.forEach { t -> TaskRow(vm, t, kids.firstOrNull { it.id == t.childId }?.name ?: "") }

            SectionTitle(stringResource(R.string.kids_title))
            if (kids.isEmpty()) Text(stringResource(R.string.kids_empty), style = MaterialTheme.typography.bodySmall)
            kids.forEach { c ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onOpenChild(c.id) }.padding(vertical = 4.dp)
                ) {
                    ChildAvatar(c, 44.dp)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(c.name, fontWeight = FontWeight.Bold)
                        Text("⭐ ${c.stars}    💎 ${c.gems}", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { taskFor = c.id; giveOpen = true }) { Text("📝") }
                }
            }

            SectionTitle(stringResource(R.string.rates_title))
            Text(stringResource(R.string.rates_hint), style = MaterialTheme.typography.bodySmall)
            NumberField("⭐ 1 = … " + stringResource(R.string.minutes), starMin) { starMin = it }
            NumberField("💎 1 = … " + stringResource(R.string.minutes), gemMin) { gemMin = it }
            NumberField(stringResource(R.string.daily_cap), cap) { cap = it }
            Text(stringResource(R.string.cap_hint), style = MaterialTheme.typography.bodySmall)

            SectionTitle(stringResource(R.string.presets_title))
            presets.forEachIndexed { i, p ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        p.label + "  " + (if (p.amount > 0) "+" else "") + p.amount + (if (p.currency == Currency.STAR) " ⭐" else " 💎"),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { presets = presets.filterIndexed { j, _ -> j != i } }) { Text("🗑") }
                }
            }
            OutlinedTextField(
                value = pLabel, onValueChange = { pLabel = it },
                label = { Text(stringResource(R.string.preset_label)) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = !pNegative, onClick = { pNegative = false }, label = { Text("＋ " + stringResource(R.string.give)) })
                FilterChip(selected = pNegative, onClick = { pNegative = true }, label = { Text("－ " + stringResource(R.string.fine)) })
                FilterChip(selected = pCur == Currency.STAR, onClick = { pCur = Currency.STAR }, label = { Text("⭐") })
                FilterChip(selected = pCur == Currency.GEM, onClick = { pCur = Currency.GEM }, label = { Text("💎") })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = pAmount, onValueChange = { pAmount = it.filter { c -> c.isDigit() }.take(4) },
                    label = { Text(stringResource(R.string.amount)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true, modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    enabled = pLabel.isNotBlank() && (pAmount.toIntOrNull() ?: 0) > 0,
                    onClick = {
                        val a = pAmount.toInt()
                        presets = presets + Preset(pLabel.trim(), pCur, if (pNegative) -a else a)
                        pLabel = ""
                        pAmount = ""
                    }
                ) { Text(stringResource(R.string.add)) }
            }

            SectionTitle(stringResource(R.string.pin_change))
            OutlinedTextField(
                value = pin, onValueChange = { pin = it.filter { c -> c.isDigit() }.take(8) },
                label = { Text(stringResource(R.string.pin_new)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = pin2, onValueChange = { pin2 = it.filter { c -> c.isDigit() }.take(8) },
                label = { Text(stringResource(R.string.pin_repeat)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            if (!pinOk) Text(stringResource(R.string.pin_mismatch), color = ShadowRed)

            Button(
                enabled = name.isNotBlank() && pinOk && ratesOk,
                onClick = {
                    vm.saveFamily(
                        name.trim(),
                        starMin.toInt(), gemMin.toInt(), cap.toInt(),
                        if (pin.isEmpty()) null else pin,
                        presets
                    )
                    pin = ""
                    pin2 = ""
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.save)) }

            SectionTitle(stringResource(R.string.language))
            LanguagePicker()

            SectionTitle(stringResource(R.string.about))
            UpdateCard(
                repo = BuildConfig.GITHUB_REPO,
                asset = BuildConfig.UPDATE_ASSET,
                versionCode = BuildConfig.VERSION_CODE,
                versionName = BuildConfig.VERSION_NAME
            )

            SectionTitle(stringResource(R.string.account))
            OutlinedButton(onClick = { vm.unlocked = false }, modifier = Modifier.fillMaxWidth()) {
                Text("🔒 " + stringResource(R.string.lock_app))
            }
            OutlinedButton(onClick = { vm.signOut() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.sign_out), color = ShadowRed)
            }
            Text(
                stringResource(R.string.footer),
                style = MaterialTheme.typography.bodySmall,
                color = ShadowGreen,
                fontWeight = FontWeight.Medium
            )
        }
    }

    if (giveOpen) {
        GiveTaskDialog(
            kids = kids, presets = presets, preselect = taskFor,
            onGive = { ids, t, st, gm, md ->
                vm.giveTask(ids, t, st, gm, md)
                giveOpen = false
            },
            onDismiss = { giveOpen = false }
        )
    }
    removing?.let { m ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.parent_remove_q)) },
            text = { Text(m.email) },
            confirmButton = {
                TextButton(onClick = { vm.removeMember(m); removing = null }) {
                    Text(stringResource(R.string.remove), color = ShadowRed)
                }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
    if (newCodeAsk) {
        AlertDialog(
            onDismissRequest = { newCodeAsk = false },
            title = { Text(stringResource(R.string.code_new_q)) },
            confirmButton = {
                TextButton(onClick = { vm.regenCode(); newCodeAsk = false }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { newCodeAsk = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

@Composable
private fun TaskRow(vm: ParentVM, t: Task, who: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("📝 " + t.title, fontWeight = FontWeight.Bold)
            Text(
                who + "  ·  " + rewardText(t).ifBlank { "-" } + "  ·  " +
                    stringResource(if (t.mode == TaskMode.UNLOCK) R.string.task_mode_unlock else R.string.task_mode_reward),
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                stringResource(if (t.status == "done") R.string.task_status_done else R.string.task_status_open),
                style = MaterialTheme.typography.bodySmall,
                color = if (t.status == "done") ShadowGreen else MaterialTheme.colorScheme.onSurface
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.decideTask(t, true) }) {
                    Text(stringResource(if (t.status == "done") R.string.task_approve else R.string.task_mark_done))
                }
                if (t.status == "done") {
                    OutlinedButton(onClick = { vm.decideTask(t, false) }) { Text(stringResource(R.string.task_not_done)) }
                }
                TextButton(onClick = { vm.cancelTask(t) }) { Text(stringResource(R.string.task_cancel), color = ShadowRed) }
            }
        }
    }
}

@Composable
private fun GiveTaskDialog(
    kids: List<Child>,
    presets: List<Preset>,
    preselect: String?,
    onGive: (List<String>, String, Int, Int, TaskMode) -> Unit,
    onDismiss: () -> Unit
) {
    var chosen by remember { mutableStateOf(if (preselect != null) setOf(preselect) else kids.map { it.id }.toSet()) }
    var title by remember { mutableStateOf("") }
    var stars by remember { mutableStateOf("") }
    var gems by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(TaskMode.REWARD) }
    val s = stars.toIntOrNull() ?: 0
    val g = gems.toIntOrNull() ?: 0
    val ok = chosen.isNotEmpty() && title.isNotBlank() && (mode == TaskMode.UNLOCK || s + g > 0)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.give_task)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.task_for), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    kids.forEach { k ->
                        FilterChip(
                            selected = k.id in chosen,
                            onClick = { chosen = if (k.id in chosen) chosen - k.id else chosen + k.id },
                            label = { Text(k.name) }
                        )
                    }
                }
                val good = presets.filter { it.amount > 0 }
                if (good.isNotEmpty()) {
                    Text(stringResource(R.string.task_quick), style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        good.forEach { p ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    title = p.label
                                    stars = if (p.currency == Currency.STAR) p.amount.toString() else ""
                                    gems = if (p.currency == Currency.GEM) p.amount.toString() else ""
                                },
                                label = { Text(p.label + " +" + p.amount + if (p.currency == Currency.STAR) "⭐" else "💎") }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = title, onValueChange = { title = it.take(120) },
                    label = { Text(stringResource(R.string.task_name)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = stars, onValueChange = { stars = it.filter { c -> c.isDigit() }.take(4) },
                        label = { Text("⭐") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = gems, onValueChange = { gems = it.filter { c -> c.isDigit() }.take(4) },
                        label = { Text("💎") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = mode == TaskMode.UNLOCK, onClick = { mode = TaskMode.UNLOCK },
                        label = { Text(stringResource(R.string.task_mode_unlock)) }
                    )
                    FilterChip(
                        selected = mode == TaskMode.REWARD, onClick = { mode = TaskMode.REWARD },
                        label = { Text(stringResource(R.string.task_mode_reward)) }
                    )
                }
                Text(
                    stringResource(if (mode == TaskMode.UNLOCK) R.string.task_unlock_hint else R.string.task_reward_hint),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = { onGive(kids.map { it.id }.filter { it in chosen }, title.trim(), s, g, mode) }) {
                Text(stringResource(R.string.give))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun NumberField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { c -> c.isDigit() }.take(5)) },
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}
