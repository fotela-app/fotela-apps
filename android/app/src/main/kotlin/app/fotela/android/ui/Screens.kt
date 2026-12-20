package app.fotela.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.data.PhonePhoto
import app.fotela.android.ui.sync.FoldersScreen
import app.fotela.android.ui.sync.NotSentScreen
import app.fotela.android.ui.sync.SetupScreen
import app.fotela.android.ui.sync.SyncScreen
import app.fotela.android.ui.viewer.PhoneViewerScreen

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
    NavHost(nav, startDestination = Full.HOME, Modifier.fillMaxSize().background(colours.bg)) {
        fun open(route: String) = nav.navigate(route) { launchSingleTop = true }
        // By name: a second press while the screen leaves would otherwise close the one under it.
        fun close(route: String) {
            nav.popBackStack(route, inclusive = true)
        }
        composable(Full.HOME) {
            Home(open = ::open, openPhoto = { all, photo ->
                opened.all = all
                opened.first = photo.file.asset
                open(Full.PHONE_PHOTO)
            }, openItem = { _, _ -> })
        }
        composable(Full.PHONE_PHOTO) { PhoneViewerScreen(opened.all, opened.first, onClose = { close(Full.PHONE_PHOTO) }) }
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
