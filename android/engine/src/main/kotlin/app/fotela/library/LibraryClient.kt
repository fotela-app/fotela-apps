package app.fotela.library

import app.fotela.server.RedirectException
import app.fotela.server.Server
import app.fotela.server.ServerException
import java.io.IOException
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.AssetDetail
import uniffi.fotela_app_core.Change
import uniffi.fotela_app_core.CoreException
import uniffi.fotela_app_core.DeviceAccount
import uniffi.fotela_app_core.FaceQueue
import uniffi.fotela_app_core.FacesState
import uniffi.fotela_app_core.Filter
import uniffi.fotela_app_core.LibraryInfo
import uniffi.fotela_app_core.MonthCount
import uniffi.fotela_app_core.NamedPerson
import uniffi.fotela_app_core.SearchFilters
import uniffi.fotela_app_core.SearchPage
import uniffi.fotela_app_core.SearchState
import uniffi.fotela_app_core.TagCount
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.TrashPage
import uniffi.fotela_app_core.albumAssetsPath
import uniffi.fotela_app_core.albumPath
import uniffi.fotela_app_core.albumsPath
import uniffi.fotela_app_core.assetPath
import uniffi.fotela_app_core.changeBody
import uniffi.fotela_app_core.changePath
import uniffi.fotela_app_core.collectionIdsPath
import uniffi.fotela_app_core.collectionPath
import uniffi.fotela_app_core.discoveryPath
import uniffi.fotela_app_core.faceQueuePath
import uniffi.fotela_app_core.facesPath
import uniffi.fotela_app_core.librariesPath
import uniffi.fotela_app_core.libraryPeoplePath
import uniffi.fotela_app_core.monthPath
import uniffi.fotela_app_core.monthsPath
import uniffi.fotela_app_core.newOpId
import uniffi.fotela_app_core.photoSearchPath
import uniffi.fotela_app_core.readAlbum
import uniffi.fotela_app_core.readAlbums
import uniffi.fotela_app_core.readAsset
import uniffi.fotela_app_core.readChangeAnswer
import uniffi.fotela_app_core.readFaceQueue
import uniffi.fotela_app_core.readFacesState
import uniffi.fotela_app_core.readIds
import uniffi.fotela_app_core.readLibraries
import uniffi.fotela_app_core.readMonths
import uniffi.fotela_app_core.readNamedPeople
import uniffi.fotela_app_core.readPage
import uniffi.fotela_app_core.readSearchPage
import uniffi.fotela_app_core.readSearchState
import uniffi.fotela_app_core.readSession
import uniffi.fotela_app_core.readTags
import uniffi.fotela_app_core.readTrashPage
import uniffi.fotela_app_core.searchStatePath
import uniffi.fotela_app_core.serverCanSearch
import uniffi.fotela_app_core.sessionPath
import uniffi.fotela_app_core.splitChange
import uniffi.fotela_app_core.tagsPath
import uniffi.fotela_app_core.trashPath
import uniffi.fotela_app_core.undatedPath

/** The core refused what was to be asked, such as an empty name, or could not read what was answered. */
class NotUnderstood(cause: CoreException) : IOException(cause.message, cause)

/**
 * The server's libraries: reading them, and asking for the changes a person makes. Every failure is
 * an [IOException]: a [ServerException] when the server refused.
 */
