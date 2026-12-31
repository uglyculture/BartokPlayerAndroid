package com.bartokplayer

import android.content.res.Configuration
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale

private const val DAY_MS = 86_400_000L
private val HUNGARIAN = Locale("hu", "HU")

/** The furthest day ahead that the day list shows. */
const val LAST_DAY_OFFSET = 14

/**
 * Which step of the day list shows [date]. The list adds whole 24 hours to the present, which a
 * change of the clocks can push one date over around midnight.
 */
fun dayOffsetFor(date: LocalDate, nowMs: Long, zone: ZoneId): Int {
    fun dateAt(offset: Int) = Instant.ofEpochMilli(nowMs + offset * DAY_MS).atZone(zone).toLocalDate()
    val estimate = ChronoUnit.DAYS.between(dateAt(0), date).toInt()
    return listOf(estimate, estimate - 1, estimate + 1).firstOrNull { dateAt(it) == date } ?: estimate
}

/** A calendar for going straight to a day of the list, between [oldestOffset] and [LAST_DAY_OFFSET]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayCalendar(offset: Int, oldestOffset: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val zone = remember { ZoneId.of("Europe/Budapest") }
    val nowMs = remember { System.currentTimeMillis() }
    // The picker counts days as midnights in UTC.
    fun dayAt(off: Int) = Instant.ofEpochMilli(nowMs + off * DAY_MS).atZone(zone).toLocalDate()
    fun utcMs(off: Int) = dayAt(off).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    val state = remember(oldestOffset) {
        DatePickerState(
            locale = HUNGARIAN,
            initialSelectedDateMillis = utcMs(offset),
            yearRange = dayAt(oldestOffset).year..dayAt(LAST_DAY_OFFSET).year,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) =
                    utcTimeMillis in utcMs(oldestOffset)..utcMs(LAST_DAY_OFFSET)
            }
        )
    }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = {
                    state.selectedDateMillis?.let {
                        val date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                        onPick(dayOffsetFor(date, nowMs, zone))
                    }
                    onDismiss()
                }
            ) { Text("Ugrás") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Mégse") } }
    ) {
        // In Hungarian like the rest of the app, with weeks that start on Monday. Set inside the dialog,
        // which takes the phone's language again.
        val phone = LocalConfiguration.current
        val hungarian = remember(phone) { Configuration(phone).apply { setLocale(HUNGARIAN) } }
        CompositionLocalProvider(LocalConfiguration provides hungarian) {
            DatePicker(state = state, title = null, headline = null, showModeToggle = false)
        }
    }
}
