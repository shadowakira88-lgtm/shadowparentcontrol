package com.shadowparent.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shadowparent.core.LocaleHelper
import com.shadowparent.core.R
import com.shadowparent.core.UpdateInfo
import com.shadowparent.core.Updater
import com.shadowparent.core.findActivity
import kotlinx.coroutines.launch
import java.io.File

val ShadowPurple = Color(0xFF6C4DF6)
val ShadowTeal = Color(0xFF00A6A6)
val ShadowGold = Color(0xFFFFB300)
val ShadowGreen = Color(0xFF2E9E5B)
val ShadowRed = Color(0xFFD9473F)

@Composable
fun ShadowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = ShadowPurple,
            secondary = ShadowTeal,
            tertiary = ShadowGold
        ),
        content = content
    )
}

/** Numeric keypad used for the family PIN (parent app gate and the "parent corner" on the kid phone). */
@Composable
fun PinPad(
    title: String,
    error: String? = null,
    onSubmit: (String) -> Unit,
    onCancel: (() -> Unit)? = null,
    minLen: Int = 4
) {
    var pin by remember { mutableStateOf("") }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().padding(16.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text(
            if (pin.isEmpty()) "• • • •" else "●".repeat(pin.length),
            fontSize = 28.sp,
            letterSpacing = 4.sp
        )
        if (error != null) {
            Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(12.dp))
        val rows = listOf("123", "456", "789")
        rows.forEach { r ->
            Row {
                r.forEach { ch -> PinKey(ch.toString()) { if (pin.length < 8) pin += ch } }
            }
        }
        Row {
            PinKey("⌫") { pin = pin.dropLast(1) }
            PinKey("0") { if (pin.length < 8) pin += "0" }
            PinKey("✓") {
                if (pin.length >= minLen) {
                    val p = pin
                    pin = ""
                    onSubmit(p)
                }
            }
        }
        if (onCancel != null) {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun PinKey(label: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.padding(4.dp).size(width = 76.dp, height = 56.dp),
        contentPadding = PaddingValues(0.dp)
    ) {
        Text(label, fontSize = 22.sp)
    }
}

@Composable
fun LanguagePicker() {
    val ctx = LocalContext.current
    var cur by remember { mutableStateOf(LocaleHelper.get(ctx)) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("ms" to "Bahasa Melayu", "en" to "English").forEach { (code, name) ->
            FilterChip(
                selected = cur == code,
                onClick = {
                    if (cur != code) {
                        LocaleHelper.set(ctx, code)
                        cur = code
                        ctx.findActivity()?.recreate()
                    }
                },
                label = { Text(name) }
            )
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)
    )
}

private sealed interface UpState {
    data object Idle : UpState
    data object Checking : UpState
    data object UpToDate : UpState
    data class Available(val info: UpdateInfo) : UpState
    data class Downloading(val pct: Int) : UpState
    data class Ready(val file: File) : UpState
    data object Failed : UpState
}

/** "Check for update" card: asks GitHub Releases, downloads the APK, opens the installer. */
@Composable
fun UpdateCard(repo: String, asset: String, versionCode: Int, versionName: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UpState>(UpState.Idle) }
    var pct by remember { mutableIntStateOf(0) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.update_title), fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.update_current, versionName), style = MaterialTheme.typography.bodySmall)
            when (val s = state) {
                is UpState.Idle, is UpState.Failed, is UpState.UpToDate -> {
                    if (s is UpState.UpToDate) Text(stringResource(R.string.update_latest), color = ShadowGreen)
                    if (s is UpState.Failed) Text(stringResource(R.string.update_failed), color = ShadowRed)
                    Button(onClick = {
                        state = UpState.Checking
                        scope.launch {
                            state = try {
                                val info = Updater.check(repo, asset, versionCode)
                                if (info == null) UpState.UpToDate else UpState.Available(info)
                            } catch (e: Exception) {
                                UpState.Failed
                            }
                        }
                    }) { Text(stringResource(R.string.update_check)) }
                }
                is UpState.Checking -> Text(stringResource(R.string.update_checking))
                is UpState.Available -> {
                    Text(stringResource(R.string.update_available, s.info.versionName), fontWeight = FontWeight.Bold)
                    Button(onClick = {
                        pct = 0
                        state = UpState.Downloading(0)
                        scope.launch {
                            state = try {
                                val f = Updater.download(ctx, s.info) { p -> pct = p }
                                Updater.install(ctx, f)
                                UpState.Ready(f)
                            } catch (e: Exception) {
                                UpState.Failed
                            }
                        }
                    }) { Text(stringResource(R.string.update_install)) }
                }
                is UpState.Downloading -> {
                    Text(stringResource(R.string.update_downloading, pct))
                    LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                }
                is UpState.Ready -> {
                    Text(stringResource(R.string.update_ready))
                    TextButton(onClick = { Updater.install(ctx, s.file) }) {
                        Text(stringResource(R.string.update_install))
                    }
                }
            }
        }
    }
}