class LibraryClient(
    val server: Server,
    /** The server refused this phone's token, with its code. Called before the failure is thrown. */
    private val onRefused: suspend (String?) -> Unit = {},
) {
    /** Those this account may see, be it only to look. */
    suspend fun libraries(): List<LibraryInfo> = read({ librariesPath() }) { all -> readLibraries(all).filter { it.level in LEVELS } }

    suspend fun account(): DeviceAccount? = read({ sessionPath() }, how = ::readSession)

    suspend fun months(slug: String): List<MonthCount> = read({ monthsPath(slug) }, how = ::readMonths)

    /** The whole of a month, `2026-10`, newest first. */
    suspend fun month(slug: String, month: String): List<TimelineItem> = pages { monthPath(slug, month, it, PAGE) }

    suspend fun undated(slug: String): List<TimelineItem> = pages { undatedPath(slug, it, PAGE) }

    suspend fun asset(id: String): AssetDetail = read({ assetPath(id) }, how = ::readAsset)

    suspend fun albums(slug: String): List<Album> = read({ albumsPath(slug) }, how = ::readAlbums)

    suspend fun album(id: String): Album = read({ albumPath(id) }, how = ::readAlbum)

    suspend fun albumItems(id: String): List<TimelineItem> = pages { albumAssetsPath(id, it, PAGE) }

    suspend fun tags(slug: String): List<TagCount> = read({ tagsPath(slug) }, how = ::readTags)

    suspend fun collection(slug: String, filter: Filter): List<TimelineItem> = pages { collectionPath(slug, filter, it, PAGE) }

    /** The first [limit] photos of [filter], 200 at most: for a cover or a preview. */
    suspend fun first(slug: String, filter: Filter, limit: Int): List<TimelineItem> =
        read({ collectionPath(slug, filter, null, limit.toUInt()) }, how = ::readPage).items

    /** How many photos [filter] holds, without reading them. */
    suspend fun count(slug: String, filter: Filter): Int = read({ collectionIdsPath(slug, filter) }) { readIds(it).size }

    /** One page of the trash; [after] is the `next` of the one before. */
    suspend fun trash(slug: String, after: String? = null): TrashPage = read({ trashPath(slug, after, PAGE) }, how = ::readTrashPage)

    /** Whether the library finds faces. Refused with 404 when that is not for this account. */
    suspend fun facesState(slug: String): FacesState = read({ facesPath(slug) }, how = ::readFacesState)

    /** The people named in the library, the most photographed first. Not the accounts. */
    suspend fun namedPeople(slug: String): List<NamedPerson> = read({ libraryPeoplePath(slug) }) { readNamedPeople(it).people }

    /** Whether this server finds photos by what is in them. */
    suspend fun canSearch(): Boolean = read({ discoveryPath() }, how = ::serverCanSearch)

    suspend fun searchState(slug: String): SearchState = read({ searchStatePath(slug) }, how = ::readSearchState)

    /** One page of the photos nearest to [words], which go into the request and nowhere else. */
    suspend fun search(slug: String, words: String, filters: SearchFilters, after: String? = null): SearchPage =
        read({ photoSearchPath(slug, words, filters, after) }, server.slow, ::readSearchPage)

    /**
     * Makes [change] in the library and gives the ids the server left out, being no longer there. A
     * long list goes in parts; when one fails, those before it stay made.
     */
    suspend fun change(slug: String, change: Change): List<String> {
        val leftOut = ArrayList<String>()
        for (part in withContext(Dispatchers.Default) { splitChange(change) }) {
            // The answer may be lost after the change was made: the same id asks for it once only.
            val (path, body) = core { changePath(slug, part) to changeBody(newId(), part) }
            val answer = try {
                send(path, body)
            } catch (e: ServerException) {
                throw e
            } catch (e: RedirectException) {
                throw e
            } catch (_: IOException) {
                send(path, body)
            }
            leftOut += answer
        }
        return leftOut
    }

    /** The questions about faces to ask next. */
    suspend fun faceQueue(slug: String): FaceQueue = read({ faceQueuePath(slug, null) }, how = ::readFaceQueue)

    /** Asks for [change] once, under an id the caller keeps: asked again under it, it is made once only. */
    suspend fun send(slug: String, change: Change, id: String) {
        val (path, body) = core { changePath(slug, change) to changeBody(id, change) }
        send(path, body)
    }

    private suspend fun send(path: String, body: String): List<String> {
        val answer = asking { server.post(path, body) }
        return core { readChangeAnswer(answer).leftOut }
    }

    private suspend fun pages(path: (after: String?) -> String): List<TimelineItem> {
        val all = ArrayList<TimelineItem>()
        var after: String? = null
        do {
            val page = read({ path(after) }, how = ::readPage)
            all += page.items
            after = page.next.takeIf { page.more }
        } while (after != null)
        return all
    }

    /** A change that goes by a route of its own. Sent once: made twice, some of them would count twice. */
    internal suspend fun <T> ask(path: () -> String, body: () -> String = { "{}" }, how: (String) -> T): T {
        val (where, what) = core { path() to body() }
        val answer = asking { server.post(where, what) }
        return core { how(answer) }
    }

    internal suspend fun <T> read(path: () -> String, client: OkHttpClient? = null, how: (String) -> T): T {
        val where = core(path)
        val answer = asking { if (client == null) server.get(where) else server.get(where, client) }
        return core { how(answer) }
    }

    /** Off the main thread: an answer, or a list of photos to change, can be long. */
    internal suspend fun <T> core(work: () -> T): T = withContext(Dispatchers.Default) {
        try {
            work()
        } catch (e: CoreException) {
            throw NotUnderstood(e)
        }
    }

    internal suspend fun <T> asking(ask: suspend () -> T): T = try {
        ask()
    } catch (e: ServerException) {
        if (e.needsLogin) onRefused(e.code)
        throw e
    }

    companion object {
        private val LEVELS = setOf("reader", "writer", "owner")

        /** Items asked for at a time. */
        private val PAGE = 200u
        private val random = SecureRandom()

        /** A new id for a change, an album or a person: the server takes the same kind for all. */
        fun newId(): String = newOpId(System.currentTimeMillis().toULong(), ByteArray(10).also(random::nextBytes))
    }
}
