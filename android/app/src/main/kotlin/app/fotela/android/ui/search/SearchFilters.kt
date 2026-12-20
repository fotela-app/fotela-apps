package app.fotela.android.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import app.fotela.android.ui.photos.Dates
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * What a search keeps to besides its words, as chips that scroll sideways: From, To, Person (only
 * with named people) and Favourites. A day or a person that is chosen fills its chip and has a ✕
 * to take it away.
 */
@Composable
fun SearchFilterChips(model: SearchModel, dates: Dates, modifier: Modifier = Modifier) {
    val filters = model.filters
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DayChip(stringResource(R.string.search_from), filters.from, dates, model::setFrom)
        DayChip(stringResource(R.string.search_to), filters.to, dates, model::setTo)
        if (model.people.isNotEmpty()) PersonChip(model)
        FilterChip(
            filters.favorite, { model.setFavourite(!filters.favorite) }, { Text(stringResource(R.string.favourites)) },
            leadingIcon = if (filters.favorite) ({ Icon(Icons.Check, contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) }) else null,
            colors = FilterChipDefaults.filterChipColors(
                labelColor = colours.ink, selectedContainerColor = colours.tint, selectedLabelColor = colours.tintInk, selectedLeadingIconColor = colours.tintInk,
            ),
        )
    }
}

/** A chip that has not been filled is Material's; one that has, [Filled]. */
@Composable
private fun Unfilled(label: String, onClick: () -> Unit) = AssistChip(onClick, { Text(label) })

/** A chip that shows what was chosen, which a press changes, and a ✕ that takes it away. */
@Composable
private fun Filled(text: String, remove: String, onClick: () -> Unit, onRemove: () -> Unit) = Row(
    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(colours.tint),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(start = 16.dp, end = 4.dp), contentAlignment = Alignment.Center) {
        Text(text, color = colours.tintInk, style = MaterialTheme.typography.labelLarge)
    }
    IconButton(onRemove) { Icon(Icons.Close, remove, Modifier.size(18.dp), tint = colours.tintInk) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayChip(name: String, day: String?, dates: Dates, onChange: (String?) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val date = day?.let { LocalDate.parse(it) }
    if (date == null) {
        Unfilled(name) { picking = true }
    } else {
        val shown = stringResource(R.string.search_day_chip, name, dates.short(date))
        Filled(shown, stringResource(R.string.search_remove_filter, name), { picking = true }, { onChange(null) })
    }
    if (picking) {
        // The picker counts days as midnight UTC, whatever zone the phone is in.
        val state = rememberDatePickerState((date ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton({
                    state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                    picking = false
                }) { Text(stringResource(R.string.search_day_ok)) }
            },
            dismissButton = { TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }
}

@Composable
private fun PersonChip(model: SearchModel) {
    var open by remember { mutableStateOf(false) }
    val chosen = model.people.find { it.personId == model.filters.person }
    Box {
        val name = stringResource(R.string.search_person)
        if (chosen == null) {
            Unfilled(name) { open = true }
        } else {
            Filled(chosen.name, stringResource(R.string.search_remove_filter, name), { open = true }, { model.setPerson(null) })
        }
        DropdownMenu(open, { open = false }) {
            for (person in model.people) {
                DropdownMenuItem({ Text(person.name) }, { model.setPerson(person.personId); open = false })
            }
        }
    }
}
