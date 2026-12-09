package com.shadowparent.parent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shadowparent.core.Child
import com.shadowparent.core.Command
import com.shadowparent.core.Currency
import com.shadowparent.core.LedgerEntry
import com.shadowparent.core.Repo
import com.shadowparent.core.Schedule
import com.shadowparent.core.fmtDateTime
import com.shadowparent.core.fmtHm
import com.shadowparent.core.ui.SectionTitle
import com.shadowparent.core.ui.ShadowGreen
import com.shadowparent.core.ui.ShadowPurple
import com.shadowparent.core.ui.ShadowRed
import java.util.UUID
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.shadowparent.core.School
import com.shadowparent.core.ui.BirthDateButton
import com.shadowparent.core.ui.ChildAvatar
import com.shadowparent.core.ui.SchoolInfo

@Composable
fun ChildScreen(vm: ParentVM, cid: String, onBack: () -> Unit) {
    val children by vm.children.collectAsState()
    val loaded by vm.childrenLoaded.collectAsState()
    val c = children.firstOrNull { it.id == cid }
    if (c == null) {
        if (loaded) LaunchedEffect(Unit) { onBack() }
        Centered { CircularProgressIndicator() }
        return
    }
    val now by nowTicker()
    var tab by rememberSaveable { mutableStateOf(0) }
    val tabs = listOf(R.string.tab_control, R.string.tab_points, R.string.tab_schedule, R.string.tab_apps, R.string.tab_manage)
    Column(Modifier.fillMaxSize()) {
        TopBar("${c.emoji} ${c.name}", onBack = onBack)
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            tabs.forEachIndexed { i, r ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(r)) })
            }
        }
        when (tab) {
            0 -> ControlTab(vm, c, now)
            1 -> PointsTab(vm, c)
            2 -> ScheduleTab(vm, c)
            3 -> AppsTab(vm, c)
            else -> ManageTab(vm, c)
        }
    }
}

// ------------------------------------------------------------------ control

@Composable
private fun CmdButton(label: String, selected: Boolean, color: Color, modifier: Modifier, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = color), modifier = modifier) {
            Text(label)
        }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier) { Text(label) }
    }
}

@Composable
fun ControlTab(vm: ParentVM, c: Child, now: Long) {
    val ctx = LocalContext.current
    var grant by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val (txt, col) = describeState(ctx, c, now)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.state_now), style = MaterialTheme.typography.labelMedium)
                Text(txt, color = col, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
        }
        RequestCards(vm, c.id)
        if (!c.paired) {
            Text(stringResource(R.string.not_paired))
            Button(onClick = { vm.startPairing(c.id) }) { Text(stringResource(R.string.pair_code_btn)) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                CmdButton("🔒 " + stringResource(R.string.lock_now), c.command == Command.LOCKED, ShadowRed, Modifier.weight(1f)) {
                    vm.setCommand(c, Command.LOCKED)
                }
                CmdButton("🔓 " + stringResource(R.string.unlock_now), c.command == Command.UNLOCKED, ShadowGreen, Modifier.weight(1f)) {
                    vm.setCommand(c, Command.UNLOCKED)
                }
                CmdButton("🔄 " + stringResource(R.string.auto_mode), c.command == Command.AUTO, ShadowPurple, Modifier.weight(1f)) {
                    vm.setCommand(c, Command.AUTO)
                }
            }
            CmdButton("🔐 " + stringResource(R.string.lock_apps), c.command == Command.APPLOCK, ShadowRed, Modifier.fillMaxWidth()) {
                vm.setCommand(c, Command.APPLOCK)
            }
            Text(stringResource(R.string.cmd_hint), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.cmd_hint_apps), style = MaterialTheme.typography.bodySmall)

            SectionTitle(stringResource(R.string.timer_title))
            Button(onClick = { grant = true }, modifier = Modifier.fillMaxWidth()) {
                Text("⏱ " + stringResource(R.string.grant_title))
            }
            if (c.unlockUntil > now) {
                TextButton(onClick = { vm.resetTime(c) }) { Text(stringResource(R.string.reset_time)) }
            }

            SectionTitle(stringResource(R.string.device_title))
            Text(c.deviceName.ifEmpty { "-" })
            Text(lastSeenText(ctx, c), style = MaterialTheme.typography.bodySmall)
            if (c.protection) {
                Text("✅ " + stringResource(R.string.protection_on), color = ShadowGreen)
            } else {
                Text("⚠️ " + stringResource(R.string.protection_off), color = ShadowRed)
            }
            if (c.appVersion.isNotEmpty()) {
                Text(stringResource(R.string.kid_version, c.appVersion), style = MaterialTheme.typography.bodySmall)
            }
            val earned = if (c.earnDay.isNotEmpty()) c.earnToday else 0L
            Text(stringResource(R.string.earned_today, earned, c.dailyCap), style = MaterialTheme.typography.bodySmall)
        }
    }
    if (grant) {
        GrantDialog(
            onGrant = { vm.grant(c, it) },
            onUntil = { h, m -> vm.unlockUntil(c, h, m) },
            onDismiss = { grant = false }
        )
    }
}

