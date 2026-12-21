package app.fotela.android.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.fotela.account.Account
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.data.PhonePhoto
import app.fotela.android.data.ServerAccount
import app.fotela.android.ui.account.AboutScreen
import app.fotela.android.ui.account.DevicesScreen
import app.fotela.android.ui.account.Licence
import app.fotela.android.ui.account.LicenceScreen
import app.fotela.android.ui.account.NewPasswordScreen
import app.fotela.android.ui.account.OpenedLink
import app.fotela.android.ui.account.OwnNameScreen
import app.fotela.android.ui.account.ServerScreen
import app.fotela.android.ui.account.SignInScreen
import app.fotela.android.ui.account.Signer
import app.fotela.android.ui.account.Told
import app.fotela.android.ui.albums.AlbumScreen
import app.fotela.android.ui.albums.Collected
import app.fotela.android.ui.albums.CollectionScreen
import app.fotela.android.ui.albums.TagsScreen
import app.fotela.android.ui.family.AccountDevicesScreen
import app.fotela.android.ui.family.AccountScreen
import app.fotela.android.ui.family.FamilyScreen
import app.fotela.android.ui.family.GroupScreen
import app.fotela.android.ui.family.InvitationScreen
import app.fotela.android.ui.family.InviteScreen
import app.fotela.android.ui.family.MemberScreen
import app.fotela.android.ui.people.IsThisYouScreen
import app.fotela.android.ui.people.PeopleScreen
import app.fotela.android.ui.people.PersonScreen
import app.fotela.android.ui.people.WhoIsScreen
import app.fotela.android.ui.people.asksWhoYouAre
import app.fotela.android.ui.review.ReviewScreen
import app.fotela.android.ui.share.AlbumShownToScreen
import app.fotela.android.ui.share.LibraryAccessScreen
import app.fotela.android.ui.share.SharedScreen
import app.fotela.android.ui.share.WaitingScreen
import app.fotela.android.ui.sync.FoldersScreen
import app.fotela.android.ui.sync.NotSentScreen
import app.fotela.android.ui.sync.SetupScreen
import app.fotela.android.ui.sync.SyncScreen
import app.fotela.android.ui.trash.TrashScreen
import app.fotela.android.ui.viewer.LibraryViewerScreen
import app.fotela.android.ui.viewer.PhoneViewerScreen
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.TimelineItem
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** The library [slug], or the one the Photos tab was last asked to show; null while there is none. */
@Composable
fun rememberLibrary(slug: String? = null): Library? {
    val libraries = LocalContext.current.app.libraries
    val state by libraries.state.collectAsStateWithLifecycle()
    return remember(state, slug) { libraries.library(slug, state) }
}

/** The server as this account sees it; null while logged out. */
@Composable
fun rememberServerAccount(): ServerAccount? {
    val libraries = LocalContext.current.app.libraries
    val state by libraries.state.collectAsStateWithLifecycle()
    return remember(state) { libraries.account(state) }
}

/** The login of this phone, as the phone keeps it; null while logged out. */
@Composable
private fun rememberThisPhone(): Account? {
    val who by LocalContext.current.app.session.who.collectAsStateWithLifecycle()
    return who?.account
}

/** Whom a browser is signed in as from this phone; null until it was read. */
@Composable
private fun rememberSigner(): Signer? {
    val app = LocalContext.current.app
    val who by app.session.who.collectAsStateWithLifecycle()
    val state by app.libraries.state.collectAsStateWithLifecycle()
    val now = who ?: return null
    val account = now.account ?: return Signer.Nobody
    if (now.needsLogin) return Signer.NeedsLogin
    val client = state.client ?: return null
    return remember(client, account) { Signer.Person(client, account.login) }
}

