package com.shadowparent.parent

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shadowparent.core.Child
import com.shadowparent.core.Command
import com.shadowparent.core.Currency
import com.shadowparent.core.Preset
import com.shadowparent.core.TrustedClock
import com.shadowparent.core.fmtDuration
import com.shadowparent.core.ui.LanguagePicker
import com.shadowparent.core.ui.PinPad
import com.shadowparent.core.ui.ShadowGreen
import com.shadowparent.core.ui.ShadowRed
import com.shadowparent.core.School
import com.shadowparent.core.ui.BirthDateButton
import com.shadowparent.core.ui.ChildAvatar
import com.shadowparent.core.ui.SchoolInfo
import java.time.LocalDate
import com.shadowparent.core.ui.UpdateBanner
import androidx.fragment.app.FragmentActivity

@Composable
fun ParentRoot(vm: ParentVM) {
    val auth by vm.auth.collectAsState()
    val family by vm.family.collectAsState()
    val toast by vm.toast.collectAsState()
    val ctx = LocalContext.current

    LaunchedEffect(toast) {
        val t = toast
        if (t != null) {
            Toast.makeText(ctx, t, Toast.LENGTH_LONG).show()
            vm.toast.value = null
        }
    }

    Surface(Modifier.fillMaxSize()) {
        when (val a = auth) {
            is ParentVM.Auth.Loading -> Centered { CircularProgressIndicator() }
            is ParentVM.Auth.SignedOut -> LoginScreen(vm)
            is ParentVM.Auth.NoFamily -> FamilySetupScreen(vm)
            is ParentVM.Auth.Failed -> Centered {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(stringResource(R.string.error_load), fontWeight = FontWeight.Bold)
                    Text(a.msg, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { vm.retry() }) { Text(stringResource(R.string.retry)) }
                    TextButton(onClick = { vm.signOut() }) { Text(stringResource(R.string.sign_out)) }
                }
            }
            is ParentVM.Auth.Ready -> {
                val f = family
                if (f == null) {
                    Centered { CircularProgressIndicator() }
                } else if (!vm.unlocked) {
                    PinGate(vm)
                } else {
                    MainNav(vm)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ login / setup / pin

@Composable
fun LoginScreen(vm: ParentVM) {
    var email by rememberSaveable { mutableStateOf("") }
    var pw by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(32.dp))
        Text("🛡️", fontSize = 64.sp)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.login_intro), textAlign = TextAlign.Center)
        OutlinedTextField(
            value = email, onValueChange = { email = it },
            label = { Text(stringResource(R.string.email)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = pw, onValueChange = { pw = it },
            label = { Text(stringResource(R.string.password)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { vm.login(email, pw) },
            enabled = email.contains("@") && pw.length >= 6,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.login)) }
        OutlinedButton(
            onClick = { vm.register(email, pw) },
            enabled = email.contains("@") && pw.length >= 6,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.register)) }
        Text(stringResource(R.string.password_hint), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        LanguagePicker()
    }
}

@Composable
fun FamilySetupScreen(vm: ParentVM) {
    val ctx = LocalContext.current
    var name by rememberSaveable { mutableStateOf("") }
    var pin by rememberSaveable { mutableStateOf("") }
    var pin2 by rememberSaveable { mutableStateOf("") }
    val ok = name.isNotBlank() && pin.length in 4..8 && pin == pin2
    var join by rememberSaveable { mutableStateOf(false) }
    var code by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !join, onClick = { join = false }, label = { Text(stringResource(R.string.join_tab_create)) })
            FilterChip(selected = join, onClick = { join = true }, label = { Text(stringResource(R.string.join_tab_join)) })
        }
        if (join) {
            Text(stringResource(R.string.join_intro))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter { c -> c.isLetterOrDigit() }.uppercase().take(6) },
                label = { Text(stringResource(R.string.join_code_label)) },
                singleLine = true,
                textStyle = MaterialTheme.typography.headlineSmall.copy(textAlign = TextAlign.Center, letterSpacing = 6.sp),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { vm.joinFamily(code) },
                enabled = code.length == 6,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.join_btn)) }
            TextButton(onClick = { vm.signOut() }) { Text(stringResource(R.string.sign_out)) }
            return@Column
        }
        Text(stringResource(R.string.setup_intro))
        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text(stringResource(R.string.family_name)) },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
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
        Text(stringResource(R.string.pin_hint), style = MaterialTheme.typography.bodySmall)
        Button(
            onClick = {
                val presets = listOf(
                    Preset(ctx.getString(R.string.preset_clean), Currency.STAR, 20),
                    Preset(ctx.getString(R.string.preset_help), Currency.STAR, 15),
                    Preset(ctx.getString(R.string.preset_late), Currency.STAR, -5),
                    Preset(ctx.getString(R.string.preset_bath), Currency.STAR, -5),
                    Preset(ctx.getString(R.string.preset_prayer), Currency.STAR, -10)
                )
                vm.createFamily(name.trim(), pin, presets)
            },
            enabled = ok,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.setup_create)) }
        TextButton(onClick = { vm.signOut() }) { Text(stringResource(R.string.sign_out)) }
    }
}

