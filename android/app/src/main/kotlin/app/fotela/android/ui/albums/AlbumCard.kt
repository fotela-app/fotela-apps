package app.fotela.android.ui.albums

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.photos.THUMBNAIL_EDGE
import coil3.ImageLoader
import coil3.compose.AsyncImage
import java.io.IOException
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.TimelineItem

/**
 * A screen of this folder: a top bar, and a body that scrolls by itself, which [app.fotela.android.ui.Page]
 * cannot hold, being a scrolling column. [topBar] stands in place of the bar with the title, while selecting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Frame(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    topBar: (@Composable () -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    floating: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) = Scaffold(
    containerColor = colours.bg,
    topBar = {
        if (topBar != null) {
            topBar()
        } else {
            TopAppBar(
                title = { if (title.isNotEmpty()) Text(title, Modifier.semantics { heading() }) },
                navigationIcon = { if (onBack != null) IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back)) } },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colours.bg, scrolledContainerColor = colours.nav),
            )
        }
    },
    bottomBar = { bottomBar?.invoke() },
    floatingActionButton = { floating?.invoke() },
) { inner -> Box(Modifier.padding(inner).fillMaxSize()) { content() } }

/** Pulling down reads again with [again]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Pulling(again: suspend () -> Unit, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    PullToRefreshBox(
        refreshing,
        {
            scope.launch {
                refreshing = true
                try {
                    again()
                } finally {
                    refreshing = false
                }
            }
        },
        Modifier.fillMaxSize(),
    ) { content() }
}

/** A square cover with the title and how many photos are in it. [favourites] puts a heart over the cover. */
@Composable
internal fun AlbumCard(
    title: String,
    count: Int,
    cover: TimelineItem?,
    library: Library,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    favourites: Boolean = false,
) = Column(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)) {
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(colours.tile)) {
        val picture = remember(cover?.id, cover?.version) { cover?.let { library.picture(it, THUMBNAIL_EDGE) } }
        if (picture != null) {
            AsyncImage(picture, contentDescription = null, imageLoader = imageLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (favourites) {
            // A photo can be as white as the heart: the dark disc keeps it seen.
            Box(Modifier.align(Alignment.TopStart).padding(8.dp).size(28.dp).background(Color.Black.copy(alpha = 0.35f), CircleShape), Alignment.Center) {
                Icon(Icons.HeartFull, contentDescription = null, Modifier.size(18.dp), tint = Color.White)
            }
        }
    }
    Column(Modifier.padding(top = 6.dp, bottom = 4.dp)) {
        Text(title, color = colours.ink, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(pluralStringResource(R.plurals.albums_items, count, count), color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Asks for a title. [change] is run with it trimmed and not empty; while it runs nothing can be
 * pressed again, and when it fails the reason is here and the title stays as typed.
 */
@Composable
internal fun TitleDialog(
    heading: String,
    confirm: String,
    initial: String,
    change: suspend (String) -> Unit,
    onClose: () -> Unit,
) {
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<IOException?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    // The field is placed a frame after the dialog is there; asked before, it has nothing to focus.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        focus.requestFocus()
    }
    val send = {
        val title = text.text.trim()
        if (title.isNotEmpty() && !busy) {
            busy = true
            scope.launch {
                try {
                    change(title)
                    onClose()
                } catch (e: IOException) {
                    problem = e
                } finally {
                    busy = false
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(heading) },
        text = {
            OutlinedTextField(
                text,
                {
                    // A keyboard also calls when it only marks or unmarks a word, which answers nothing.
                    if (it.text != text.text) problem = null
                    text = it
                },
                Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text(stringResource(R.string.albums_title_label)) },
                singleLine = true,
                isError = problem != null,
                supportingText = problem?.let { { Text(failureText(it)) } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { send() }),
            )
        },
        confirmButton = { TextButton(send, enabled = !busy && text.text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton({ onClose() }, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}
