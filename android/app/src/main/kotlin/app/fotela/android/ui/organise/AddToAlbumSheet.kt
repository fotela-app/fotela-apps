package app.fotela.android.ui.organise

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.rememberReading
import app.fotela.library.LibraryClient
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import java.io.IOException
import kotlinx.coroutines.launch
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.Change

/** The size of a cover, and of the square that makes a new album. */
private val COVER = 56.dp

/** Puts the photos with the ids [assets] into an album, or a new one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToAlbumSheet(
    library: Library,
    assets: List<String>,
    onClose: () -> Unit,
    onAdded: () -> Unit = onClose,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    val albums = rememberReading(library, "organise/albums") { it.albums(library.slug) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // "" is the new album; null is nothing being added.
    var adding by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<IOException?>(null) }
    var left by rememberSaveable { mutableStateOf<Int?>(null) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf("") }
    // An album that was made and could not be filled: trying again fills it and makes no other.
    var madeId by rememberSaveable { mutableStateOf<String?>(null) }
    var madeTitle by rememberSaveable { mutableStateOf("") }

    fun finish(gone: Int) = if (gone == 0) onAdded() else left = gone

    fun add(id: String) {
        if (adding != null) return
        adding = id
        problem = null
        scope.launch {
            try {
                finish(library.change(Change.AlbumAdd(id, assets)))
            } catch (e: IOException) {
                problem = e
            } finally {
                adding = null
            }
        }
    }

    fun create(named: String) {
        if (adding != null) return
        adding = ""
        problem = null
        scope.launch {
            try {
                finish(
                    library.toTheEnd {
                        val id = madeId?.takeIf { named == madeTitle } ?: LibraryClient.newId().also {
                            library.change(Change.AlbumCreate(it, named))
                            madeId = it
                            madeTitle = named
                        }
                        library.change(Change.AlbumAdd(id, assets))
                    },
                )
            } catch (e: IOException) {
                problem = e
            } finally {
                adding = null
            }
        }
    }

    ModalBottomSheet(if (left != null) onAdded else onClose) {
        Column(Modifier.fillMaxSize()) {
            Text(
                stringResource(R.string.organise_add_to_album),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            left?.let { gone ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(pluralStringResource(R.plurals.organise_left_out, gone, gone), Modifier.weight(1f), color = colours.warnInk)
                    TextButton(onAdded) { Text(stringResource(R.string.organise_ok)) }
                }
            }
            problem?.let { Text(failureText(it), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colours.danger) }
            Read(albums, again = { context.app.libraries.refresh() }) { all ->
                val free = adding == null && left == null
                LazyColumn(Modifier.fillMaxSize()) {
                    item {
                        Choice(stringResource(R.string.organise_new_album), null, free, adding == "", {
                            Box(Modifier.size(COVER).clip(RoundedCornerShape(12.dp)).background(colours.tint), contentAlignment = Alignment.Center) {
                                Icon(Icons.Plus, contentDescription = null, tint = colours.tintInk)
                            }
                        }) {
                            asking = true
                            title = madeTitle
                        }
                    }
                    items(all, key = { it.albumId }) { album ->
                        Choice(album.title, pluralStringResource(R.plurals.organise_album_count, album.count.toInt(), album.count.toInt()), free, adding == album.albumId, {
                            Cover(library, album, imageLoader)
                        }) { add(album.albumId) }
                    }
                }
            }
        }
    }

    if (asking) {
        val named = title.trim()
        val go = {
            asking = false
            create(named)
        }
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.organise_new_album_title)) },
            text = {
                OutlinedTextField(
                    title, { title = it }, label = { Text(stringResource(R.string.organise_album_name)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (named.isNotEmpty()) go() }),
                )
            },
            confirmButton = { TextButton(go, enabled = named.isNotEmpty()) { Text(stringResource(R.string.organise_create)) } },
            dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Choice(title: String, detail: String?, enabled: Boolean, working: Boolean, picture: @Composable () -> Unit, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    picture()
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(detail, color = colours.muted, style = MaterialTheme.typography.bodyMedium)
    }
    if (working) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
}

@Composable
private fun Cover(library: Library, album: Album, imageLoader: ImageLoader) {
    val picture = album.cover?.let { library.picture(it, 256u) }
    Box(Modifier.size(COVER).clip(RoundedCornerShape(12.dp)).background(colours.tile)) {
        if (picture != null) AsyncImage(picture, contentDescription = null, imageLoader = imageLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