/** The screens that cover the whole window, the four places' bar included. */
object Full {
    const val HOME = "home"
    const val SIGN_IN = "sign-in"
    const val OWN_NAME = "own-name"
    const val PASSWORD = "password"
    const val DEVICES = "devices"
    const val SERVER = "server"
    const val ABOUT = "about"
    const val LICENCE = "licence/{which}"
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
    const val WHO_IS = "person/{person}/who"
    const val IS_THIS_YOU = "is-this-you"
    const val FAMILY = "family"
    const val ACCOUNT = "family/account/{account}"
    const val ACCOUNT_DEVICES = "family/account/{account}/devices"
    const val MEMBER = "family/member/{member}"
    const val GROUP = "family/group/{group}"
    const val NEW_GROUP = "family/new-group"
    const val INVITE = "family/invite"
    const val INVITATION = "family/invitation/{link}"
    const val SHARED = "shared"
    const val ACCESS = "access/{library}"
    const val SHOWN_TO = "album/{album}/shown-to"
    const val WAITING = "album/{album}/waiting"

    fun licence(which: Licence) = "licence/${which.name}"
    fun album(id: String) = "album/${Uri.encode(id)}"
    fun person(id: String) = "person/${Uri.encode(id)}"
    fun whoIs(person: String) = "${person(person)}/who"
    fun account(id: String) = "family/account/${Uri.encode(id)}"
    fun devicesOf(id: String) = "${account(id)}/devices"
    fun member(id: String) = "family/member/${Uri.encode(id)}"
    fun group(id: String) = "family/group/${Uri.encode(id)}"
    fun invitation(link: String) = "family/invitation/${Uri.encode(link)}"
    fun access(library: String) = "access/${Uri.encode(library)}"
    fun shownTo(album: String) = "${album(album)}/shown-to"
    fun waiting(album: String) = "${album(album)}/waiting"
    fun collection(of: Collected) = "collection/${of.code()}"
}

/** The same for photos of the server. */
private class OpenedItems : ViewModel() {
    var all = emptyList<TimelineItem>()
    var first = ""
    var album: Album? = null
    var shownOnly = false
}

/** The phone's photos the viewer goes through, and the one it begins with. Empty after Android ended the app. */
private class OpenedPhotos : ViewModel() {
    var all = emptyList<PhonePhoto>()
    var first = ""
}

/** Whether the notification that this phone was logged out was pressed, until that is answered. */
class LoginNotice : ViewModel() {
    var pressed by mutableStateOf(false)
}

/**
 * Everything the window shows: [Home] with its four places, and over it the [Full] screens. What
 * opens inside a place, under the bar, belongs to [Home].
 */
