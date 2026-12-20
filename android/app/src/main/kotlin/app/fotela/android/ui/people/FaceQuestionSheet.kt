package app.fotela.android.ui.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.data.Library
import app.fotela.faces.PersonPick
import app.fotela.library.LibraryClient
import coil3.ImageLoader
import coil3.SingletonImageLoader
import uniffi.fotela_app_core.Answer
import uniffi.fotela_app_core.AssetFace
import uniffi.fotela_app_core.Face
import uniffi.fotela_app_core.FaceState
import uniffi.fotela_app_core.NamedPerson

/**
 * What one face of the photo [asset] asks of who may change the library: whether it is the person
 * suggested for it, or who it is. [onAnswer] is given the answer once, and the sheet closes; what
 * was typed is kept while the phone turns, as long as the sheet is there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FaceQuestionSheet(
    library: Library,
    asset: String,
    face: AssetFace,
    people: List<NamedPerson>,
    onAnswer: (Answer) -> Unit,
    onClose: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    var typed by rememberSaveable { mutableStateOf("") }
    var given by remember { mutableStateOf(false) }
    val asked = Face(asset, face.faceBox)
    val suggested = face.personId?.takeIf { face.state == FaceState.SUGGESTED }

    fun give(answer: Answer) {
        // A second press before the sheet has gone is not a second answer.
        if (given) return
        given = true
        onAnswer(answer)
        onClose()
    }

    ModalBottomSheet(onClose, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.navigationBars).imePadding().padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                questionText(if (suggested == null) null else face.name.orEmpty()), Modifier.padding(horizontal = 16.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            FaceCrop(library, asked, 160.dp, corner = 24.dp, imageLoader = imageLoader)
            if (suggested != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton({ give(Answer.No(suggested, listOf(asked))) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !given) {
                        Text(stringResource(R.string.face_answer_no))
                    }
                    Button({ give(Answer.Yes(suggested, listOf(asked))) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !given) {
                        Text(stringResource(R.string.face_answer_yes))
                    }
                }
            } else {
                PersonPicker(
                    library, people, typed, { typed = it }, enabled = !given, imageLoader = imageLoader,
                    onPick = { pick ->
                        when (pick) {
                            is PersonPick.Known -> give(Answer.Name(pick.person.personId, pick.person.name, created = false, faces = listOf(asked)))
                            is PersonPick.New -> give(Answer.Name(LibraryClient.newId(), pick.name, created = true, faces = listOf(asked)))
                        }
                    },
                )
                OutlinedButton({ give(Answer.NotFace(listOf(asked))) }, Modifier.heightIn(min = 48.dp), enabled = !given) {
                    Text(stringResource(R.string.face_not_a_face))
                }
            }
        }
    }
}
