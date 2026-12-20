package app.fotela.android.ui.people

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.fotela.android.data.Library
import app.fotela.faces.facesAfter
import app.fotela.library.LibraryClient
import app.fotela.server.ServerException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import uniffi.fotela_app_core.Answer
import uniffi.fotela_app_core.AssetFace
import uniffi.fotela_app_core.FaceBox
import uniffi.fotela_app_core.NamedPerson
import uniffi.fotela_app_core.shownFaces

/**
 * What the viewer knows of the faces of the photo it shows. It outlives turning the phone, so an
 * open question still has its face. What it holds belongs to one photo, [of]: for any other
 * [shown] is empty, so that nothing of the last photo is drawn over this one.
 */
internal class PhotoFaces : ViewModel() {
    /** The photo [faces] belong to. */
    var of by mutableStateOf<String?>(null)
        private set
    private var faces by mutableStateOf(emptyList<AssetFace>())

    /** The named people of the library as of the latest round, whom a question offers. */
    var people by mutableStateOf(emptyList<NamedPerson>())
        private set

    private var stateFor: LibraryClient? = null
    private var enabled = false
    private var peopleRound = -1

    /** How many answers were given here: a reading that began before the newest one is not shown. */
    private var answers = 0

    fun shown(id: String): List<AssetFace> = if (of == id) faces else emptyList()

    fun face(id: String, box: FaceBox): AssetFace? = shown(id).firstOrNull { it.faceBox == box }

    /**
     * Reads the faces of the photo [id]. Faces are an extra: what cannot be read is not said, and a
     * later reading that fails leaves what an earlier one found.
     */
    suspend fun read(library: Library, id: String) {
        // The faces of somebody else's library are not for this account.
        if (library.shownOnly) return
        val client = library.client
        if (stateFor !== client) {
            // Another login or server: nothing read for the last one is for this.
            of = null
            faces = emptyList()
            people = emptyList()
            peopleRound = -1
            enabled = try {
                client.facesState(library.slug).enabled
            } catch (e: ServerException) {
                if (e.status != NOT_FOUND) return
                false
            } catch (e: IOException) {
                return
            }
            stateFor = client
        }
        if (!enabled) {
            of = id
            faces = emptyList()
            return
        }
        val mark = answers
        val round = library.round
        if (peopleRound != round) {
            try {
                people = client.namedPeople(library.slug)
                peopleRound = round
            } catch (e: IOException) {
                // The ones known so far are still offered.
            }
        }
        val detail = try {
            client.asset(id)
        } catch (e: IOException) {
            return
        }
        val writer = library.canWrite && detail.trashedAt == null
        val read = withContext(Dispatchers.Default) { shownFaces(detail.faces.orEmpty(), writer) }
        currentCoroutineContext().ensureActive()
        // An answer given while this was on its way has already changed what is shown.
        if (mark != answers) return
        of = id
        faces = read
    }

    /**
     * Changes the faces of the photo [asset] as [answer] does, at once. False when [face] is no
     * longer as it was shown, which is when the same answer was given twice: then nothing is sent.
     */
    fun answered(asset: String, face: AssetFace, answer: Answer): Boolean {
        if (of != asset || face !in faces) return false
        answers++
        faces = facesAfter(answer, face, faces)
        return true
    }

    private companion object {
        const val NOT_FOUND = 404
    }
}
