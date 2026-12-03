import Foundation
import Photos
import Synchronization

/// Whether a running check may go on; cleared when the app leaves the foreground.
final class GoFlag: Sendable {
    private let value = Mutex(true)
    var go: Bool { value.withLock { $0 } }
    func stop() { value.withLock { $0 = false } }
}

/// A resource's bytes, written to a temporary file of the app's own.
enum Originals {
    static var folder: URL {
        FileManager.default.temporaryDirectory.appending(path: "originals", directoryHint: .isDirectory)
    }

    /// Writes the resource as it is stored in Photos. With `allowNetwork` false an original that
    /// is only in iCloud is not downloaded: the call throws instead.
    static func export(_ resource: PHAssetResource, allowNetwork: Bool) async throws -> URL {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let url = folder.appending(path: UUID().uuidString)
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = allowNetwork
        do {
            try await withCheckedThrowingContinuation { (done: CheckedContinuation<Void, Error>) in
                PHAssetResourceManager.default().writeData(for: resource, toFile: url, options: options) { error in
                    if let error { done.resume(throwing: error) } else { done.resume() }
                }
            }
        } catch {
            // A write that failed part-way leaves a file the caller never sees.
            try? FileManager.default.removeItem(at: url)
            throw error
        }
        return url
    }

    /// What a run cut short left behind.
    static func clear() {
        try? FileManager.default.removeItem(at: folder)
    }
}

/// With backup scope "everything", the photos taken before backup was switched on are checked
/// against the server before they are handed to the system, so a library that already has them
/// (from Takeout, a watched folder, another phone) does not receive them again. It runs only while
/// the app is open: each original that is on the phone is exported and hashed, the hashes go to
/// `has`, a file the server has is logged `present`, one it purged for good is logged as refused,
/// and the photo then joins the job loop's list. An original only in iCloud is not downloaded to
/// hash: its photo joins the list unchecked, and the server answers `duplicate` if it has it.
enum BacklogCheck {
    enum Result: Sendable { case done, stopped, failed(String) }

    /// Photos per batch: small enough that leaving the app loses little work.
    static let batch = 40

    static func run(settings: Settings, token: String, shouldGo: @Sendable () -> Bool,
                    progress: @Sendable (Int) -> Void) async -> Result {
        Originals.clear()
        guard let cutoff = settings.cutoff else { return .done }
        // The photos up to the cutoff are listed once, the first time the check runs.
        guard let listed = await locked({ () -> Int in
            var d = Discovery.load()
            if !d.backlogListed {
                d.listBacklog(cutoff: cutoff)
                try? d.save()
            }
            return d.backlog.count
        }) else {
            return .failed("the job loop held the list for too long")
        }
        progress(listed)
        let server = Server(base: settings.server, token: token)
        while shouldGo() {
            guard let ids = await locked({ Array(Discovery.load().backlog.prefix(batch)) }) else {
                return .failed("the job loop held the list for too long")
            }
            if ids.isEmpty { return .done }
            let ledger = Ledger(events: EventLog.readAll())

            // Hash what is on the phone; a file already known to the log needs no check.
            var byHash: [String: [PHAssetResource]] = [:]
            var unchecked = 0
            for asset in fetch(ids) {
                for resource in Upload.resources(of: asset) where ledger.wanted(key: Upload.key(resource)) {
                    guard shouldGo() else { return .stopped }
                    do {
                        let url = try await Originals.export(resource, allowNetwork: false)
                        defer { try? FileManager.default.removeItem(at: url) }
                        byHash[try contentHashOfFile(path: url.path), default: []].append(resource)
                    } catch {
                        unchecked += 1
                    }
                }
            }

            if !byHash.isEmpty {
                let answer: HasAnswer
                do {
                    answer = try await server.has(slug: settings.slug, hashes: Array(byHash.keys))
                } catch {
                    // A refused token stops the backup the same way an upload's log_in does.
                    if let e = error as? ServerError, e.status == 401 || codeNeedsLogin(code: e.code),
                       Token.load() == token, Ledger(events: EventLog.readAll()).needsLogin() == nil {
                        EventLog.append(Event(t: Date(), who: "app", kind: .logIn,
                                              detail: "the server refused this phone's token on has", code: e.code))
                    }
                    return .failed(error.localizedDescription)
                }
                let send = Set(answer.missing).union(answer.trashed)
                let purged = Set(answer.purged)
                for (hash, resources) in byHash where !send.contains(hash) {
                    for resource in resources {
                        EventLog.append(purged.contains(hash)
                            ? Event(t: Date(), who: "app", kind: .failed, asset: resource.assetLocalIdentifier,
                                    resource: String(resource.type.rawValue), name: resource.fileName, outcome: "skipped",
                                    isFinal: true, detail: "deleted for good on the server; not sent")
                            : Event(t: Date(), who: "app", kind: .present, asset: resource.assetLocalIdentifier,
                                    resource: String(resource.type.rawValue), name: resource.fileName,
                                    detail: "the server has it (checked with has)"))
                    }
                }
            }

            guard let left = await locked({ () -> Int in
                // Logged out meanwhile: the list was removed and must stay removed.
                guard Settings.load() != nil else { return 0 }
                var d = Discovery.load()
                d.handOver(ids)
                try? d.save()
                return d.backlog.count
            }) else {
                return .failed("the job loop held the list for too long")
            }
            if unchecked > 0 {
                EventLog.append(Event(t: Date(), who: "app", kind: .note,
                                      detail: "\(unchecked) older files are not on the phone (iCloud); handed over unchecked"))
            }
            // Hand the checked photos to the system now rather than at the extension's next run.
            _ = JobPump(settings: settings, token: token, who: "app").run()
            progress(left)
        }
        return .stopped
    }

    private static func fetch(_ ids: [String]) -> [PHAsset] {
        var out: [PHAsset] = []
        PHAsset.fetchAssets(withLocalIdentifiers: ids, options: nil).enumerateObjects { asset, _, _ in out.append(asset) }
        return out
    }

    /// Runs `body` holding the lock the job loop holds, waiting up to a minute for a run of it to
    /// end. Nil when it did not.
    static func locked<T>(_ body: () -> T) async -> T? {
        for _ in 0..<120 {
            if let lock = Store.lock("pump") {
                defer { Store.unlock(lock) }
                return body()
            }
            try? await Task.sleep(for: .milliseconds(500))
        }
        return nil
    }
}
