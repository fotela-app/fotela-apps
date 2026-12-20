package app.fotela.android.ui.organise

import androidx.compose.runtime.Composable
import app.fotela.android.data.Library
import uniffi.fotela_app_core.TimelineItem

/**
 * What can be done with the photos [picked], in place of the tabs. [onDone] ends the selecting: it
 * is called once something was done with them, not when the person changes their mind.
 */
@Composable
fun SelectionActions(library: Library, picked: List<TimelineItem>, onDone: () -> Unit) {
}
