package app.fotela.android.ui.albums

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Icons
import app.fotela.android.ui.Read
import app.fotela.android.ui.colours
import app.fotela.android.ui.photos.Explain
import app.fotela.android.ui.rememberReading
import app.fotela.library.LibraryClient
import coil3.ImageLoader
import coil3.SingletonImageLoader
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.Filter
import uniffi.fotela_app_core.TimelineItem

/** The Albums tab. [library] is null before there is a server. */
@Composable
fun AlbumsScreen(
    library: Library?,
    onSetUp: () -> Unit,
    onAlbum: (String) -> Unit,
    onCollection: (Collected) -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    if (library == null) {
        Frame(stringResource(R.string.albums)) {
            Explain(stringResource(R.string.albums_no_server_title), stringResource(R.string.albums_no_server_detail), Icons.Albums) {
                FilledTonalButton(onSetUp) { Text(stringResource(R.string.set_up_sync)) }
            }
        }
    } else {
        AlbumsOf(library, onAlbum, onCollection, imageLoader)
    }
}

private class AlbumsRead(val albums: List<Album>, val favourites: Int, val cover: TimelineItem?) {
    val empty: Boolean get() = albums.isEmpty() && favourites == 0
}

/** The narrowest a card is, in dp. */
private const val CARD = 160

/** Room under the last card for the floating button and its margins, in dp. */
private const val CLEAR_OF_BUTTON = 88

@Composable
private fun AlbumsOf(library: Library, onAlbum: (String) -> Unit, onCollection: (Collected) -> Unit, imageLoader: ImageLoader) {
    val context = LocalContext.current
    val reading = rememberReading(library, "albums") { client ->
        val albums = client.albums(library.slug)
        val favourites = client.count(library.slug, Filter.Favorite)
        val cover = if (favourites > 0) client.first(library.slug, Filter.Favorite, 1).firstOrNull() else null
        AlbumsRead(albums, favourites, cover)
    }
    var creating by rememberSaveable { mutableStateOf(false) }
    val showButton = library.canWrite && reading.value?.empty == false
    Frame(
        stringResource(R.string.albums),
        floating = if (showButton) ({
            FloatingActionButton({ creating = true }, containerColor = colours.accent, contentColor = colours.onAccent) {
                Icon(Icons.Plus, stringResource(R.string.albums_new))
            }
        }) else null,
    ) {
        Read(reading, { context.app.libraries.refresh() }) { value ->
            Pulling({ context.app.libraries.refresh() }) {
                if (value.empty) {
                    Explain(stringResource(R.string.albums_empty_title), stringResource(R.string.albums_empty_detail), Icons.Albums) {
                        if (library.canWrite) FilledTonalButton({ creating = true }) { Text(stringResource(R.string.albums_new)) }
                    }
                } else {
                    Cards(value, library, imageLoader, onAlbum, onCollection)
                }
            }
        }
    }
    if (creating) {
        // One id for as long as the dialog is there: asking again after a lost answer makes no second album.
        val id = rememberSaveable { LibraryClient.newId() }
        TitleDialog(
            stringResource(R.string.albums_new), stringResource(R.string.albums_create), "",
            change = { title ->
                library.change(Change.AlbumCreate(id, title))
                onAlbum(id)
            },
            onClose = { creating = false },
        )
    }
}

@Composable
private fun Cards(value: AlbumsRead, library: Library, imageLoader: ImageLoader, onAlbum: (String) -> Unit, onCollection: (Collected) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Two to a row at least, also where the screen is narrow and each is a little under 160.
        val columns = maxOf(2, ((maxWidth.value - 32 + 12) / (CARD + 12)).toInt())
        LazyVerticalGrid(
            GridCells.Fixed(columns), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = CLEAR_OF_BUTTON.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (value.favourites > 0) {
                item(key = "favourites") {
                    AlbumCard(
                        stringResource(R.string.favourites), value.favourites, value.cover, library, imageLoader,
                        { onCollection(Collected.Favourites) }, favourites = true,
                    )
                }
            }
            items(value.albums, key = { it.albumId }) { album ->
                AlbumCard(album.title, album.count.toInt(), album.cover, library, imageLoader, { onAlbum(album.albumId) })
            }
        }
    }
