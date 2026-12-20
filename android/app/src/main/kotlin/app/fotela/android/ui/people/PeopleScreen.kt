package app.fotela.android.ui.people

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Page

/** The named people of a library, and the way into the review. */
@Composable
fun PeopleScreen(library: Library, onPerson: (String) -> Unit, onReview: () -> Unit, onBack: () -> Unit) = Page(stringResource(R.string.people), onBack) {}
