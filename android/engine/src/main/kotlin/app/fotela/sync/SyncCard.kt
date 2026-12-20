package app.fotela.sync

import java.time.Instant

/** Whether the app may see the phone's photos. */
enum class PhotoAccess { NotAsked, None, Some, All }

/** Where sync stands, in one state: what the card on More and on Sync shows. */
sealed interface SyncCard {
    /** Not worked out yet, a moment after the app starts. */
    data object Reading : SyncCard

    /** This phone was logged out. */
    data class Stopped(val waiting: Int) : SyncCard
    data class Paused(val waiting: Int) : SyncCard
    data object AskAccess : SyncCard
    data object NoAccess : SyncCard
    data object Choose : SyncCard

    /** The app sees photos only with their location taken out, and does not send those. */
    data class NeedsLocations(val waiting: Int) : SyncCard
    data class Silent(val since: Instant, val waiting: Int) : SyncCard
    data class NoSpace(val waiting: Int) : SyncCard

    /** The server does not take this account's photos. [why] is its own sentence, if it had one. */
    data class Refused(val why: String?, val waiting: Int) : SyncCard

    /** Something on the phone itself ended the run, most likely a full storage. It is tried again. */
    data class Broken(val waiting: Int) : SyncCard
    data class Held(val by: Hold, val waiting: Int) : SyncCard

    /** [checking] while the server is asked what it has, and nothing is on its way. */
    data class Sending(val left: Int, val done: Int, val atOnce: Int, val sentBytes: Long, val checking: Boolean, val hot: Boolean) : SyncCard
    data class Failed(val count: Int, val lastReached: Instant?) : SyncCard
    data class UpToDate(val lastReached: Instant) : SyncCard
    data object NothingYet : SyncCard
}

/**
 * The one state of all that are true that matters most: first what only the person can end, then
 * what holds sending up, then how it goes. A failure is never hidden behind "Up to date".
 */
fun syncCard(
    status: SyncStatus,
    settings: SyncSettings,
    needsLogin: Boolean,
    access: PhotoAccess,
    locations: Boolean,
): SyncCard {
    val waiting = status.waiting
    val run = status.progress
    val end = status.end
    val held = run?.hold?.takeIf { waiting > 0 && it != Hold.Hot }
    return when {
        needsLogin -> SyncCard.Stopped(waiting)
        settings.paused -> SyncCard.Paused(waiting)
        access == PhotoAccess.NotAsked -> SyncCard.AskAccess
        access == PhotoAccess.None -> SyncCard.NoAccess
        settings.choice == null -> SyncCard.Choose
        !locations || end == End.OriginalsRefused -> SyncCard.NeedsLocations(waiting)
        !status.known -> SyncCard.Reading
        // Nobody asks the server while something holds sending up.
        status.unreachable != null && held == null -> SyncCard.Silent(status.unreachable.t, waiting)
        end == End.NoSpace -> SyncCard.NoSpace(waiting)
        end is End.Refused -> SyncCard.Refused((end.why as? app.fotela.server.ServerException)?.error ?: end.why.message, waiting)
        end is End.Broken -> SyncCard.Broken(waiting)
        held != null -> SyncCard.Held(held, waiting)
        run != null && waiting > 0 -> SyncCard.Sending(
            left = waiting, done = run.done, atOnce = run.sending, sentBytes = run.sentBytes,
            checking = run.sending == 0, hot = run.hold == Hold.Hot,
        )
        // Counted, and the run has not begun yet. What the last one left behind is a failure instead.
        run == null && waiting > ((end as? End.Done)?.left ?: 0) ->
            SyncCard.Sending(left = waiting, done = 0, atOnce = 0, sentBytes = 0, checking = true, hot = false)
        status.failures.isNotEmpty() -> SyncCard.Failed(status.failures.size, status.lastReached)
        status.lastReached != null -> SyncCard.UpToDate(status.lastReached)
        else -> SyncCard.NothingYet
    }
}
