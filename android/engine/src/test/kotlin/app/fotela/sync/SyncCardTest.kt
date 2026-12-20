package app.fotela.sync

import app.fotela.server.RedirectException
import app.fotela.server.ServerException
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.fotela_app_core.Event
import uniffi.fotela_app_core.EventKind

class SyncCardTest {
    private val t = Instant.parse("2026-12-20T10:00:00Z")
    private val chosen = SyncSettings(SyncChoice("family", t, true, setOf("c")))
    private val event = Event(t = t, who = "app", kind = EventKind.FAILED)
    private val fine = SyncStatus(known = true, lastReached = t)

    private fun card(
        status: SyncStatus = fine, settings: SyncSettings = chosen, needsLogin: Boolean = false,
        access: PhotoAccess = PhotoAccess.All, locations: Boolean = true,
    ) = syncCard(status, settings, needsLogin, access, locations)

    @Test
    fun `what only the person can end comes before everything else, most pressing first`() {
        val bad = fine.copy(waiting = 3, unreachable = event, failures = listOf(event), end = End.NoSpace)
        val none = SyncSettings()
        assertEquals(SyncCard.Stopped(3), card(bad, none.copy(paused = true), needsLogin = true, access = PhotoAccess.None))
        assertEquals(SyncCard.Paused(3), card(bad, none.copy(paused = true), access = PhotoAccess.None))
        assertEquals(SyncCard.AskAccess, card(bad, none, access = PhotoAccess.NotAsked))
        assertEquals(SyncCard.NoAccess, card(bad, none, access = PhotoAccess.None))
        assertEquals(SyncCard.Choose, card(bad, none, locations = false))
        assertEquals(SyncCard.NeedsLocations(3), card(bad, locations = false))
        assertEquals(SyncCard.NeedsLocations(3), card(bad.copy(end = End.OriginalsRefused)))
        assertEquals(SyncCard.Silent(t, 3), card(bad))
        assertEquals(SyncCard.NoSpace(3), card(bad.copy(unreachable = null)))
    }

    @Test
    fun `a run shows how it goes, and what holds it up`() {
        fun during(progress: Progress) = card(fine.copy(waiting = 5, progress = progress, failures = listOf(event)))
        assertEquals(SyncCard.Sending(5, 2, 3, 10, checking = false, hot = false), during(Progress(5, 3, 2, 10)))
        assertEquals(SyncCard.Sending(5, 0, 0, 0, checking = true, hot = false), during(Progress(5)))
        assertEquals(SyncCard.Sending(5, 0, 0, 0, checking = true, hot = true), during(Progress(5, hold = Hold.Hot)))
        assertEquals(SyncCard.Held(Hold.WaitingForWifi, 5), during(Progress(5, hold = Hold.WaitingForWifi)))
    }

    @Test
    fun `what holds sending up comes before a server that did not answer, which nobody asks meanwhile`() {
        fun during(hold: Hold?) = card(fine.copy(waiting = 5, unreachable = event, progress = Progress(5, hold = hold)))
        assertEquals(SyncCard.Held(Hold.WaitingForWifi, 5), during(Hold.WaitingForWifi))
        assertEquals(SyncCard.Held(Hold.NoNetwork, 5), during(Hold.NoNetwork))
        assertEquals(SyncCard.Silent(t, 5), during(null))
        assertEquals(SyncCard.NoSpace(5), card(fine.copy(waiting = 5, end = End.NoSpace, progress = Progress(5, hold = Hold.WaitingForWifi))))
    }

    @Test
    fun `a failure is never hidden behind up to date`() {
        assertEquals(SyncCard.Failed(1, t), card(fine.copy(failures = listOf(event))))
        assertEquals(SyncCard.UpToDate(t), card())
        assertEquals(SyncCard.UpToDate(t), card(fine.copy(progress = Progress())))
        assertEquals(SyncCard.NothingYet, card(SyncStatus(known = true)))
        assertEquals(SyncCard.Reading, card(SyncStatus()))
    }

    @Test
    fun `a refusal gives the server's own sentence, or where it sends the app`() {
        assertEquals(SyncCard.Refused("no", 0), card(fine.copy(end = End.Refused(ServerException(403, "forbidden", "no")))))
        val away = RedirectException("https://elsewhere.example/")
        assertEquals(SyncCard.Refused(away.message, 0), card(fine.copy(end = End.Refused(away))))
    }

    @Test
    fun `photos that wait are never up to date, also before the run has begun`() {
        val waits = SyncCard.Sending(5, 0, 0, 0, checking = true, hot = false)
        assertEquals(waits, card(fine.copy(waiting = 5)))
        assertEquals(waits, card(fine.copy(waiting = 5, end = End.Done(0))))
        assertEquals(SyncCard.Failed(1, t), card(fine.copy(waiting = 1, end = End.Done(1), failures = listOf(event))))
    }

    @Test
    fun `a run that the phone itself ended is said, and not taken for a server that is fine`() =
        assertEquals(SyncCard.Broken(2), card(fine.copy(waiting = 2, end = End.Broken(IllegalStateException("no space left")))))
}
