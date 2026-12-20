package app.fotela.android.ui.viewer

import android.text.format.DateFormat
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.photos.Dates
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Change

/** What a person may choose as the offset from UTC, in minutes: UTC−12:00 to UTC+14:00 by a quarter of an hour. */
private val OFFSETS = (-12 * 60..14 * 60 step 15).toList()

private const val NOT_KNOWN = Int.MIN_VALUE
private val ROW_HEIGHT = 48.dp

private val SENT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT)

/** "UTC+1", "UTC−3:30" with a true minus, or "UTC" for none; with [padded], "UTC+01:00" and "UTC−03:30". */
internal fun utcLabel(minutes: Int, padded: Boolean = false): String {
    val total = abs(minutes)
    val sign = if (minutes < 0) "\u2212" else "+"
    return when {
        padded -> "UTC$sign${String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)}"
        minutes == 0 -> "UTC"
        total % 60 == 0 -> "UTC$sign${total / 60}"
        else -> "UTC$sign${total / 60}:${String.format(Locale.ROOT, "%02d", total % 60)}"
    }
}

/**
 * Changes when a photo was taken: the wall-clock date and time and the offset from UTC, as the
 * person chose them. Nothing in it depends on the phone's own time zone. [captured] and
 * [offsetMin] are what the photo has now.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangeTimeDialog(library: Library, asset: String, captured: LocalDateTime?, offsetMin: Int?, onClose: () -> Unit) {
    val context = LocalContext.current
    val dates = remember(context) { Dates(context) }
    val scope = rememberCoroutineScope()
    val start = remember { captured ?: LocalDateTime.now(ZoneOffset.UTC).withNano(0) }
    var day by rememberSaveable { mutableLongStateOf(start.toLocalDate().toEpochDay()) }
    var second by rememberSaveable { mutableIntStateOf(start.toLocalTime().toSecondOfDay()) }
    var offset by rememberSaveable { mutableIntStateOf(offsetMin ?: NOT_KNOWN) }
    var picking by rememberSaveable { mutableIntStateOf(PICK_NOTHING) }
    var running by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<IOException?>(null) }
    val date = LocalDate.ofEpochDay(day)
    val time = LocalTime.ofSecondOfDay(second.toLong())

    AlertDialog(
        onDismissRequest = { if (!running) onClose() },
        title = { Text(stringResource(R.string.library_time_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PickerField(stringResource(R.string.library_time_date), dates.short(date), "time-date") { picking = PICK_DATE }
                PickerField(stringResource(R.string.library_time_time), dates.time(date.atTime(time)), "time-time") { picking = PICK_TIME }
                ZoneField(offset) { offset = it }
                problem?.let { Text(failureText(it), color = colours.danger, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            TextButton(
                {
                    running = true
                    problem = null
                    scope.launch {
                        try {
                            library.change(Change.SetCaptured(asset, date.atTime(time).format(SENT), offset.takeIf { it != NOT_KNOWN }))
                            onClose()
                        } catch (e: IOException) {
                            problem = e
                        } finally {
                            running = false
                        }
                    }
                },
                Modifier.testTag("time-change"),
                enabled = !running,
            ) { Text(stringResource(R.string.library_time_change)) }
        },
        dismissButton = { TextButton(onClose, enabled = !running) { Text(stringResource(R.string.cancel)) } },
    )

    if (picking == PICK_DATE) {
        // The picker's days are midnights UTC, whatever zone the phone is in.
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = PICK_NOTHING },
            confirmButton = {
                TextButton({
                    state.selectedDateMillis?.let { day = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay() }
                    picking = PICK_NOTHING
                }) { Text(stringResource(R.string.library_time_ok)) }
            },
            dismissButton = { TextButton({ picking = PICK_NOTHING }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }
    if (picking == PICK_TIME) {
        val state = rememberTimePickerState(time.hour, time.minute, DateFormat.is24HourFormat(context))
        TimePickerDialog(
            onDismissRequest = { picking = PICK_NOTHING },
            confirmButton = {
                TextButton({
                    // The seconds stay as they were unless the time is changed, and are 00 then.
                    if (state.hour != time.hour || state.minute != time.minute) second = LocalTime.of(state.hour, state.minute).toSecondOfDay()
                    picking = PICK_NOTHING
                }) { Text(stringResource(R.string.library_time_ok)) }
            },
            dismissButton = { TextButton({ picking = PICK_NOTHING }) { Text(stringResource(R.string.cancel)) } },
            title = { Text(stringResource(R.string.library_time_pick_time)) },
        ) { TimePicker(state) }
    }
}

private const val PICK_NOTHING = 0
private const val PICK_DATE = 1
private const val PICK_TIME = 2

/** A field that opens something when it is pressed, and takes no text. */
@Composable
private fun PickerField(label: String, value: String, tag: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    LaunchedEffect(source) {
        source.interactions.collect { if (it is PressInteraction.Release) onClick() }
    }
    OutlinedTextField(
        value, {}, Modifier.fillMaxWidth().testTag(tag).semantics { onClick { onClick(); true } },
        readOnly = true, singleLine = true, label = { Text(label) }, interactionSource = source,
    )
}

/** The time zone as a menu: "Not known" and every offset, which opens at the one chosen. */
@Composable
private fun ZoneField(offset: Int, onChosen: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val choices = remember { listOf(NOT_KNOWN) + OFFSETS }
    val chosenAt = choices.indexOf(offset).coerceAtLeast(0)
    val source = remember { MutableInteractionSource() }
    LaunchedEffect(source) {
        source.interactions.collect { if (it is PressInteraction.Release) open = true }
    }
    Box {
        OutlinedTextField(
            if (offset == NOT_KNOWN) stringResource(R.string.library_time_zone_unknown) else utcLabel(offset, padded = true), {},
            Modifier.fillMaxWidth().testTag("time-zone").semantics { onClick { open = true; true } },
            readOnly = true, singleLine = true, label = { Text(stringResource(R.string.library_time_zone)) },
            trailingIcon = { Icon(Icons.Down, contentDescription = null) }, interactionSource = source,
        )
        if (open) {
            val scroll = rememberScrollState(with(density) { (ROW_HEIGHT * chosenAt).roundToPx() })
            DropdownMenu(true, { open = false }, scrollState = scroll, modifier = Modifier.heightIn(max = 360.dp)) {
                for (choice in choices) {
                    DropdownMenuItem(
                        text = { Text(if (choice == NOT_KNOWN) stringResource(R.string.library_time_zone_unknown) else utcLabel(choice, padded = true)) },
                        onClick = {
                            onChosen(choice)
                            open = false
                        },
                        modifier = Modifier.heightIn(min = ROW_HEIGHT),
                    )
                }
            }
        }
    }
}
