package app.fotela.faces

import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.fotela_app_core.Answer
import uniffi.fotela_app_core.AssetFace
import uniffi.fotela_app_core.Face
import uniffi.fotela_app_core.FaceBox
import uniffi.fotela_app_core.FaceState
import uniffi.fotela_app_core.NamedPerson

class PersonOffersTest {
    private val people = listOf("Beatrix", "Bea", "Robert", "Li Bea", "Cleo", "Dora", "Emil", "Fritz").mapIndexed { n, name ->
        NamedPerson("p$n", name, (90 - n).toULong(), null, null)
    }

    private fun names(typed: String, allowNew: Boolean = true) = offered(people, typed, allowNew).map {
        when (it) {
            is PersonPick.Known -> it.person.name
            is PersonPick.New -> "new ${it.name}"
        }
    }

    @Test
    fun `somebody of exactly that name comes first and no second one is offered`() =
        assertEquals(listOf("Bea", "Beatrix", "Li Bea"), names(" bea "))

    @Test
    fun `a name nobody has is offered as a new person, after those it could be`() {
        assertEquals(listOf("Beatrix", "Bea", "Robert", "Li Bea", "new be"), names("be"))
        assertEquals(listOf("new Gustav"), names(" Gustav "))
        assertEquals(emptyList<String>(), names("Gustav", allowNew = false))
    }

    @Test
    fun `before anything is typed the six with the most photos are offered and nobody new`() =
        assertEquals(people.take(6).map { it.name }, names("  "))

    private val box = FaceBox(1u, 2u, 3u, 4u)
    private val asked = AssetFace(box, "p1", "Bea", FaceState.SUGGESTED)
    private val other = AssetFace(FaceBox(5u, 6u, 7u, 8u), null, null, FaceState.UNKNOWN)
    private fun after(answer: Answer) = facesAfter(answer, asked, listOf(asked, other))

    @Test
    fun `an answer shows on the photo at once and touches its own face only`() {
        val it = listOf(Face("a", box))
        assertEquals(listOf(asked.copy(state = FaceState.ASSIGNED), other), after(Answer.Yes("p1", it)))
        assertEquals(listOf(AssetFace(box, "p9", "Cleo", FaceState.ASSIGNED), other), after(Answer.Name("p9", "Cleo", true, it)))
        assertEquals(listOf(AssetFace(box, null, null, FaceState.UNKNOWN), other), after(Answer.No("p1", it)))
        assertEquals(listOf(other), after(Answer.NotFace(it)))
        assertEquals(listOf(asked, other), after(Answer.Skip(it)))
    }
}