// ------------------------------------------------------------------ points

private fun icon(cur: Currency) = if (cur == Currency.STAR) "⭐" else "💎"

@Composable
fun PointsTab(vm: ParentVM, c: Child) {
    val family by vm.family.collectAsState()
    val ledger by produceState(emptyList<LedgerEntry>(), c.id) {
        Repo.observeLedger(c.familyId, c.id).collect { value = it }
    }
    var cur by remember { mutableStateOf(Currency.STAR) }
    var amt by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val amount = amt.toLongOrNull() ?: 0L

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Text("⭐ ${c.stars}    💎 ${c.gems}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        item { SectionTitle(stringResource(R.string.quick_actions)) }
        items(family?.presets ?: emptyList()) { p ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(p.label, modifier = Modifier.weight(1f))
                Text(
                    (if (p.amount > 0) "+" else "") + "${p.amount} ${icon(p.currency)}",
                    fontWeight = FontWeight.Bold,
                    color = if (p.amount > 0) ShadowGreen else ShadowRed,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Button(onClick = { vm.points(c, p.currency, p.amount.toLong(), p.label) }) {
                    Text(stringResource(if (p.amount > 0) R.string.give else R.string.fine))
                }
            }
        }
        item { SectionTitle(stringResource(R.string.custom_points)) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = cur == Currency.STAR, onClick = { cur = Currency.STAR }, label = { Text("⭐ " + stringResource(R.string.star)) })
                    FilterChip(selected = cur == Currency.GEM, onClick = { cur = Currency.GEM }, label = { Text("💎 " + stringResource(R.string.gem)) })
                }
                OutlinedTextField(
                    value = amt, onValueChange = { amt = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text(stringResource(R.string.amount)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note, onValueChange = { note = it },
                    label = { Text(stringResource(R.string.note)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = amount > 0,
                        onClick = {
                            vm.points(c, cur, amount, note.ifBlank { "-" })
                            amt = ""
                            note = ""
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ShadowGreen)
                    ) { Text("➕ " + stringResource(R.string.give)) }
                    Button(
                        enabled = amount > 0,
                        onClick = {
                            vm.points(c, cur, -amount, note.ifBlank { "-" })
                            amt = ""
                            note = ""
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ShadowRed)
                    ) { Text("➖ " + stringResource(R.string.fine)) }
                }
            }
        }
        item { SectionTitle(stringResource(R.string.history)) }
        items(ledger, key = { it.id }) { e -> LedgerRow(e) }
    }
}

@Composable
fun LedgerRow(e: LedgerEntry) {
    val kind = when (e.kind) {
        "EARN" -> stringResource(R.string.kind_earn)
        "REDEEM" -> stringResource(R.string.kind_redeem)
        "REWARD" -> stringResource(R.string.kind_reward)
        "FINE" -> stringResource(R.string.kind_fine)
        else -> e.kind
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(kind, fontWeight = FontWeight.Bold)
            Text(
                e.note + " · " + fmtDateTime(e.at),
                style = MaterialTheme.typography.bodySmall
            )
        }
        Text(
            (if (e.amount > 0) "+" else "") + "${e.amount} ${icon(e.currency)}",
            fontWeight = FontWeight.Bold,
            color = if (e.amount > 0) ShadowGreen else ShadowRed
        )
    }
}

