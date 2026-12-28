import Foundation
import Observation
import Photos
import Synchronization

/// While the app is open on the screen it sends what is waiting itself, whether or not Apple's
/// upload extension can run: each file is read from Photos once (downloaded from iCloud if it is
/// only there), hashed on its way to disk, checked with `has` in small groups, and the missing
/// ones are sent with their content hash. The uploads go through a background `URLSession`, so
/// one already started finishes after the app leaves the screen, and its answer is logged the
/// next time the system wakes the app.
///
/// One sender per file: while this loop runs it holds `AppSending`, so the job loop makes no new
/// system jobs; it leaves files the system holds a job for to the system; and the job loop
/// leaves files this session is sending. When the app leaves the screen the loop stops, the
/// app ends `AppSending` and hands what is waiting to the system.
@MainActor
@Observable
final class ForegroundUpload: NSObject, URLSessionDataDelegate {
    static let shared = ForegroundUpload()
    static let identifier = "app.fotela.ios.foreground"
    /// Uploads handed to the session at once.
    nonisolated static let parallel = 4
    /// Photos looked at per round: the event log is read once a round.
    nonisolated static let batch = 40
    /// Files read before the server is asked about them and the missing ones are sent: few, and
    /// few bytes, so the first upload starts soon and little waits on disk.
    nonisolated static let groupFiles = 10
    nonisolated static let groupBytes: Int64 = 200_000_000

    /// Whether the loop that makes new uploads is going.
    private(set) var running = false
    /// The uploads with the session not yet answered, for the screen.
    private(set) var sending = 0
    /// Bytes sent since the app started, for the screen: only ever grows, and changes at most
    /// once a second.
    private(set) var sentBytes: Int64 = 0
    /// Photos with a file that reached the server, or that the server had already, since the app
    /// started, for the screen: counted as each happens, not when the status is next read.
    private(set) var photosDone = 0
    @ObservationIgnored private var doneAssets = Set<String>()
    /// Bytes sent not yet added to `sentBytes`, and when it last grew.
    @ObservationIgnored private nonisolated let unsent = Mutex<(bytes: Int64, at: Date)>((0, .distantPast))
    /// The loop waits because the phone is hot.
    private(set) var cooling = false
    /// The loop waits because the server takes no photos now; until when.
    private(set) var refusedUntil: Date?
    /// The log of the account whose upload was last answered without a word about its photo, and
    /// until when no other is sent. Set before the upload counts as over, so none slips past.
    private nonisolated static let refusal = Mutex<(log: String, until: Date)?>(nil)
    /// Called when the loop ends; `interrupted` when it ended because `stop()` was called.
    @ObservationIgnored var onFinish: (@MainActor (_ interrupted: Bool) -> Void)?
    @ObservationIgnored private var go: GoFlag?
    /// The keys (`Upload.key`) of uploads with the session, not yet answered.
    @ObservationIgnored private var inFlight = Set<String>()
    @ObservationIgnored private var completion: (() -> Void)?

    @ObservationIgnored private lazy var session: URLSession = {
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
        // Before anything else, so a job loop run from now on makes no new jobs.
        AppSending.renew()
        Task {
            while flag.go {
                AppSending.renew()
                try? await Task.sleep(for: .seconds(AppSending.holds / 3))
            }
        }
        Task {
            // Uploads an earlier run of the app left with the session.
            inFlight = Set(await session.allTasks.compactMap { Self.described($0.taskDescription)?.key })
            sending = inFlight.count
            await Task.detached(priority: .utility) { await Self.loop(settings: settings, token: token, go: flag) }.value
            let interrupted = !flag.go
            if !interrupted {
                flag.stop()
                AppSending.end()
            }
            running = false
            cooling = false
            go = nil
            onFinish?(interrupted)
        }
    }

    /// Stops making new uploads; those already started are left to the session. From now on the
    /// job loop may make jobs again.
    func stop() {
        go?.stop()
        AppSending.end()
    }