@Composable
fun PinGate(vm: ParentVM) {
    var error by remember { mutableStateOf<String?>(null) }
    val wrong = stringResource(R.string.pin_wrong)
    val ctx = LocalContext.current
    val act = ctx as? FragmentActivity
    val canBio = remember { act != null && biometricAvailable(ctx) }
    val bioTitle = stringResource(R.string.bio_title)
    val bioCancel = stringResource(R.string.bio_cancel)
    val askBio = { if (act != null) promptBiometric(act, bioTitle, bioCancel) { vm.unlocked = true } }
    LaunchedEffect(Unit) { if (canBio) askBio() }
    Centered {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            PinPad(
                title = stringResource(R.string.pin_enter),
                error = error,
                onSubmit = { p ->
                    if (vm.checkPin(p)) {
                        error = null
                        vm.unlocked = true
                    } else {
                        error = wrong
                    }
                }
            )
            if (canBio) {
                TextButton(onClick = { askBio() }) { Text(stringResource(R.string.bio_use)) }
            }
        }
    }
}

// ------------------------------------------------------------------ navigation

@Composable
fun MainNav(vm: ParentVM) {
    var screen by rememberSaveable { mutableStateOf("home") }
    BackHandler(enabled = screen != "home") { screen = "home" }
    if (screen == "settings") {
        SettingsScreen(vm, onBack = { screen = "home" }, onOpenChild = { screen = "child:$it" })
    } else if (screen.startsWith("child:")) {
        ChildScreen(vm, screen.removePrefix("child:")) { screen = "home" }
    } else {
        HomeScreen(vm, onOpenChild = { screen = "child:$it" }, onSettings = { screen = "settings" })
    }
}

@Composable
fun HomeScreen(vm: ParentVM, onOpenChild: (String) -> Unit, onSettings: () -> Unit) {
    val children by vm.children.collectAsState()
    val pairing by vm.pairing.collectAsState()
    val loaded by vm.childrenLoaded.collectAsState()
    val now by nowTicker()
    var showAdd by remember { mutableStateOf(false) }

    Scaffold(
        topBar = { TopBar(stringResource(R.string.app_name), actionLabel = "⚙️", onAction = onSettings) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { showAdd = true }) {
                Text("➕ " + stringResource(R.string.add_child))
            }
        }
    ) { pad ->
      Column(Modifier.padding(pad).fillMaxSize()) {
        UpdateBanner()
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RequestCards(vm, null)
            TaskCards(vm)
        }
        if (loaded && children.isEmpty()) {
            Column(
                Modifier.weight(1f).fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("👨‍👩‍👧", fontSize = 64.sp)
                Text(stringResource(R.string.no_children), textAlign = TextAlign.Center)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 8.dp, 16.dp, 96.dp)
            ) {
                items(children, key = { it.id }) { c ->
                    ChildCard(vm, c, now) { onOpenChild(c.id) }
                }
            }
        }
      }
    }

    if (showAdd) {
        AddChildDialog(
            onDismiss = { showAdd = false },
            onCreate = { n, e, b ->
                vm.addChild(n, e, b)
                showAdd = false
            }
        )
    }
    val p = pairing
    if (p != null) PairDialog(vm, p, children.firstOrNull { it.id == p.childId })
}

