package app.fotela.android.ui.share

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.fotela.library.LibraryClient
import app.fotela.library.changeCollectLink
import app.fotela.library.collectLink
import app.fotela.library.leaveOut
import app.fotela.library.letIn
import app.fotela.library.makeCollectLink
import app.fotela.library.removeCollectLink
import app.fotela.library.waiting
import app.fotela.server.ServerException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.CollectAnswer
import uniffi.fotela_app_core.CollectChange
import uniffi.fotela_app_core.TimelineItem
import uniffi.fotela_app_core.WaitingAsset
import uniffi.fotela_app_core.WaitingSummary
import uniffi.fotela_app_core.waitingItems
import uniffi.fotela_app_core.waitingSummary

/** What waits in an album, worked out once for the card. */
@Immutable
class Waiting(val ids: List<String>, val summary: WaitingSummary, val first: List<TimelineItem>)

/**
 * What the share sheet knows of an album's link. The link's token is held here and nowhere else: a
 * view model outlives turning the phone, but is not saved with the screen's state.
 */
class CollectModel : ViewModel() {
    /** Null when the album has no link, or before it was read. */
    var answer by mutableStateOf<CollectAnswer?>(null)
        private set
    var waiting by mutableStateOf<Waiting?>(null)
        private set

    /** The server said this account may not collect here, so the section is not shown. */
    var hidden by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set

    /** Why the latest reading failed. */
    var problem by mutableStateOf<IOException?>(null)
        private set

    private var source: LibraryClient? = null

    // Goes up with each answer to a change, so that a reading that began before it does not undo it.
    private var version = 0

    suspend fun load(client: LibraryClient, album: String) {
        if (source !== client) {
            source = client
            answer = null
            waiting = null
            hidden = false
            loaded = false
        }
        val before = version
        try {
            val link = client.collectLink(album)
            // Only a card is lost when this cannot be read.
            val asset = try {
                client.waiting(album)
            } catch (_: IOException) {
                emptyList()
            }
            val summary = summarise(asset)
            if (version != before || source !== client) return
            answer = link
            waiting = summary
            hidden = false
            problem = null
            loaded = true
        } catch (e: ServerException) {
            if (version != before || source !== client) return
            if (e.status == 403) {
                answer = null
                hidden = true
                loaded = true
            } else {
                problem = e
            }
        } catch (e: IOException) {
            if (source === client) problem = e
        }
    }

    /** A link that was not there is made, and shown with its token. Where there is one already, that one is. */
    suspend fun make(client: LibraryClient, album: String, ends: String?, review: Boolean) {
        try {
            val made = client.makeCollectLink(album, ends, review, guestsSee = false)
            version++
            answer = made
            problem = null
        } catch (e: ServerException) {
            load(client, album)
            if (e.status != 409) throw e
        } catch (e: IOException) {
            load(client, album)
            throw e
        }
    }

    /** One change; the answer has no token, so the one known stays. */
    suspend fun change(client: LibraryClient, album: String, change: CollectChange) {
        val current = answer ?: return
        try {
            val link = client.changeCollectLink(album, current.link.linkId, change)
            version++
            answer = CollectAnswer(link, current.token, current.shareOrigin)
            problem = null
        } catch (e: IOException) {
            load(client, album)
            throw e
        }
    }

    suspend fun remove(client: LibraryClient, album: String) {
        val current = answer ?: return
        try {
            client.removeCollectLink(album, current.link.linkId)
            version++
            answer = null
            problem = null
        } catch (e: IOException) {
            load(client, album)
            throw e
        }
    }

    /**
     * Lets in, or leaves out, everything that waits. [around] is what must go on whatever comes of
     * it, since a part may have been done: the library's counts are read again.
     */
    suspend fun settle(client: LibraryClient, album: String, letIn: Boolean, around: suspend (suspend () -> Unit) -> Unit) {
        val ids = waiting?.ids.orEmpty()
        if (ids.isEmpty()) return
        try {
            around { if (letIn) client.letIn(album, ids) else client.leaveOut(album, ids) }
        } finally {
            load(client, album)
        }
    }

    private suspend fun summarise(assets: List<WaitingAsset>): Waiting = withContext(Dispatchers.Default) {
        Waiting(assets.map { it.id }, waitingSummary(assets), waitingItems(assets).take(CARD_PICTURES))
    }

    private companion object {
        const val CARD_PICTURES = 3
    }
}
