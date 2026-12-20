package app.fotela.android.ui.people

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Page
import uniffi.fotela_app_core.TimelineItem

/** One person: their photos, and for who may change the library renaming, merging and removing them. */
@Composable
fun PersonScreen(library: Library, personId: String, onOpen: (List<TimelineItem>, TimelineItem) -> Unit, onBack: () -> Unit) = Page(stringResource(R.string.people), onBack) {}
