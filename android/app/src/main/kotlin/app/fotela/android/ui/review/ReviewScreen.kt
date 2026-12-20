package app.fotela.android.ui.review

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Page
import uniffi.fotela_app_core.TimelineItem

/** Naming the people of a library by answering one question after another. */
@Composable
fun ReviewScreen(library: Library, onPhoto: (TimelineItem) -> Unit, onBack: () -> Unit) = Page(stringResource(R.string.review_faces), onBack) {}
