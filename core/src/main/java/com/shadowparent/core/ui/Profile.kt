package com.shadowparent.core.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shadowparent.core.Avatars
import com.shadowparent.core.Child
import com.shadowparent.core.R
import com.shadowparent.core.School
import com.shadowparent.core.SchoolStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Round profile picture; falls back to the child's emoji when there is no photo (or it is still loading). */
@Composable
fun ChildAvatar(c: Child, size: Dp, modifier: Modifier = Modifier) {
    val appCtx = LocalContext.current.applicationContext
    val bmp by produceState<Bitmap?>(null, c.id, c.avatarVer) {
        value = null
        while (c.avatarVer > 0 && value == null) {
            value = try {
                Avatars.load(appCtx, c)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (value == null) delay(5_000L)
        }
    }
    Box(
        modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text(c.emoji, fontSize = (size.value * 0.55f).sp)
        }
    }
}

/** Button that shows the chosen date of birth and opens a date picker. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BirthDateButton(value: LocalDate?, onChange: (LocalDate) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val fmt = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Text(if (value != null) "🎂 " + fmt.format(value) else stringResource(R.string.birth_pick))
    }
    if (open) {
        val thisYear = LocalDate.now().year
        val start = value ?: LocalDate.of(thisYear - 7, 6, 1)
        val st = rememberDatePickerState(
            initialSelectedDateMillis = value?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
            initialDisplayedMonthMillis = start.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            yearRange = (thisYear - 19)..thisYear
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    st.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    open = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } }
        ) { DatePicker(state = st) }
    }
}

/** Age + this year's / next year's school level for a date of birth. */
@Composable
fun SchoolInfo(birth: LocalDate?) {
    if (birth == null) return
    val ctx = LocalContext.current
    val today = School.today()
    val now = School.levelFor(birth, today.year)
    val next = School.levelFor(birth, today.year + 1)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.age_label) + ": " + School.ageText(ctx, birth, today), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Text(stringResource(R.string.school_this_year, School.label(ctx, now)))
            if (next.stage != SchoolStage.DONE || now.stage != SchoolStage.DONE) {
                Text(stringResource(R.string.school_next_year, School.label(ctx, next)))
            }
            Text(stringResource(R.string.school_rule), style = MaterialTheme.typography.bodySmall)
        }
    }
}
