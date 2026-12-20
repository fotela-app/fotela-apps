package app.fotela.android.data

import app.fotela.library.LibraryClient
import app.fotela.server.Server
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.DeviceAccount
import uniffi.fotela_app_core.Face
import uniffi.fotela_app_core.LibraryInfo
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.faceCropPath
import uniffi.fotela_app_core.originalPath
import uniffi.fotela_app_core.thumbnailPath
import uniffi.fotela_app_core.trashThumbnailPath

/** One library of the server, as the screens use it. */
class Library(
    val client: LibraryClient,
    val info: LibraryInfo,
    /** Goes up when something may have changed on the server: a screen reads again for each. */
    val round: Int,
    private val scope: CoroutineScope,
    /** The photos are of somebody else's album, and not of this library: they are only looked at. */
    val shownOnly: Boolean = false,
    private val onChanged: suspend () -> Unit,
) {
    val slug: String get() = info.slug

    /** Whether this account may change the library: favourites, tags, albums, the trash. */
    val canWrite: Boolean get() = !shownOnly && (info.level == "writer" || info.level == "owner")

    /** For the photos of an album that is shown to this account and belongs to another library. */
    fun shownOnly() = Library(client, info, round, scope, shownOnly = true, onChanged)

    /**
     * Makes a change and has every screen read again, also when only a part of it was made. Gives
     * how many photos were no longer in the library. It goes on when the screen that asked closes.
     */
    suspend fun change(change: Change): Int = scope.async {
        try {
            client.change(slug, change).size
        } finally {
            scope.launch { onChanged() }
        }
    }.await()

    /** Several steps that belong together: they all happen, also when the screen that asked closes. */
    suspend fun <T> toTheEnd(steps: suspend () -> T): T = scope.async { steps() }.await()

    /** The address of a picture of [item], 256 or 1440 at its longer side; null when it can have none. */
    fun picture(item: TimelineItem, edge: UInt, inTrash: Boolean = false): String? = when {
        !item.thumb -> null
        inTrash -> address(trashThumbnailPath(item.id, edge, item.version))
        else -> address(thumbnailPath(item.id, edge, item.version))
    }

    /** The address of the file itself, or of a Live Photo's video. */
    fun original(item: TimelineItem, liveVideo: Boolean = false): String = address(originalPath(item.id, liveVideo))

    /** The address of [face] cut from its photo, at least [pixels] wide where the server cuts that large. */
    fun face(face: Face, pixels: Int): String {
        // Few sizes, so that one picture serves several screens.
        val size = FACE_SIZES.firstOrNull { it >= pixels } ?: FACE_SIZES.last()
        return address(faceCropPath(face.asset, face.faceBox, size.toUInt()))
    }

    private fun address(path: String) = client.server.url(path).toString()
}

private val FACE_SIZES = listOf(96, 160, 320)

/** The server as this account sees it, for the screens that are about people and not about one library. */
class ServerAccount(
    val client: LibraryClient,
    val libraries: List<LibraryInfo>,
    /** Null until it was read. */
    val account: DeviceAccount?,
    /** Goes up when something may have changed on the server: a screen reads again for each. */
    val round: Int,
    private val scope: CoroutineScope,
    private val onChanged: suspend () -> Unit,
) {
    val administrator: Boolean get() = account?.role == "administrator"

    fun library(slug: String): Library? = libraries.find { it.slug == slug }?.let { Library(client, it, round, scope, onChanged = onChanged) }

    /**
     * Asks for a change and has every screen read again, also when it was refused. It goes on when
     * the screen that asked closes.
     */
    suspend fun <T> change(ask: suspend (LibraryClient) -> T): T = scope.async {
        try {
            ask(client)
        } finally {
            scope.launch { onChanged() }
        }
    }.await()
}

/** What is known of the server's libraries, and which photos the Photos tab shows. */
data class LibrariesState(
    /** Null while logged out. */
    val client: LibraryClient? = null,
    val all: List<LibraryInfo> = emptyList(),
    /** The one that was chosen to be shown, which may be gone since. */
    val chosen: String? = null,
    /** The one the phone's photos go to. */
    val syncedTo: String? = null,
    /** The Photos tab shows the phone's own photos, not a library. */
    val onPhone: Boolean = true,
    val account: DeviceAccount? = null,
    /** They were read since the login, or since the app started. */
    val known: Boolean = false,
    /** Why the latest reading failed. */
    val problem: IOException? = null,
    /** Goes up when something may have changed on the server: what is on the screen is read again. */
    val round: Int = 0,
) {
    val shown: LibraryInfo? get() = all.find { it.slug == chosen } ?: all.find { it.slug == syncedTo } ?: all.firstOrNull()
    val administrator: Boolean get() = account?.role == "administrator"
}

/** The server's libraries for the whole app. Sync goes on into its own, whichever is shown. */
class Libraries(
    who: StateFlow<Who?>,
    private val store: PhoneStore,
    private val scope: CoroutineScope,
    private val onRefused: suspend (Server, String?) -> Unit,
) {
    private val _state = MutableStateFlow(LibrariesState(chosen = store.shownLibrary, onPhone = store.showsPhone))
    val state: StateFlow<LibrariesState> = _state

    init {
        scope.launch {
            who.filterNotNull().distinctUntilChanged { a, b -> same(a, b) }.collectLatest { now ->
                val server = now.server
                if (now.account == null) {
                    _state.value = LibrariesState(round = _state.value.round + 1)
                } else {
                    val client = server?.let { LibraryClient(it) { code -> onRefused(it, code) } }
                    _state.update { it.copy(client = client, syncedTo = now.account.library) }
                    // Nothing is answered until a new login: what was read stays on the screen.
                    if (!now.needsLogin) refresh()
                }
            }
        }
    }

    private fun same(a: Who, b: Who) =
        a.server?.base == b.server?.base && a.server?.token == b.server?.token && a.needsLogin == b.needsLogin && a.account?.library == b.account?.library

    /** The library [slug], or the one shown; null when there is none of that name, or while logged out. */
    fun library(slug: String? = null, of: LibrariesState = state.value): Library? {
        val client = of.client ?: return null
        val info = (if (slug == null) of.shown else of.all.find { it.slug == slug }) ?: return null
        return Library(client, info, of.round, scope, onChanged = ::refresh)
    }

    /** Null while logged out. */
    fun account(of: LibrariesState = state.value): ServerAccount? =
        of.client?.let { ServerAccount(it, of.all, of.account, of.round, scope, ::refresh) }

    /** Reads the libraries again, with their counts, and has the screens read again. */
    suspend fun refresh() {
        val client = state.value.client ?: return
        try {
            val all = client.libraries()
            val account = client.account()
            _state.update { if (it.client !== client) it else it.copy(all = all, account = account, known = true, problem = null, round = it.round + 1) }
        } catch (e: IOException) {
            _state.update { if (it.client !== client) it else it.copy(problem = e, round = it.round + 1) }
        }
    }

    fun show(slug: String) = choose(slug, onPhone = false)

    fun showPhone() = choose(state.value.chosen, onPhone = true)

    private fun choose(slug: String?, onPhone: Boolean) {
        _state.update { it.copy(chosen = slug, onPhone = onPhone) }
        scope.launch { withContext(Dispatchers.IO) { store.show(slug, onPhone) } }
    }
}
