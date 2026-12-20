package app.fotela.android.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.data.PhonePhoto
import app.fotela.android.ui.albums.AlbumScreen
import app.fotela.android.ui.albums.Collected
import app.fotela.android.ui.albums.CollectionScreen
import app.fotela.android.ui.albums.TagsScreen
import app.fotela.android.ui.people.PeopleScreen
import app.fotela.android.ui.people.PersonScreen
import app.fotela.android.ui.review.ReviewScreen
import app.fotela.android.ui.sync.FoldersScreen
import app.fotela.android.ui.sync.NotSentScreen
import app.fotela.android.ui.sync.SetupScreen
import app.fotela.android.ui.sync.SyncScreen
import app.fotela.android.ui.trash.TrashScreen
import app.fotela.android.ui.viewer.LibraryViewerScreen
import app.fotela.android.ui.viewer.PhoneViewerScreen
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.TimelineItem

/** The library [slug], or the one the Photos tab was last asked to show; null while there is none. */
@Composable
fun rememberLibrary(slug: String? = null): Library? {
    val libraries = LocalContext.current.app.libraries
    val state by libraries.state.collectAsStateWithLifecycle()
    return remember(state, slug) { libraries.library(slug, state) }
}

/** The screens that cover the whole window, the four places' bar included. */
object Full {
    const val HOME = "home"
    const val LOGIN = "login"
    const val LOGIN_AGAIN = "login-again"
    const val SETUP = "setup"
    const val SYNC = "sync"
    const val FOLDERS = "folders"
    const val NOT_SENT = "not-sent"
    const val PHONE_PHOTO = "phone-photo"
    const val LIBRARY_PHOTO = "library-photo"
    const val ALBUM = "album/{album}"
    const val COLLECTION = "collection/{of}"
    const val TAGS = "tags"
    const val TRASH = "trash"
    const val PEOPLE = "people"
    const val PERSON = "person/{person}"
    const val REVIEW = "review"

    fun album(id: String) = "album/${Uri.encode(id)}"
    fun person(id: String) = "person/${Uri.encode(id)}"
    fun collection(of: Collected) = "collection/${of.code()}"
}

/** The same for photos of the server. */
private class OpenedItems : ViewModel() {
    var all = emptyList<TimelineItem>()
    var first = ""
    var album: Album? = null
}

/** The phone's photos the viewer goes through, and the one it begins with. Empty after Android ended the app. */
private class OpenedPhotos : ViewModel() {
    var all = emptyList<PhonePhoto>()
    var first = ""
}

/**
 * Everything the window shows: [Home] with its four places, and over it the [Full] screens. What
 * opens inside a place, under the bar, belongs to [Home].
 */
@Composable
fun Screens() {
    val nav = rememberNavController()
    // Of the activity, not of a screen: the list is too long for a route's arguments.
    val opened = viewModel { OpenedPhotos() }
    val items = viewModel { OpenedItems() }
    NavHost(nav, startDestination = Full.HOME, Modifier.fillMaxSize().background(colours.bg)) {
        fun open(route: String) = nav.navigate(route) { launchSingleTop = true }
        // By name: a second press while the screen leaves would otherwise close the one under it.
        fun close(route: String) {
            nav.popBackStack(route, inclusive = true)
        }
        fun openItem(all: List<TimelineItem>, one: TimelineItem, album: Album?) {
            items.all = all
            items.first = one.id
            items.album = album
            open(Full.LIBRARY_PHOTO)
        }

        /** A screen of the library shown; it closes when there is none any more, as after logging out. */
        fun ofLibrary(route: String, content: @Composable (Library, NavBackStackEntry) -> Unit) = composable(route) { entry ->
            val library = rememberLibrary()
            if (library == null) LaunchedEffect(Unit) { close(route) } else content(library, entry)
        }
        composable(Full.HOME) {
            Home(open = ::open, openPhoto = { all, photo ->
                opened.all = all
                opened.first = photo.file.asset
                open(Full.PHONE_PHOTO)
            }, openItem = ::openItem)
        }
        composable(Full.PHONE_PHOTO) { PhoneViewerScreen(opened.all, opened.first, onClose = { close(Full.PHONE_PHOTO) }) }
        ofLibrary(Full.LIBRARY_PHOTO) { library, _ ->
            LibraryViewerScreen(
                library, items.all, items.first, items.album, onAlbum = { open(Full.album(it)) }, onPerson = { open(Full.person(it)) }, onClose = { close(Full.LIBRARY_PHOTO) },
            )
        }
        ofLibrary(Full.ALBUM) { library, entry ->
            AlbumScreen(library, entry.arguments?.getString("album").orEmpty(), onOpen = ::openItem, onBack = { close(Full.ALBUM) })
        }
        ofLibrary(Full.COLLECTION) { library, entry ->
            CollectionScreen(library, Collected.of(entry.arguments?.getString("of").orEmpty()), onOpen = { all, one -> openItem(all, one, null) }, onBack = { close(Full.COLLECTION) })
        }
        ofLibrary(Full.TAGS) { library, _ -> TagsScreen(library, onTag = { open(Full.collection(Collected.Tag(it))) }, onBack = { close(Full.TAGS) }) }
        ofLibrary(Full.TRASH) { library, _ -> TrashScreen(library, onBack = { close(Full.TRASH) }) }
        ofLibrary(Full.PEOPLE) { library, _ ->
            PeopleScreen(library, onPerson = { open(Full.person(it)) }, onReview = { open(Full.REVIEW) }, onBack = { close(Full.PEOPLE) })
        }
        ofLibrary(Full.PERSON) { library, entry ->
            PersonScreen(library, entry.arguments?.getString("person").orEmpty(), onOpen = { all, one -> openItem(all, one, null) }, onBack = { close(Full.PERSON) })
        }
        ofLibrary(Full.REVIEW) { library, _ -> ReviewScreen(library, onPhoto = { openItem(listOf(it), it, null) }, onBack = { close(Full.REVIEW) }) }
        composable(Full.LOGIN) {
            LoginScreen(
                onClose = { close(Full.LOGIN) },
                onDone = { nav.navigate(Full.SETUP) { popUpTo(Full.LOGIN) { inclusive = true } } },
            )
        }
        composable(Full.LOGIN_AGAIN) { LoginAgainScreen(onClose = { close(Full.LOGIN_AGAIN) }, onDone = { close(Full.LOGIN_AGAIN) }) }
        composable(Full.SETUP) { SetupScreen(onDone = { close(Full.SETUP) }, onNotNow = { close(Full.SETUP) }) }
        composable(Full.SYNC) {
            SyncScreen(
                onBack = { close(Full.SYNC) }, onLogInAgain = { open(Full.LOGIN_AGAIN) }, onFolders = { open(Full.FOLDERS) },
                onNotSent = { open(Full.NOT_SENT) }, onChoose = { open(Full.SETUP) },
            )
        }
        composable(Full.FOLDERS) { FoldersScreen(onBack = { close(Full.FOLDERS) }) }
        composable(Full.NOT_SENT) {
            NotSentScreen(onBack = { close(Full.NOT_SENT) }, onLogInAgain = { open(Full.LOGIN_AGAIN) }, onChoose = { open(Full.SETUP) })
        }
    }
}