@Composable
fun Screens(link: OpenedLink, notice: LoginNotice) {
    val nav = rememberNavController()
    // Of the activity, not of a screen: the list is too long for a route's arguments.
    val opened = viewModel { OpenedPhotos() }
    val items = viewModel { OpenedItems() }
    var goTo by rememberSaveable { mutableStateOf<Place?>(null) }
    // Set by the first login on this phone, and asked once everything else of it is done.
    var askWho by rememberSaveable { mutableStateOf(false) }
    NavHost(nav, startDestination = Full.HOME, Modifier.fillMaxSize().background(colours.bg)) {
        fun open(route: String) = nav.navigate(route) { launchSingleTop = true }
        // By name: a second press while the screen leaves would otherwise close the one under it.
        fun close(route: String) {
            nav.popBackStack(route, inclusive = true)
        }
        fun openItem(all: List<TimelineItem>, one: TimelineItem, album: Album?, shownOnly: Boolean = false) {
            items.shownOnly = shownOnly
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

        /** A screen about the server's people; it closes after logging out. */
        fun ofAccount(route: String, content: @Composable (ServerAccount, NavBackStackEntry) -> Unit) = composable(route) { entry ->
            val account = rememberServerAccount()
            if (account == null) LaunchedEffect(Unit) { close(route) } else content(account, entry)
        }
        composable(Full.HOME) {
            val account = rememberServerAccount()
            LaunchedEffect(askWho, account) {
                if (!askWho || account == null || account.libraries.isEmpty()) return@LaunchedEffect
                val asks = asksWhoYouAre(account)
                askWho = false
                if (asks) open(Full.IS_THIS_YOU)
            }
            Home(goTo = goTo, onThere = { goTo = null }, open = ::open, openPhoto = { all, photo ->
                opened.all = all
                opened.first = photo.file.asset
                open(Full.PHONE_PHOTO)
            }, openItem = { all, one, album -> openItem(all, one, album) })
        }
        composable(Full.PHONE_PHOTO) { PhoneViewerScreen(opened.all, opened.first, onClose = { close(Full.PHONE_PHOTO) }) }
        ofLibrary(Full.LIBRARY_PHOTO) { own, _ ->
            // Remembered: the viewer begins again with another library.
            val library = remember(own, items.shownOnly) { if (items.shownOnly) own.shownOnly() else own }
            LibraryViewerScreen(
                library, items.all, items.first, items.album, onAlbum = { open(Full.album(it)) }, onPerson = { open(Full.person(it)) }, onClose = { close(Full.LIBRARY_PHOTO) },
            )
        }
        ofLibrary(Full.ALBUM) { library, entry ->
            val album = entry.arguments?.getString("album").orEmpty()
            AlbumScreen(
                library, album, onOpen = { all, one, of -> openItem(all, one, of) }, onBack = { close(Full.ALBUM) },
                onOpenShown = { all, one -> openItem(all, one, null, shownOnly = true) },
                onShownTo = { open(Full.shownTo(album)) }, onWaiting = { open(Full.waiting(album)) },
            )
        }
        ofLibrary(Full.SHOWN_TO) { library, entry ->
            rememberServerAccount()?.let { AlbumShownToScreen(library, it, entry.arguments?.getString("album").orEmpty(), onBack = { close(Full.SHOWN_TO) }) }
        }
        ofLibrary(Full.WAITING) { library, entry -> WaitingScreen(library, entry.arguments?.getString("album").orEmpty(), onBack = { close(Full.WAITING) }) }
        ofLibrary(Full.COLLECTION) { library, entry ->
            CollectionScreen(library, Collected.of(entry.arguments?.getString("of").orEmpty()), onOpen = { all, one -> openItem(all, one, null) }, onBack = { close(Full.COLLECTION) })
        }
        ofLibrary(Full.TAGS) { library, _ -> TagsScreen(library, onTag = { open(Full.collection(Collected.Tag(it))) }, onBack = { close(Full.TAGS) }) }
        ofLibrary(Full.TRASH) { library, _ -> TrashScreen(library, onBack = { close(Full.TRASH) }) }
        ofLibrary(Full.PEOPLE) { library, _ ->
            PeopleScreen(library, onPerson = { open(Full.person(it)) }, onReview = { open(Full.REVIEW) }, onBack = { close(Full.PEOPLE) })
        }
        ofLibrary(Full.PERSON) { library, entry ->
            val person = entry.arguments?.getString("person").orEmpty()
            PersonScreen(
                library, person, onOpen = { all, one -> openItem(all, one, null) }, onBack = { close(Full.PERSON) }, onWho = { open(Full.whoIs(it)) },
            )
        }
        ofLibrary(Full.REVIEW) { library, _ -> ReviewScreen(library, onPhoto = { openItem(listOf(it), it, null) }, onBack = { close(Full.REVIEW) }) }
        ofLibrary(Full.WHO_IS) { library, entry ->
            rememberServerAccount()?.let { WhoIsScreen(library, it, entry.arguments?.getString("person").orEmpty(), onBack = { close(Full.WHO_IS) }) }
        }
        ofAccount(Full.IS_THIS_YOU) { account, _ -> IsThisYouScreen(account, onDone = { close(Full.IS_THIS_YOU) }) }
        ofAccount(Full.FAMILY) { account, _ ->
            FamilyScreen(
                account, onAccount = { open(Full.account(it)) }, onMember = { open(Full.member(it)) }, onInvite = { open(Full.INVITE) },
                onInvitation = { open(Full.invitation(it)) }, onGroup = { open(if (it == null) Full.NEW_GROUP else Full.group(it)) }, onBack = { close(Full.FAMILY) },
            )
        }
        ofAccount(Full.ACCOUNT) { account, entry ->
            val id = entry.arguments?.getString("account").orEmpty()
            AccountScreen(account, id, onDevices = { open(Full.devicesOf(id)) }, onBack = { close(Full.ACCOUNT) })
        }
        ofAccount(Full.ACCOUNT_DEVICES) { account, entry ->
            AccountDevicesScreen(account, entry.arguments?.getString("account").orEmpty(), onBack = { close(Full.ACCOUNT_DEVICES) })
        }
        ofAccount(Full.MEMBER) { account, entry -> MemberScreen(account, entry.arguments?.getString("member").orEmpty(), onBack = { close(Full.MEMBER) }) }
        ofAccount(Full.GROUP) { account, entry -> GroupScreen(account, entry.arguments?.getString("group"), onDone = { close(Full.GROUP) }) }
        ofAccount(Full.NEW_GROUP) { account, _ -> GroupScreen(account, null, onDone = { close(Full.NEW_GROUP) }) }
        ofAccount(Full.INVITE) { account, _ -> InviteScreen(account, onDone = { close(Full.INVITE) }) }
        ofAccount(Full.INVITATION) { account, entry ->
            InvitationScreen(account, entry.arguments?.getString("link").orEmpty(), onDone = { close(Full.INVITATION) })
        }
        ofAccount(Full.SHARED) { account, _ ->
            val app = LocalContext.current.app
            SharedScreen(
                account, onAlbum = { open(Full.album(it)) }, onBack = { close(Full.SHARED) },
                onLibrary = {
                    app.libraries.show(it)
                    goTo = Place.Photos
                    close(Full.SHARED)
                },
            )
        }
        ofAccount(Full.ACCESS) { account, entry ->
            LibraryAccessScreen(account, entry.arguments?.getString("library").orEmpty(), onAlbum = { open(Full.album(it)) }, onBack = { close(Full.ACCESS) })
        }
        composable(Full.SIGN_IN) {
            val browser = link.browser
            // Gone after Android ended the app: the code is in no saved state.
            if (browser == null) LaunchedEffect(Unit) { close(Full.SIGN_IN) } else SignInScreen(browser, rememberSigner(), onClose = { link.close(); close(Full.SIGN_IN) })
        }
        ofAccount(Full.OWN_NAME) { account, _ -> OwnNameScreen(account, onDone = { close(Full.OWN_NAME) }) }
        ofAccount(Full.PASSWORD) { account, _ ->
            val phone = rememberThisPhone()
            NewPasswordScreen(account, phone?.login.orEmpty(), phone?.deviceId.orEmpty(), onDone = { close(Full.PASSWORD) })
        }
        ofAccount(Full.DEVICES) { account, _ -> DevicesScreen(account, rememberThisPhone()?.deviceId.orEmpty(), onBack = { close(Full.DEVICES) }) }
        ofAccount(Full.SERVER) { account, _ -> ServerScreen(account, onBack = { close(Full.SERVER) }) }
        composable(Full.ABOUT) { AboutScreen(onLicence = { open(Full.licence(it)) }, onBack = { close(Full.ABOUT) }) }
        composable(Full.LICENCE) { entry ->
            LicenceScreen(Licence.entries.find { it.name == entry.arguments?.getString("which") } ?: Licence.App, onBack = { close(Full.LICENCE) })
        }
        composable(Full.LOGIN) {
            LoginScreen(
                link, onClose = { close(Full.LOGIN) },
                onDone = { askWho = true; nav.navigate(Full.SETUP) { popUpTo(Full.LOGIN) { inclusive = true } } },
            )
        }
        composable(Full.LOGIN_AGAIN) { LoginAgainScreen(link, onClose = { close(Full.LOGIN_AGAIN) }, onDone = { close(Full.LOGIN_AGAIN) }) }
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
    val app = LocalContext.current.app
    LaunchedEffect(notice.pressed) {
        if (!notice.pressed) return@LaunchedEffect
        // The person may have logged in again before they pressed it.
        val needed = app.session.who.filterNotNull().first().needsLogin
        notice.pressed = false
        if (needed) nav.navigate(Full.LOGIN_AGAIN) { launchSingleTop = true }
    }
    LaunchedEffect(link.browser) { if (link.browser != null) nav.navigate(Full.SIGN_IN) { launchSingleTop = true } }
    LaunchedEffect(link.phone) {
        if (link.phone == null) return@LaunchedEffect
        val who = app.session.who.filterNotNull().first()
        val account = who.account
        when {
            account == null -> nav.navigate(Full.LOGIN) { launchSingleTop = true }
            who.needsLogin -> nav.navigate(Full.LOGIN_AGAIN) { launchSingleTop = true }
            else -> link.refuse(OpenedLink.Refusal.LoggedInAlready(account))
        }
    }
    link.Told()
}
