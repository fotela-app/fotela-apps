package app.fotela.faces

import uniffi.fotela_app_core.Answer
import uniffi.fotela_app_core.AssetFace
import uniffi.fotela_app_core.FaceState

/** What [answer] about [face] makes of its photo's [faces], shown at once, before the server has it. */
fun facesAfter(answer: Answer, face: AssetFace, faces: List<AssetFace>): List<AssetFace> = faces.mapNotNull { one ->
    if (one.faceBox != face.faceBox) return@mapNotNull one
    when (answer) {
        is Answer.Yes -> one.copy(personId = answer.personId, state = FaceState.ASSIGNED)
        is Answer.Name -> one.copy(personId = answer.personId, name = answer.name, state = FaceState.ASSIGNED)
        is Answer.No -> one.copy(personId = null, name = null, state = FaceState.UNKNOWN)
        is Answer.NotFace -> null
        is Answer.Skip -> one
    }
}
