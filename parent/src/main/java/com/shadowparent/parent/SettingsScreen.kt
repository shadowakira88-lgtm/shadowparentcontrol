package com.shadowparent.parent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
fun SettingsScreen(vm: ParentVM, onBack: () -> Unit) {
    val fam by vm.family.collectAsState()
    val family = fam ?: return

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
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text(stringResource(R.string.family_name)) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )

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
