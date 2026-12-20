package app.fotela.android.ui.organise

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.library.Originals
import app.fotela.library.Wanted
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.TimelineItem

/** More than this is asked about first: it is a lot to download. */
private const val ASK_ABOVE = 100

/** Each address in an intent is about 100 bytes and Android allows a process 1 MB of them. */
private const val MOST = 500

/** Where the fetch of the originals stands. */
private sealed interface Fetching {
    data object Idle : Fetching
    data class Running(val fetched: Int, val total: Int, val run: Any) : Fetching

    /** Everything came: [files] go to the other app, once. */
    data class Ready(val files: List<Pair<File, TimelineItem>>) : Fetching

    data class Failed(val name: String, val problem: IOException, val others: List<Pair<File, TimelineItem>>) : Fetching
}

/** The fetch outlives the screen turning, and ends when the person cancels. */
private class ShareModel : ViewModel() {
    private val _state = MutableStateFlow<Fetching>(Fetching.Idle)
    val state: StateFlow<Fetching> = _state
    private var job: Job? = null
    private var asked: List<String> = emptyList()

    /** Goes on with what is under way when it is for the same photos, as after turning the phone. */
    fun begin(library: Library, items: List<TimelineItem>, folder: File) {
        val ids = items.map { it.id }
        if (_state.value != Fetching.Idle && ids == asked) return
        reset()
        asked = ids
        val run = Any()
        _state.value = Fetching.Running(0, items.size, run)
        job = viewModelScope.launch {
            val wanted = items.map { Wanted(library.original(it), it.name ?: it.id) }
            val result = Originals(library.client.server, folder).fetch(wanted) { fetched ->
                // Told from several threads, and perhaps once more after it was cancelled.
                _state.update { if (it is Fetching.Running && it.run === run && it.fetched < fetched) it.copy(fetched = fetched) else it }
            }
            // The folder of a file is its number in the list.
            val files = result.files.map { it to items[it.parentFile!!.name.toInt()] }
            val failure = result.failure
            _state.value = if (failure == null) Fetching.Ready(files) else Fetching.Failed(failure.name, failure.problem, files)
        }
    }

    /** Ends the fetch, which removes what came; or just forgets the end of one that is over. */
    fun reset() {
        job?.cancel()
        job = null
        _state.value = Fetching.Idle
    }
}

/**
 * Fetches the originals of [items] from the server and gives them to another app. [onDone] closes
 * it. [launch] takes the intent that holds the files; without it the system's share sheet opens.
 */
@Composable
fun ShareOriginals(library: Library, items: List<TimelineItem>, onDone: () -> Unit, launch: ((Intent) -> Unit)? = null) {
    val context = LocalContext.current
    if (items.size > MOST) {
        AlertDialog(
            onDismissRequest = onDone,
            text = { Text(stringResource(R.string.organise_share_too_many)) },
            confirmButton = { TextButton(onDone) { Text(stringResource(R.string.organise_ok)) } },
        )
        return
    }
    var sure by rememberSaveable { mutableStateOf(items.size <= ASK_ABOVE) }
    if (!sure) {
        Confirm(
            pluralStringResource(R.plurals.organise_send_title, items.size, items.size),
            stringResource(R.string.organise_send_text),
            stringResource(R.string.organise_send_yes),
            onYes = { sure = true },
            onNo = onDone,
        )
        return
    }

    val model = viewModel(key = "share/${library.slug}") { ShareModel() }
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.begin(library, items, File(context.cacheDir, "share")) }
    // Turning the phone keeps the fetch; leaving for good ends it, so the next share starts afresh.
    val activity = LocalActivity.current
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) model.reset() } }

    fun hand(files: List<Pair<File, TimelineItem>>) {
        val intent = shareIntent(context, files)
        // The folder is cleared when the next fetch begins, not now: the other app is still reading.
        model.reset()
        (launch ?: { context.startActivity(chooser(it)) })(intent)
        onDone()
    }

    when (val now = state) {
        Fetching.Idle -> {}
        is Fetching.Running -> AlertDialog(
            onDismissRequest = { model.reset(); onDone() },
            properties = DialogProperties(dismissOnClickOutside = false),
            text = {
                Column {
                    LinearProgressIndicator({ now.fetched.toFloat() / now.total.coerceAtLeast(1) }, Modifier.fillMaxWidth().padding(bottom = 16.dp))
                    Text(stringResource(R.string.organise_preparing, now.fetched, now.total))
                }
            },
            confirmButton = { TextButton({ model.reset(); onDone() }) { Text(stringResource(R.string.cancel)) } },
        )
        is Fetching.Ready -> LaunchedEffect(now) { hand(now.files) }
        is Fetching.Failed -> AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnClickOutside = false),
            text = { Text(stringResource(R.string.organise_could_not_read, now.name, failureText(now.problem)), color = colours.danger) },
            confirmButton = {
                if (now.others.isNotEmpty()) TextButton({ hand(now.others) }) { Text(stringResource(R.string.organise_share_others)) }
            },
            dismissButton = { TextButton({ model.reset(); onDone() }) { Text(stringResource(R.string.close)) } },
        )
    }
}

private fun chooser(intent: Intent): Intent = Intent.createChooser(intent, null).apply {
    clipData = intent.clipData
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** `ACTION_SEND` for one file and `ACTION_SEND_MULTIPLE` for more, with an address of the app's own for each. */
private fun shareIntent(context: Context, files: List<Pair<File, TimelineItem>>): Intent {
    val addresses = files.map { (file, _) -> FileProvider.getUriForFile(context, "${context.packageName}.files", file) }
    val mimes = files.map { it.second.mime }
    val type = when {
        mimes.distinct().size == 1 -> mimes.first()
        mimes.map { it.substringBefore('/') }.distinct().size == 1 -> mimes.first().substringBefore('/') + "/*"
        else -> "*/*"
    }
    val intent = if (addresses.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, addresses.first())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(addresses))
    }
    intent.type = type
    intent.clipData = ClipData.newRawUri("", addresses.first()).also { clip -> addresses.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
    return intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}
