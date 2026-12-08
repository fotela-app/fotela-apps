import Foundation
import Photos

/// The floor a person gets when Apple's upload extension cannot run (access limited to selected
/// photos, or background backup off): while the app is open it checks each file with `has` and
/// sends the missing ones itself, with their content hash. The uploads go through a background
/// `URLSession`, so one already started finishes after the app leaves the screen, and its answer
/// is logged the next time the system wakes the app. Never runs beside the extension: the caller
/// starts it only while the extension is not usable.
@MainActor
final class ForegroundUpload: NSObject, URLSessionDataDelegate {
    static let shared = ForegroundUpload()
    static let identifier = "app.fotela.ios.foreground"
    /// Uploads handed to the session at once.
    nonisolated static let parallel = 4
    /// Photos per batch: small enough that leaving the app loses little work.
    nonisolated static let batch = 40
    /// `has` takes at most this many hashes.
    nonisolated static let hashesPerAsk = 1000

    /// Whether the loop that makes new uploads is going.
    private(set) var running = false
    /// Called when the loop ends; `interrupted` when it ended because `stop()` was called.
    var onFinish: (@MainActor (_ interrupted: Bool) -> Void)?
    private var go: GoFlag?
    /// The keys (`Upload.key`) of uploads with the session, not yet answered.
    private var inFlight = Set<String>()
    private var completion: (() -> Void)?

    private lazy var session: URLSession = {
        let configuration = URLSessionConfiguration.background(withIdentifier: Self.identifier)
        configuration.sessionSendsLaunchEvents = true
        configuration.isDiscretionary = false
        configuration.httpMaximumConnectionsPerHost = Self.parallel
        return URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
    }()

    /// The system woke the app for this session's events: keep its handler until they are all
    /// delivered, and make the session so they are.
    func handleEvents(completionHandler: @escaping () -> Void) {
        completion = completionHandler
        _ = session
    }

    /// Makes the session at launch, so answers that arrived while the app was suspended are
    /// logged and their files removed, also when the app will not send anything itself this time.
    func reconnect() {
        _ = session
    }

    func start(settings: Settings, token: String) {
        guard !running, settings.cutoff != nil else { return }
        running = true
        let flag = GoFlag()
        go = flag
        Task {
            // Uploads an earlier run of the app left with the session.
            inFlight = Set(await session.allTasks.compactMap { Self.described($0.taskDescription)?.key })
            await Task.detached { await Self.loop(settings: settings, token: token, go: flag) }.value
            running = false
            go = nil
            onFinish?(!flag.go)
        }
    }

    /// Stops making new uploads; those already started are left to the session.
    func stop() {
        go?.stop()
    }

    /// Stops making new uploads and cancels those the session holds, for backup paused. A
    /// cancelled upload is logged as a note, not a failure, so its file is sent again later.
    func cancelAll() {
        stop()
        Task {
            for task in await session.allTasks { task.cancel() }
        }
    }

    // MARK: the loop

    private struct Batch: Sendable {
        var ids: [String]
        var fromBacklog: Bool
        var note: String?
    }

    /// One file, exported and hashed, waiting for the answer of `has`.
    private struct Item {
        var resource: PHAssetResource
        var live: Bool
        var taken: Date?
        var key: String
        var file: URL
        var hash: String
    }

    private nonisolated static func loop(settings: Settings, token: String, go: GoFlag) async {
        guard let cutoff = settings.cutoff else { return }
        let uploads: URL
        do {
            uploads = settings.server.appending(path: try uploadPath(slug: settings.slug))
        } catch {
            note("no upload route for library \(settings.slug): \(error)")
            return
        }
        let server = Server(base: settings.server, token: token)
        let everything = settings.scope == .everything
        var noted = false
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)

