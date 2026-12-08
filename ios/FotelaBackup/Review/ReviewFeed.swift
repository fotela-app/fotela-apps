import Foundation
import Observation

/// What the review reads from the server, and when: the questions to ask next, the library's face
/// state and its named people.
///
/// The queue is read again every 400 ms while it says it is not `current` (the server has not yet
/// made its questions from every answer recorded), every 3 s while faces are being found, once
/// more when finding ends, and once after answers reach the server. The face state is read with it
/// while finding runs and after an answer, so the counts and the progress follow.
@MainActor
@Observable
final class ReviewFeed {
    private(set) var queue: FaceQueue?
    private(set) var state: FacesState?
    private(set) var people: [NamedPerson] = []
    private(set) var problem: String?
    /// Faces are not for this account (404), or they are off: nothing of them is shown.
    private(set) var facesOff = false
    /// When the newest read of the queue was asked for, in milliseconds since 1970. Asked for, not
    /// answered: an answer given while it was on its way is not in what came back.
    private(set) var readAtMs: UInt64 = 0

    private static let catchingUpMs: UInt64 = 400
    private static let findingMs: UInt64 = 3000

    var counts: FaceCounts { state?.counts ?? FaceCounts(people: 0, suggestions: 0, groups: 0, few: 0, skipped: 0, unmatched: 0) }
    var progress: FaceProgress { state?.progress ?? FaceProgress(done: 0, total: 0, running: false) }

    /// Reads while the screen is on. Ends when the task is cancelled.
    func run(client: LibraryClient, slug: String, outbox: FaceOutbox) async {
        var stateReadAt: UInt64 = 0
        var wasFinding = false
        while !Task.isCancelled {
            // Faces are off or not for this account: there is nothing to read, ever.
            if facesOff { return }
            let now = Self.nowMs()
            let finding = progress.running
            // A first read that failed is not tried again by itself: the person asks.
            if (state == nil && problem == nil) || outbox.sentAtMs > stateReadAt
                || (finding && stateReadAt + Self.findingMs <= now) {
                stateReadAt = now
                await readState(client: client, slug: slug)
            }
            if Task.isCancelled { return }
            let due: Bool
            if queue == nil {
                due = problem == nil
            } else if queue?.current == false {
                due = readAtMs + Self.catchingUpMs <= now
            } else if finding {
                due = readAtMs + Self.findingMs <= now
            } else {
                due = wasFinding || outbox.sentAtMs > readAtMs
            }
            wasFinding = finding
            if due { await readQueue(client: client, slug: slug) }
            try? await Task.sleep(for: .milliseconds(120))
        }
    }

    /// Reads the queue again now: after a reading that failed, at the person's request.
    func tryAgain(client: LibraryClient, slug: String) async {
        problem = nil
        await readState(client: client, slug: slug)
        await readQueue(client: client, slug: slug)
    }

    private func readState(client: LibraryClient, slug: String) async {
        do {
            let read = try await client.facesState(slug: slug)
            state = read
            facesOff = !read.enabled
            people = try await client.namedPeople(slug: slug)
        } catch is CancellationError {
            return
        } catch let error as ServerError where error.status == 404 {
            facesOff = true
        } catch {
            if state == nil { problem = LibraryState.message(error) }
        }
    }

    private func readQueue(client: LibraryClient, slug: String) async {
        readAtMs = Self.nowMs()
        do {
            queue = try await client.faceQueue(slug: slug)
            problem = nil
        } catch is CancellationError {
            return
        } catch let error as ServerError where error.status == 404 {
            facesOff = true
        } catch {
            // A reread that fails keeps what is on screen; the first one shows what went wrong.
            if queue == nil { problem = LibraryState.message(error) }
        }
    }

    /// Uptime, not the wall clock: a clock set back does not make a reading look newer than it is.
    private static func nowMs() -> UInt64 { DispatchTime.now().uptimeNanoseconds / 1_000_000 }
}