@Composable
fun ChildCard(vm: ParentVM, c: Child, now: Long, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    var grantDlg by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).clickable { onOpen() }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChildAvatar(c, 64.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(c.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    School.summary(ctx, c.birthDate)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    if (c.paired) {
                        val online = c.lastSeen > 0 && now - c.lastSeen < 5 * 60_000L
                        Text(
                            (if (online) "🟢 " else "⚪ ") + c.deviceName +
                                if (online) "" else " · " + stringResource(R.string.offline),
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        Text(stringResource(R.string.not_paired), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (c.paired) {
                val (txt, col) = describeState(ctx, c, now)
                Text(txt, color = col, fontWeight = FontWeight.Bold)
                if (!c.protection) {
                    Text("⚠️ " + stringResource(R.string.protection_off), color = ShadowRed, style = MaterialTheme.typography.bodySmall)
                }
                Text("⭐ ${c.stars}    💎 ${c.gems}", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.setCommand(c, Command.LOCKED) },
                        colors = ButtonDefaults.buttonColors(containerColor = ShadowRed)
                    ) { Text("🔒 " + stringResource(R.string.lock_now)) }
                    Button(
                        onClick = { vm.setCommand(c, Command.UNLOCKED) },
                        colors = ButtonDefaults.buttonColors(containerColor = ShadowGreen)
                    ) { Text("🔓 " + stringResource(R.string.unlock_now)) }
                    OutlinedButton(onClick = { grantDlg = true }) { Text("⏱") }
                }
            } else {
                Button(onClick = { vm.startPairing(c.id) }) { Text(stringResource(R.string.pair_code_btn)) }
            }
        }
    }
    if (grantDlg) {
        GrantDialog(
            onGrant = { vm.grant(c, it) },
            onUntil = { h, m -> vm.unlockUntil(c, h, m) },
            onDismiss = { grantDlg = false }
        )
    }
}

private val emojis = listOf("👦", "👧", "🧒", "👶", "🦁", "🐼", "🦄", "🚀")

@Composable
fun AddChildDialog(onDismiss: () -> Unit, onCreate: (String, String, String?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var emoji by remember { mutableStateOf(emojis[0]) }
    var birth by remember { mutableStateOf<LocalDate?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_child)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text(stringResource(R.string.child_name)) },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    emojis.take(4).forEach { e ->
                        FilterChip(selected = emoji == e, onClick = { emoji = e }, label = { Text(e, fontSize = 20.sp) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    emojis.drop(4).forEach { e ->
                        FilterChip(selected = emoji == e, onClick = { emoji = e }, label = { Text(e, fontSize = 20.sp) })
                    }
                }
                BirthDateButton(birth) { birth = it }
                SchoolInfo(birth)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onCreate(name.trim(), emoji, birth?.toString()) }) {
                Text(stringResource(R.string.create))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
fun PairDialog(vm: ParentVM, p: PairingUi, child: Child?) {
    // Closes itself as soon as the kid phone has claimed the code.
    LaunchedEffect(child?.deviceUid) {
        if (child != null && child.paired && p.code != null) vm.closePairing()
    }
    AlertDialog(
        onDismissRequest = { vm.closePairing() },
        title = { Text(stringResource(R.string.pair_title)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                if (p.error) {
                    Text(stringResource(R.string.pair_error), color = ShadowRed)
                } else if (p.code == null) {
                    CircularProgressIndicator()
                } else {
                    Text(p.code, fontSize = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.pair_steps), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.pair_valid), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.closePairing() }) { Text(stringResource(R.string.close)) } }
    )
}

/** Small helper used by the child screen header. */
fun lastSeenText(ctx: android.content.Context, c: Child): String {
    if (c.lastSeen <= 0L) return ctx.getString(R.string.never_seen)
    val diff = TrustedClock.now() - c.lastSeen
    return ctx.getString(R.string.seen_ago, fmtDuration(ctx, diff))
}

