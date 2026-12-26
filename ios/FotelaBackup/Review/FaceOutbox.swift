import Foundation
import Observation

/// The answers about faces on their way to the server: one queue for the app, sent one record at a
/// time in the order they were given, so that an undo always lands after what it takes back. No
/// screen waits for it. A port of the page's `faces/outbox.ts`.
@MainActor
@Observable
final class FaceOutbox {
    /// One operation with the op id it was given once: a resend carries the same one, so an answer
    /// whose reply was lost is recorded once.
    private struct Record {
        let slug: String
        let opId: String
        let change: Change
        let client: LibraryClient
    }

    /// Records not answered yet, the first of them being sent.
    private(set) var waiting = 0
    /// Why sending stopped: a record that still failed after its resends, or the server asking to
    /// log in again. `tryAgain()` sends it again, with its op id.
    private(set) var stopped: String?
    /// The server's sentence for the last record it refused: that record is dropped and the rest go on.
    private(set) var refused: String?
    /// Stopped because the server asks to log in again: nothing can be sent with this login, so
    /// there is nothing to try again.
    private(set) var loggedOut = false
    /// When the server last answered a record, in milliseconds since 1970, 0 before: what was read
    /// before then may not show it.
    private(set) var sentAtMs: UInt64 = 0
    /// Called each time the queue empties, so that what the screens show is read again.
    var onDrained: (() -> Void)?

    /// A network error, 5xx or 429 is sent again, with the same op id, after these.
    private static let resendAfter: [Duration] = [.seconds(1), .seconds(2), .seconds(4)]

    private var queue: [Record] = []
    private var going = false
    /// Raised by `clear()`: a run that was going stops at its next step and records nothing more.
    private var generation = 0
    private var touched = false

    /// Whether answers are on their way now.
    var sending: Bool { waiting > 0 && stopped == nil }

    /// Adds the changes of one answer to the end of the queue, in order, and sends. Each change is
    /// given its op id here, once.
    func send(_ changes: [Change], slug: String, client: LibraryClient) {
        guard !changes.isEmpty else { return }
        refused = nil
        for change in changes {
            do {
                queue.append(Record(slug: slug, opId: try Changes.newId(), change: change, client: client))
            } catch {
                refused = Self.sentence(error)
            }
        }
        waiting = queue.count
        Task { await drain() }
    }

    /// Sends again from the record that stopped, with the same op ids.
    func tryAgain() {
        guard stopped != nil else { return }
        stopped = nil
        Task { await drain() }
    }

    /// Forgets everything waiting: the next person to log in sends none of it.
    func clear() {
        generation += 1
        going = false
        queue = []
        touched = false
        waiting = 0
        stopped = nil
        refused = nil
        loggedOut = false
    }

    private func drain() async {
        if going { return }
        going = true
        let mine = generation
        while let record = queue.first, stopped == nil {
            do {
                try await sendOne(record)
                if mine != generation { return }
                queue.removeFirst()
                touched = true
                sentAtMs = Self.nowMs()
            } catch {
                if mine != generation { return }
                if Self.resendable(error) || Self.stopsAtOnce(error) {
                    stopped = error.localizedDescription
                    loggedOut = Self.stopsAtOnce(error)
                } else {
                    // Refused (the face or the person is gone, say): the rest still mean what they meant.
                    queue.removeFirst()
                    touched = true
                    refused = Self.sentence(error)
                    sentAtMs = Self.nowMs()
                }
            }
            waiting = queue.count
        }
        waiting = queue.count
        going = false
        if queue.isEmpty && touched {
            touched = false
            onDrained?()
        }
    }

    private func sendOne(_ record: Record) async throws {
        var attempt = 0
        while true {
            do {
                _ = try await record.client.send(record.change, opId: record.opId, slug: record.slug)
                return
            } catch {
                guard Self.resendable(error), attempt < Self.resendAfter.count else { throw error }
                try? await Task.sleep(for: Self.resendAfter[attempt])
                attempt += 1
            }
        }
    }

    /// A network error, 5xx, 429, or a 401 that is not fotela's (something in between asking for
    /// its own password): the answer may yet be recorded, so the same op id goes again.
    private static func resendable(_ error: Error) -> Bool {
        if error is URLError { return true }
        guard let server = error as? ServerError else { return false }
        return server.status >= 500 || server.status == 429 || server.status == 0 || server.notFotelas401
    }

    /// Logged out: nothing more can be sent, and nothing is dropped.
    private static func stopsAtOnce(_ error: Error) -> Bool { (error as? ServerError)?.needsLogin == true }

    /// The sentence to show: the server's own for an answer it refused.
    private static func sentence(_ error: Error) -> String {
        if let server = error as? ServerError { return server.message }
        if let core = error as? CoreError {
            switch core {
            case .Invalid(let message), .Io(let message): return message
            }
        }
        return error.localizedDescription
    }

    /// The same uptime clock as `ReviewFeed`, which compares its readings with these.
    private static func nowMs() -> UInt64 { DispatchTime.now().uptimeNanoseconds / 1_000_000 }
}