    /// Stops making new uploads and cancels those the session holds, for sync paused. A
    /// cancelled upload is logged as cancelled, not failed, so its file is sent again later.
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

    /// One file, written and hashed, waiting for the answer of `has`.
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
        // The log of the account this loop sends for, also if the person logs in elsewhere meanwhile.
        let log = EventLog.of(settings)
        let uploads: URL
        do {
            uploads = settings.server.appending(path: try uploadPath(slug: settings.slug))
        } catch {
            note("no upload route for library \(settings.slug): \(error)", in: log)
            return
        }
        let server = Server(base: settings.server, token: token)
        let everything = settings.scope == .everything
        var noted = false
        // Files that could not be read in this run: not tried again until the next one.
        var unreadable = Set<String>()

        /// Asks the server which files of the group it lacks and hands those to the session.
        /// False when the loop must end. A server that does not answer (the phone just woke, the
        /// network is gone) is asked again every half minute while the app is open: the loop
        /// does not end on it, or nothing would start it again until the app is reopened.
        func send(_ group: [Item]) async -> Bool {
            guard !group.isEmpty else { return true }
            var answer: HasAnswer?
            var noted = false
            while answer == nil {
                do {
                    answer = try await server.has(slug: settings.slug, hashes: Array(Set(group.map(\.hash))))
                } catch {
                    // Only fotela's own `log_in`: a 401 without it comes from something in between,
                    // a proxy asking for its own password, and says nothing about this phone's token.
                    if let e = error as? ServerError, e.needsLogin {
                        discard(group[...])
                        // As for an upload's log_in: only for the token still in use.
                        if Token.load() == token, Ledger(events: log.readAll()).needsLogin() == nil {
                            log.append(Event(t: Date(), who: "fg", kind: .logIn,
                                                  detail: "the server refused this phone's token on has", code: e.code))
                        }
                        return false
                    }
                    if !noted {
                        noted = true
                        note("the check with the server failed, asking again every 30 s: \(error.localizedDescription)", in: log)
                    }
                    try? await Task.sleep(for: .seconds(30))
                    guard go.go else { discard(group[...]); return false }
                }
            }
            guard let answer else { return false }
            let send = Set(answer.missing).union(answer.trashed)
            let purged = Set(answer.purged)
            for (index, item) in group.enumerated() {
                let resource = item.resource
                if purged.contains(item.hash) {
                    try? FileManager.default.removeItem(at: item.file)
                    log.append(Event(t: Date(), who: "fg", kind: .failed, asset: resource.assetLocalIdentifier,
                                          resource: String(resource.type.rawValue), name: resource.fileName,
                                          outcome: "skipped", isFinal: true, detail: "deleted for good on the server"))
                } else if !send.contains(item.hash) {
                    try? FileManager.default.removeItem(at: item.file)
                    log.append(Event(t: Date(), who: "fg", kind: .present, asset: resource.assetLocalIdentifier,
                                          resource: String(resource.type.rawValue), name: resource.fileName,
                                          assetId: answer.found[item.hash],
                                          detail: "the server has it (checked with has)"))
                    await shared.finished(resource.assetLocalIdentifier)
                } else {
                    while await shared.inFlight.count >= parallel {
                        guard go.go else { discard(group[index...]); return false }
                        try? await Task.sleep(for: .milliseconds(500))
                    }
                    guard await waitWhileRefused(go, log: log) else { discard(group[index...]); return false }
                    var request = Upload.request(for: resource, livePhoto: item.live, uploads: uploads, token: token)
                    request.setValue(item.hash, forHTTPHeaderField: "Fotela-Content-Hash")
                    await shared.queue(request, file: item.file, described: Described(
                        job: "fg-\(UUID().uuidString)", key: item.key, asset: resource.assetLocalIdentifier,
                        resource: String(resource.type.rawValue), name: resource.fileName), taken: item.taken, log: log)
                }
            }
            return true
        }

