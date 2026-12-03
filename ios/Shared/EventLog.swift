import Foundation

/// The event log in the App Group container: one JSON line per thing that happened, written and
/// read by the Rust core (`Event`, `appendEvent`, `readEvents`, `Ledger`), so that both apps keep
/// the same record. It is the prototype's measurement record and the status screen's source.
enum EventLog {
    static var file: URL { Store.container.appending(path: "events.jsonl") }

    static func append(_ event: Event) {
        try? appendEvent(path: file.path, event: event)
    }

    static func readAll() -> [Event] {
        readEvents(path: file.path)
    }
}

extension Event {
    /// A job event's file key, as the ledger knows it.
    var key: String? {
        guard let asset, let resource else { return nil }
        return resourceKey(asset: asset, resource: resource)
    }
}
