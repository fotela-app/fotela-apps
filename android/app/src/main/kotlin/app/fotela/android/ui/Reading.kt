package app.fotela.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.photos.Banner
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.photos.Selection
import app.fotela.library.LibraryClient
import java.io.IOException
import kotlinx.coroutines.launch

/**
 * What a screen reads from the server. It outlives the screen while another lies over it, so what
 * was read, and the place in a list of it, are there on the way back.
 */
class Reading<T : Any> : ViewModel() {
    var value by mutableStateOf<T?>(null)
        private set

    /** Why the latest reading failed. [value] is then what was read before, if anything was. */
    var problem by mutableStateOf<IOException?>(null)
        private set

    /** For a screen of photos that can be selected. */
    val selection = Selection()

    suspend fun read(how: suspend () -> T) {
        try {
            value = how()
            problem = null
        } catch (e: IOException) {
            problem = e
        }
    }
}

/** Reads with [how] now, and again after every change. [name] is the screen's own, with what it shows in it. */
@Composable
fun <T : Any> rememberReading(library: Library, name: String, how: suspend (LibraryClient) -> T): Reading<T> {
    val reading = viewModel(key = "$name/${library.slug}") { Reading<T>() }
    LaunchedEffect(library.client, library.round) { reading.read { how(library.client) } }
    return reading
}

/** The same for a screen that is about the server and its people, not about one library. */
@Composable
fun <T : Any> rememberReading(account: ServerAccount, name: String, how: suspend (LibraryClient) -> T): Reading<T> {
    val reading = viewModel(key = name) { Reading<T>() }
    LaunchedEffect(account.client, account.round) { reading.read { how(account.client) } }
    return reading
}

/**
 * [content] for what was read. Before that a spinner, or why it could not be read with a way to try
 * again; and a banner over [content] when only the latest reading failed.
 */
@Composable
fun <T : Any> Read(reading: Reading<T>, again: suspend () -> Unit, content: @Composable (T) -> Unit) {
    val scope = rememberCoroutineScope()
    val value = reading.value
    val problem = reading.problem
    when {
        value != null -> Column(Modifier.fillMaxSize()) {
            if (problem != null) Banner(Icons.NoNetwork, failureText(problem), Tone.Warn)
            content(value)
        }
        problem != null -> Explain(stringResource(R.string.not_read_title), failureText(problem), Icons.NoNetwork) {
            FilledTonalButton({ scope.launch { again() } }) { Text(stringResource(R.string.try_again)) }
        }
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(36.dp)) }
    }
}