// ------------------------------------------------------------------ schedules

@Composable
fun ScheduleTab(vm: ParentVM, c: Child) {
    var editing by remember { mutableStateOf<Schedule?>(null) }
    var adding by remember { mutableStateOf(false) }
    val dayNames = stringArrayResource(R.array.day_short)
    val everyDay = stringResource(R.string.every_day)

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { Text(stringResource(R.string.schedule_intro), style = MaterialTheme.typography.bodyMedium) }
        item {
            Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                Text("➕ " + stringResource(R.string.add_schedule))
            }
        }
        items(c.schedules, key = { it.id }) { s ->
            Card(Modifier.fillMaxWidth().clickable { editing = s }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.label, fontWeight = FontWeight.Bold)
                        Text("${fmtHm(s.startMin)} – ${fmtHm(s.endMin)}")
                        Text(
                            if (s.days.size == 7) everyDay else s.days.sorted().joinToString(" ") { dayNames[it - 1] },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = s.enabled,
                        onCheckedChange = { on ->
                            vm.saveSchedules(c, c.schedules.map { if (it.id == s.id) it.copy(enabled = on) else it })
                        }
                    )
                    TextButton(onClick = { vm.saveSchedules(c, c.schedules.filter { it.id != s.id }) }) { Text("🗑") }
                }
            }
        }
    }

    if (adding) {
        ScheduleDialog(
            initial = null,
            onDismiss = { adding = false },
            onSave = { s ->
                vm.saveSchedules(c, c.schedules + s)
                adding = false
            }
        )
    }
    val e = editing
    if (e != null) {
        ScheduleDialog(
            initial = e,
            onDismiss = { editing = null },
            onSave = { s ->
                vm.saveSchedules(c, c.schedules.map { if (it.id == s.id) s else it })
                editing = null
            }
        )
    }
}

