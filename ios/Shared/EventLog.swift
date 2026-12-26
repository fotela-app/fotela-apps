import CryptoKit
import Foundation

/// The event log in the App Group container: one JSON line per thing that happened, written and
/// read by the Rust core (`Event`, `appendEvent`, `readEvents`, `Ledger`), so that both apps keep
/// the same record. It is the prototype's measurement record and the status screen's source.
///
/// One log for each login and library on each server: what one has says nothing about another,
/// so with one log for all, a photo sent to the first would never be sent to the second. Logging
/// in again to the same server as the same person, to the same library, finds its log again.
enum EventLog {
    /// One account's log.
    struct Log: Sendable {
        let file: URL

        func append(_ event: Event) {
            try? appendEvent(path: file.path, event: event)
        }

        func readAll() -> [Event] {
            readEvents(path: file.path)
        }
    }

    /// The log of the account logged in now, or of nobody.
    static var current: Log { of(Settings.load()) }

    static var file: URL { current.file }

    static func append(_ event: Event) {
        current.append(event)
    }

    static func readAll() -> [Event] {
        current.readAll()
    }

    /// The log of these settings' server and login. Work done for one account writes here, not
    /// to `current`: the person may have logged in elsewhere since it began.
    static func of(_ settings: Settings?) -> Log {
        Log(file: file(for: settings, in: Store.container))
    }

    /// Where the log of `settings` is kept in `folder`. Before each account had its own, the log
    /// was `events.jsonl`. It belongs to the account logged in when the app was updated, which is
    /// the first to ask for its log; if nobody is logged in then, whose it was cannot be told, and
    /// it is put aside, so that no account takes another's photos for sent.
    static func file(for settings: Settings?, in folder: URL) -> URL {
        let shared = folder.appending(path: "events.jsonl")
        let file = settings.map { folder.appending(path: "events-\(name(server: $0.server, login: $0.login, library: $0.slug)).jsonl") }
            ?? folder.appending(path: "events-nobody.jsonl")
        let files = FileManager.default
        // Moved once: a process that tries after another finds it gone, and both use the new one.
        if files.fileExists(atPath: shared.path) {
            if settings == nil {
                try? files.moveItem(at: shared, to: folder.appending(path: "events-before-0.1.0.jsonl"))
            } else if !files.fileExists(atPath: file.path) {
                try? files.moveItem(at: shared, to: file)
            }
        }
        return file
    }

    /// A name for a server, login and library that says none of them, since the log can be shared
    /// from the app. The address is taken as the server reads it: `HTTPS://Photos.example:443/`
    /// is the same server as `https://photos.example`.
    static func name(server: URL, login: String, library: String) -> String {
        let scheme = server.scheme?.lowercased() ?? ""
        let port = server.port ?? (scheme == "https" ? 443 : scheme == "http" ? 80 : 0)
        var path = server.path()
        while path.hasSuffix("/") { path.removeLast() }
        let address = "\(scheme)://\(server.host()?.lowercased() ?? ""):\(port)\(path)"
        let digest = SHA256.hash(data: Data("\(address)\n\(login)\n\(library)".utf8))
        return digest.prefix(8).map { String(format: "%02x", $0) }.joined()
    }
}

extension Event {
    /// A job event's file key, as the ledger knows it.
    var key: String? {
        guard let asset, let resource else { return nil }
        return resourceKey(asset: asset, resource: resource)
    }
}