        while go.go {
            let ledger = Ledger(events: EventLog.readAll())
            // A refused token, or a server that does not answer: nothing new is made.
            if ledger.needsLogin() != nil || ledger.unreachable() != nil { return }
            let flying = await shared.inFlight

            // The list is shared with the extension: read and saved only while its lock is held.
            let found = await BacklogCheck.locked { () -> Batch in
                // Logged out meanwhile: the list was removed and must stay removed.
                guard Settings.load() != nil else { return Batch(ids: [], fromBacklog: false, note: nil) }
                var d = Discovery.load()
                let text = d.update(cutoff: cutoff)
                if everything && !d.backlogListed { d.listBacklog(cutoff: cutoff) }
                var ids: [String] = []
                var settled = Set<String>()
                for id in d.pending {
                    if ids.count >= batch { break }
                    guard let asset = fetch([id]).first else {
                        settled.insert(id) // deleted from the library
                        continue
                    }
                    let wanted = Upload.resources(of: asset).map(Upload.key).filter { ledger.wanted(key: $0) }
                    if wanted.isEmpty { settled.insert(id); continue }
                    if wanted.allSatisfy({ flying.contains($0) }) { continue }
                    ids.append(id)
                }
                d.pending.removeAll { settled.contains($0) }
                var fromBacklog = false
                if ids.isEmpty && everything {
                    ids = Array(d.backlog.prefix(batch))
                    fromBacklog = true
                }
                try? d.save()
                return Batch(ids: ids, fromBacklog: fromBacklog, note: text)
            }
            guard let found else {
                note("the job loop held the list for too long")
                return
            }
            if let text = found.note, !noted {
                noted = true
                note(text)
            }
            if found.ids.isEmpty { return }

            // Export and hash what is wanted.
            var items: [Item] = []
            func discard(_ rest: ArraySlice<Item>) {
                for item in rest { try? FileManager.default.removeItem(at: item.file) }
            }
            for asset in fetch(found.ids) {
                let resources = Upload.resources(of: asset)
                let live = resources.contains { $0.type == .pairedVideo }
                for resource in resources {
                    let key = Upload.key(resource)
                    guard ledger.wanted(key: key), !flying.contains(key) else { continue }
                    guard go.go else { discard(items[...]); return }
                    var kept: URL?
                    do {
                        let exported = try await Originals.export(resource, allowNetwork: true)
                        let target = Self.file(for: key)
                        try? FileManager.default.removeItem(at: target)
                        try FileManager.default.moveItem(at: exported, to: target)
                        kept = target
                        items.append(Item(resource: resource, live: live, taken: asset.creationDate, key: key,
                                          file: target, hash: try contentHashOfFile(path: target.path)))
                    } catch {
                        if let kept { try? FileManager.default.removeItem(at: kept) }
                        EventLog.append(Event(t: Date(), who: "fg", kind: .failed, asset: resource.assetLocalIdentifier,
                                              resource: String(resource.type.rawValue), name: resource.fileName,
                                              isFinal: true, detail: "could not read the original: \(error.localizedDescription)"))
                    }
                }
            }

            // Ask which the server lacks.
            var send = Set<String>()
            var purged = Set<String>()
            let hashes = Array(Set(items.map(\.hash)))
            for start in stride(from: 0, to: hashes.count, by: hashesPerAsk) {
                do {
                    let answer = try await server.has(slug: settings.slug, hashes: Array(hashes[start..<min(start + hashesPerAsk, hashes.count)]))
                    send.formUnion(answer.missing)
                    send.formUnion(answer.trashed)
                    purged.formUnion(answer.purged)
                } catch {
                    discard(items[...])
                    if let e = error as? ServerError, e.status == 401 || codeNeedsLogin(code: e.code) {
                        // As for an upload's log_in: only for the token still in use.
                        if Token.load() == token, Ledger(events: EventLog.readAll()).needsLogin() == nil {
                            EventLog.append(Event(t: Date(), who: "fg", kind: .logIn,
                                                  detail: "the server refused this phone's token on has", code: e.code))
                        }
                    } else {
                        note("sending from the app stopped, the check with the server failed: \(error.localizedDescription)")
                    }
                    return
                }
            }

            for (index, item) in items.enumerated() {
                let resource = item.resource
                if purged.contains(item.hash) {
                    try? FileManager.default.removeItem(at: item.file)
                    EventLog.append(Event(t: Date(), who: "fg", kind: .failed, asset: resource.assetLocalIdentifier,
                                          resource: String(resource.type.rawValue), name: resource.fileName,
                                          outcome: "skipped", isFinal: true, detail: "deleted for good on the server"))
                } else if !send.contains(item.hash) {
                    try? FileManager.default.removeItem(at: item.file)
                    EventLog.append(Event(t: Date(), who: "fg", kind: .present, asset: resource.assetLocalIdentifier,
                                          resource: String(resource.type.rawValue), name: resource.fileName,
                                          detail: "the server has it (checked with has)"))
                } else {
                    while await shared.inFlight.count >= parallel {
                        guard go.go else { discard(items[index...]); return }
                        try? await Task.sleep(for: .seconds(1))
                    }
                    guard go.go else { discard(items[index...]); return }
                    var request = Upload.request(for: resource, livePhoto: item.live, uploads: uploads, token: token)
                    request.setValue(item.hash, forHTTPHeaderField: "Fotela-Content-Hash")
                    await shared.queue(request, file: item.file, key: item.key, asset: resource.assetLocalIdentifier,
                                       resource: String(resource.type.rawValue), name: resource.fileName, taken: item.taken)
                }
            }

            // Photos from the backlog join the list, which now holds their queued files as
            // unwanted and the rest as settled.
            if found.fromBacklog {
                let ids = found.ids
                guard await BacklogCheck.locked({ () -> Void in
                    // Logged out meanwhile: the list was removed and must stay removed.
                    guard Settings.load() != nil else { return }
                    var d = Discovery.load()
                    d.handOver(ids)
                    try? d.save()
                }) != nil else {
                    note("the job loop held the list for too long")
                    return
                }
            }
        }
    }

    private nonisolated static func fetch(_ ids: [String]) -> [PHAsset] {
        var out: [PHAsset] = []
        PHAsset.fetchAssets(withLocalIdentifiers: ids, options: nil).enumerateObjects { asset, _, _ in out.append(asset) }
        return out
    }

    private nonisolated static func note(_ text: String) {
        EventLog.append(Event(t: Date(), who: "fg", kind: .note, detail: text))
    }

    // MARK: files

    /// The files being sent, apart from `Originals.folder`, which a check of older photos clears.
    private nonisolated static var folder: URL {
        FileManager.default.temporaryDirectory.appending(path: "foreground", directoryHint: .isDirectory)
    }

    /// A file's place is made from its key, so the answer deletes it even after the app was
    /// started again.
    private nonisolated static func file(for key: String) -> URL {
        let name = Data(key.utf8).base64EncodedString().replacingOccurrences(of: "/", with: "_")
        return folder.appending(path: name)
    }

    // MARK: uploads

    /// A task's description is "<job> <key>". The job is unique for good: task identifiers start
    /// again with each session object, so after a relaunch they would match an older run's
    /// `queued` event.
    private nonisolated static func described(_ text: String?) -> (job: String, key: String)? {
        guard let text, let space = text.firstIndex(of: " ") else { return nil }
        return (String(text[..<space]), String(text[text.index(after: space)...]))
    }

    private func queue(_ request: URLRequest, file: URL, key: String, asset: String, resource: String, name: String?, taken: Date?) {
        // Stopped since the loop last looked: an upload started now could escape `cancelAll`.
        guard go?.go == true else {
            try? FileManager.default.removeItem(at: file)
            return
        }
        let task = session.uploadTask(with: request, fromFile: file)
        let job = "fg-\(UUID().uuidString)"
        task.taskDescription = "\(job) \(key)"
        inFlight.insert(key)
        // Logged before the task starts, so its answer always finds this event.
        EventLog.append(Event(t: Date(), who: "fg", kind: .queued, asset: asset, resource: resource, name: name,
                              taken: taken, job: job))
        task.resume()
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        let http = task.response as? HTTPURLResponse
        var headers: [String: String] = [:]
        for (name, value) in http?.allHeaderFields ?? [:] {
            if let name = name as? String, let value = value as? String { headers[name.lowercased()] = value }
        }
        let status = http?.statusCode
        let described = Self.described(task.taskDescription)
        let sentWith = task.originalRequest?.value(forHTTPHeaderField: "Authorization")
        let problem = error?.localizedDescription ?? (status.map { (200..<300).contains($0) ? nil : "the server answered \($0)" } ?? "no answer")
        // Cancelled, by a pause or by the system: this says nothing about the file, which stays wanted.
        let cancelled = (error as? URLError)?.code == .cancelled
        // Logged here, off the main thread: the log grows with every upload.
        if let key = described?.key { try? FileManager.default.removeItem(at: Self.file(for: key)) }
        let ledger = Ledger(events: EventLog.readAll())
        let queued = described.flatMap { ledger.queued(job: $0.job) }
        let answer = readUploadAnswer(headers: headers)
        EventLog.append(Event(t: Date(), who: "fg", kind: cancelled ? .note : problem == nil ? .sent : .failed, asset: queued?.asset,
                              resource: queued?.resource, name: queued?.name, outcome: headers["fotela-outcome"],
                              assetId: answer.assetId, isFinal: true, serverDate: headers["date"],
                              detail: problem, job: described?.job, code: answer.code))
        // The token this upload carried is still the phone's current one: it was revoked.
        let refused = problem != nil && codeNeedsLogin(code: answer.code)
        if refused, sentWith == Token.load().map({ "Bearer \($0)" }), ledger.needsLogin() == nil {
            EventLog.append(Event(t: Date(), who: "fg", kind: .logIn,
                                  detail: "the server refused this phone's token on an upload (log_in)", code: answer.code))
        }
        Task { @MainActor in
            if let key = described?.key { self.inFlight.remove(key) }
            if refused { self.stop() }
        }
    }

    nonisolated func urlSessionDidFinishEvents(forBackgroundURLSession session: URLSession) {
        Task { @MainActor in
            self.completion?()
            self.completion = nil
        }
    }
}