        while go.go {
            // Before the photos are read: they are large, and would only wait on disk.
            guard await waitWhileRefused(go, log: log) else { return }
            let ledger = Ledger(events: log.readAll())
            // A refused token, or a server that does not answer: nothing new is made.
            // A refused token: nothing new is made until the person logs in again.
            if ledger.needsLogin() != nil { return }
            // Sent by this session, or by the system: left to whoever has it.
            let busy = await shared.inFlight.union(JobPump.systemKeys(ledger: ledger)).union(unreadable)

            // The list is shared with the extension: read and saved only while its lock is held.
            let found = await JobPump.locked { () -> Batch in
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
                    if wanted.allSatisfy({ busy.contains($0) }) { continue }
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
                note("the job loop held the list for too long", in: log)
                return
            }
            if let text = found.note, !noted {
                noted = true
                note(text, in: log)
            }
            if found.ids.isEmpty { return }

            // Read what is wanted, a group at a time, and send each group before reading on.
            var group: [Item] = []
            var groupSize: Int64 = 0
            for asset in fetch(found.ids) {
                let resources = Upload.resources(of: asset)
                let live = resources.contains { $0.type == .pairedVideo }
                for resource in resources {
                    let key = Upload.key(resource)
                    guard ledger.wanted(key: key), !busy.contains(key) else { continue }
                    guard await waitWhileHot(go, log: log) else { discard(group[...]); return }
                    do {
                        let file = Self.file(for: key)
                        let read = try await Originals.export(resource, to: file, allowNetwork: true)
                        group.append(Item(resource: resource, live: live, taken: asset.creationDate, key: key,
                                          file: file, hash: read.hash))
                        groupSize += read.bytes
                    } catch {
                        unreadable.insert(key)
                        log.append(Event(t: Date(), who: "fg", kind: .failed, asset: resource.assetLocalIdentifier,
                                              resource: String(resource.type.rawValue), name: resource.fileName,
                                              isFinal: true, detail: "could not read the original: \(error.localizedDescription)"))
                    }
                }
                // Between photos, so a Live Photo's two halves go together.
                if group.count >= groupFiles || groupSize >= groupBytes {
                    guard await send(group) else { return }
                    if found.fromBacklog, !(await handOver(group.map(\.resource.assetLocalIdentifier), log: log)) { return }
                    group = []
                    groupSize = 0
                }
            }
            guard await send(group) else { return }

            // Photos from the backlog join the list, which now holds their queued files as
            // unwanted and the rest as settled: each group's as soon as it is sent, so the count
            // of photos left moves with them, and here the rest of the round's.
            if found.fromBacklog, !(await handOver(found.ids, log: log)) { return }
        }
    }

    /// Moves photos from the backlog to the list of waiting ones. False when the list could not
    /// be had.
    private nonisolated static func handOver(_ ids: [String], log: EventLog.Log) async -> Bool {
        guard !ids.isEmpty else { return true }
        guard await JobPump.locked({ () -> Void in
            // Logged out meanwhile: the list was removed and must stay removed.
            guard Settings.load() != nil else { return }
            var d = Discovery.load()
            d.handOver(ids)
            try? d.save()
        }) != nil else {
            note("the job loop held the list for too long", in: log)
            return false
        }
        return true
    }

    private func finished(_ asset: String?) {
        guard let asset, doneAssets.insert(asset).inserted else { return }
        photosDone += 1
    }

    /// Waits while the phone is too hot, so reading and sending do not heat it further. False
    /// when the loop was stopped meanwhile.
    private nonisolated static func waitWhileHot(_ go: GoFlag, log: EventLog.Log) async -> Bool {
        var waited = false
        while go.go && ProcessInfo.processInfo.thermalState.rawValue >= ProcessInfo.ThermalState.serious.rawValue {
            if !waited {
                waited = true
                await MainActor.run { shared.cooling = true }
                note("the phone is hot: sending waits until it cools", in: log)
            }
            try? await Task.sleep(for: .seconds(10))
        }
        if waited { await MainActor.run { shared.cooling = false } }
        return go.go
    }

    /// Waits while the server takes no photos. False when the loop was stopped meanwhile.
    private nonisolated static func waitWhileRefused(_ go: GoFlag, log: EventLog.Log) async -> Bool {
        var shown: Date?
        while go.go, let now = refusal.withLock({ $0 }), now.log == log.file.lastPathComponent, now.until > Date() {
            if shown != now.until {
                if shown == nil { note("the server takes no photos now: sending waits", in: log) }
                shown = now.until
                await MainActor.run { shared.refusedUntil = now.until }
            }
            try? await Task.sleep(for: .seconds(1))
        }
        if shown != nil { await MainActor.run { shared.refusedUntil = nil } }
        return go.go
    }

    /// How long to send nothing after an answer to an upload; nil to go on. Every word of fotela
    /// about a photo has `Fotela-Outcome`. Without it the photo stays wanted, so going on at once
    /// would send the same ones over and over: to a server that is look only or whose storage is
    /// behind (503), or to a proxy that answers in its place.
    nonisolated static func pause(status: Int?, headers: [String: String]) -> TimeInterval? {
        guard status != nil, case .missing = readUploadAnswer(headers: headers).outcome else { return nil }
        // Seconds; an hour at most, should something in between name a day.
        guard let asked = headers["retry-after"].flatMap(TimeInterval.init), asked > 0 else { return 30 }
        return min(asked, 3600)
    }

    private nonisolated static func discard(_ items: ArraySlice<Item>) {
        for item in items { try? FileManager.default.removeItem(at: item.file) }
    }

    private nonisolated static func fetch(_ ids: [String]) -> [PHAsset] {
        var out: [PHAsset] = []
        PHAsset.fetchAssets(withLocalIdentifiers: ids, options: nil).enumerateObjects { asset, _, _ in out.append(asset) }
        return out
    }

    private nonisolated static func note(_ text: String, in log: EventLog.Log) {
        log.append(Event(t: Date(), who: "fg", kind: .note, detail: text))
    }

    /// Why an upload did not reach fotela, or nil when it did. Something between the phone and
    /// the server (a hotel's login page, a proxy) can answer 2xx in fotela's place: believed, its
    /// photo would be taken for sent and never sent again. fotela says how each upload ended.
    nonisolated static func problem(error: Error?, status: Int?, headers: [String: String]) -> String? {
        if let error { return error.localizedDescription }
        guard let status else { return "no answer" }
        guard (200..<300).contains(status) else { return "the server answered \(status)" }
        if case .missing = readUploadAnswer(headers: headers).outcome {
            return "the answer is not fotela's: it says nothing of the upload (no Fotela-Outcome)"
        }
        return nil
    }

    // MARK: files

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

    /// What a task carries in its description: its job, unique for good (task identifiers start
    /// again with each session object, so after a relaunch they would match an older run's
    /// `queued` event), and its file, so the answer is logged without reading the whole log.
    private struct Described: Codable, Sendable {
        var job: String
        var key: String
        var asset: String?
        var resource: String?
        var name: String?
        /// The name of the account's log in the App Group container. A task of a build from before
        /// each account had its own has none: its answer goes to the log of whoever is logged in.
        var log: String?

        var eventLog: EventLog.Log {
            log.map { EventLog.Log(file: Store.container.appending(path: $0)) } ?? EventLog.current
        }
    }

    /// A description as JSON, or as "<job> <key>", which builds before 2026-12-08 wrote.
    private nonisolated static func described(_ text: String?) -> Described? {
        guard let text else { return nil }
        if let described = try? JSONDecoder().decode(Described.self, from: Data(text.utf8)) { return described }
        guard let space = text.firstIndex(of: " ") else { return nil }
        return Described(job: String(text[..<space]), key: String(text[text.index(after: space)...]))
    }

    private func queue(_ request: URLRequest, file: URL, described: Described, taken: Date?, log: EventLog.Log) {
        var described = described
        // Its answer goes to the log of the account it was sent for, whenever it comes.
        described.log = log.file.lastPathComponent
        // Stopped since the loop last looked: an upload started now could escape `cancelAll`, or
        // go beside a job made for the same file once the app has left the screen.
        guard go?.go == true, let text = try? String(decoding: JSONEncoder().encode(described), as: UTF8.self) else {
            try? FileManager.default.removeItem(at: file)
            return
        }
        let task = session.uploadTask(with: request, fromFile: file)
        task.taskDescription = text
        inFlight.insert(described.key)
        sending = inFlight.count
        // Logged before the task starts, so its answer always finds this event.
        log.append(Event(t: Date(), who: "fg", kind: .queued, asset: described.asset, resource: described.resource,
                              name: described.name, taken: taken, job: described.job))
        task.resume()
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didSendBodyData bytesSent: Int64,
                                totalBytesSent: Int64, totalBytesExpectedToSend: Int64) {
        let due: Int64? = unsent.withLock { state in
            state.bytes += bytesSent
            guard Date().timeIntervalSince(state.at) >= 1 else { return nil }
            defer { state = (0, Date()) }
            return state.bytes
        }
        if let due {
            Task { @MainActor in self.sentBytes += due }
        }
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        let http = task.response as? HTTPURLResponse
        var headers: [String: String] = [:]
        for (name, value) in http?.allHeaderFields ?? [:] {
            if let name = name as? String, let value = value as? String { headers[name.lowercased()] = value }
        }
        let status = http?.statusCode
        var described = Self.described(task.taskDescription)
        let sentWith = task.originalRequest?.value(forHTTPHeaderField: "Authorization")
        let problem = Self.problem(error: error, status: status, headers: headers)
        let log = described?.eventLog ?? EventLog.current
        // Cancelled, by a pause or by the system: this says nothing about the file, which stays wanted.
        let cancelled = (error as? URLError)?.code == .cancelled
        if let key = described?.key { try? FileManager.default.removeItem(at: Self.file(for: key)) }
        // Only a task an older build made says no more than its job: its file is in the log.
        if let old = described, old.asset == nil, let queued = Ledger(events: log.readAll()).queued(job: old.job) {
            described?.asset = queued.asset
            described?.resource = queued.resource
            described?.name = queued.name
        }
        let answer = readUploadAnswer(headers: headers)
        if error == nil, let pause = Self.pause(status: status, headers: headers) {
            Self.refusal.withLock { $0 = (log.file.lastPathComponent, Date(timeIntervalSinceNow: pause)) }
        }
        log.append(Event(t: Date(), who: "fg", kind: cancelled ? .cancelled : problem == nil ? .sent : .failed,
                              asset: described?.asset, resource: described?.resource, name: described?.name,
                              outcome: headers["fotela-outcome"], assetId: answer.assetId, isFinal: true,
                              serverDate: headers["date"], detail: problem, job: described?.job, code: answer.code))
        // The token this upload carried is still the phone's current one: it was revoked. An
        // older token's refusal (an account logged out of, a login made again) says nothing of
        // the one in use, and must not stop what is being sent with it.
        let refused = problem != nil && codeNeedsLogin(code: answer.code)
            && sentWith == Token.load().map({ "Bearer \($0)" })
        if refused, Ledger(events: log.readAll()).needsLogin() == nil {
            log.append(Event(t: Date(), who: "fg", kind: .logIn,
                                  detail: "the server refused this phone's token on an upload (log_in)", code: answer.code))
        }
        Task { @MainActor in
            if let key = described?.key { self.inFlight.remove(key) }
            if problem == nil { self.finished(described?.asset) }
            self.sending = self.inFlight.count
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