@Composable
private fun DayToggle(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp).clip(CircleShape)
            .background(if (selected) ShadowPurple else Color(0xFFE6E1F5))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (selected) Color.White else Color.DarkGray, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun ScheduleDialog(initial: Schedule?, onDismiss: () -> Unit, onSave: (Schedule) -> Unit) {
    var label by remember { mutableStateOf(initial?.label ?: "") }
    var days by remember { mutableStateOf(initial?.days?.toSet() ?: (1..7).toSet()) }
    var start by remember { mutableIntStateOf(initial?.startMin ?: (21 * 60 + 30)) }
    var end by remember { mutableIntStateOf(initial?.endMin ?: (6 * 60 + 30)) }
    var pick by remember { mutableIntStateOf(0) } // 0 = none, 1 = start, 2 = end
    val dayNames = stringArrayResource(R.array.day_short)
    val tSleep = stringResource(R.string.tpl_sleep)
    val tMaghrib = stringResource(R.string.tpl_maghrib)
    val tIsya = stringResource(R.string.tpl_isya)

    if (pick != 0) {
        val cur = if (pick == 1) start else end
        TimeDialog(
            title = stringResource(if (pick == 1) R.string.sched_start else R.string.sched_end),
            initH = cur / 60,
            initM = cur % 60,
            onDismiss = { pick = 0 },
            onOk = { h, m ->
                if (pick == 1) start = h * 60 + m else end = h * 60 + m
                pick = 0
            }
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.add_schedule else R.string.edit_schedule)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { label = tSleep; start = 21 * 60 + 30; end = 6 * 60 + 30 }) { Text(tSleep) }
                    TextButton(onClick = { label = tMaghrib; start = 19 * 60 + 15; end = 19 * 60 + 45 }) { Text(tMaghrib) }
                    TextButton(onClick = { label = tIsya; start = 20 * 60 + 20; end = 20 * 60 + 50 }) { Text(tIsya) }
                }
                OutlinedTextField(
                    value = label, onValueChange = { label = it },
                    label = { Text(stringResource(R.string.sched_label)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (d in 1..7) {
                        DayToggle(dayNames[d - 1], d in days) { days = if (d in days) days - d else days + d }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pick = 1 }) { Text(stringResource(R.string.sched_from) + " " + fmtHm(start)) }
                    OutlinedButton(onClick = { pick = 2 }) { Text(stringResource(R.string.sched_to) + " " + fmtHm(end)) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = label.isNotBlank() && days.isNotEmpty() && start != end,
                onClick = {
                    onSave(
                        Schedule(
                            id = initial?.id ?: UUID.randomUUID().toString(),
                            label = label.trim(),
                            days = days.sorted(),
                            startMin = start,
                            endMin = end,
                            enabled = initial?.enabled ?: true
                        )
                    )
                }
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

// ------------------------------------------------------------------ allowed apps

@Composable
fun AppsTab(vm: ParentVM, c: Child) {
    var q by remember { mutableStateOf("") }
    val apps = c.installedApps.filter { it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.apps_intro), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
        OutlinedTextField(
            value = q, onValueChange = { q = it },
            label = { Text(stringResource(R.string.search)) },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        )
        if (c.installedApps.isEmpty()) {
            Text(stringResource(R.string.apps_empty), color = MaterialTheme.colorScheme.outline)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(apps, key = { it.pkg }) { a ->
                val allowed = a.pkg in c.allowedApps
                Row(
                    Modifier.fillMaxWidth().clickable { vm.allowApp(c, a.pkg, !allowed) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = allowed, onCheckedChange = { vm.allowApp(c, a.pkg, it) })
                    Column(Modifier.padding(start = 4.dp)) {
                        Text(a.label)
                        Text(a.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ manage

@Composable
private fun ConfirmDialog(text: String, onYes: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onYes(); onDismiss() }) { Text(stringResource(R.string.yes)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

private val childEmojis = listOf("👦", "👧", "🧒", "👶", "🦁", "🐼", "🦄", "🚀")

@Composable
fun ManageTab(vm: ParentVM, c: Child) {
    var name by remember(c.id) { mutableStateOf(c.name) }
    var emoji by remember(c.id) { mutableStateOf(c.emoji) }
    var birth by remember(c.id, c.birthDate) { mutableStateOf(School.parse(c.birthDate)) }
    var confirm by remember { mutableStateOf(0) } // 1 = repair, 2 = unpair, 3 = delete
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.setAvatar(c, uri)
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionTitle(stringResource(R.string.profile))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ChildAvatar(c, 96.dp)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(stringResource(R.string.photo_choose)) }
                if (c.avatarVer > 0) {
                    OutlinedButton(onClick = { vm.setAvatar(c, null) }) { Text(stringResource(R.string.photo_remove)) }
                }
            }
        }
        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text(stringResource(R.string.child_name)) },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            childEmojis.take(4).forEach { e ->
                FilterChip(selected = emoji == e, onClick = { emoji = e }, label = { Text(e, fontSize = 20.sp) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            childEmojis.drop(4).forEach { e ->
                FilterChip(selected = emoji == e, onClick = { emoji = e }, label = { Text(e, fontSize = 20.sp) })
            }
        }
        BirthDateButton(birth) { birth = it }
        SchoolInfo(birth)
        Button(
            enabled = name.isNotBlank() && (name != c.name || emoji != c.emoji || birth?.toString() != c.birthDate),
            onClick = { vm.saveProfile(c, name.trim(), emoji, birth?.toString()) }
        ) { Text(stringResource(R.string.save)) }

        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { confirm = 1 }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.repair))
        }
        if (c.paired) {
            OutlinedButton(onClick = { confirm = 2 }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.unpair))
            }
        }
        Button(
            onClick = { confirm = 3 },
            colors = ButtonDefaults.buttonColors(containerColor = ShadowRed),
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.delete_child)) }
    }
    when (confirm) {
        1 -> ConfirmDialog(stringResource(R.string.confirm_repair), { vm.startPairing(c.id) }) { confirm = 0 }
        2 -> ConfirmDialog(stringResource(R.string.confirm_unpair), { vm.unpair(c) }) { confirm = 0 }
        3 -> ConfirmDialog(stringResource(R.string.confirm_delete), { vm.deleteChild(c) }) { confirm = 0 }
        else -> {}
    }
}
