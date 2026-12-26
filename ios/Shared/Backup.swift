import Foundation
import Photos

/// Which files of a photo are sent, and the request each goes in. The headers and the route come
/// from the Rust core, so both apps send the same thing.
enum Upload {
    /// The originals: the photo or video as taken, and the video half of a Live Photo. Edits are
    /// not sent; a RAW+JPEG pair's second file is not sent yet.
    static func resources(of asset: PHAsset) -> [PHAssetResource] {
        let all = PHAssetResource.assetResources(for: asset)
        let original = all.first { $0.type == .photo } ?? all.first { $0.type == .video }
        let paired = all.first { $0.type == .pairedVideo }
        return [original, paired].compactMap { $0 }
    }

    /// The key a file is known by in the event log.
    static func key(_ resource: PHAssetResource) -> String {
        resourceKey(asset: resource.assetLocalIdentifier, resource: String(resource.type.rawValue))
    }

    /// One upload request. The body is the file, which the system adds.
    static func request(for resource: PHAssetResource, livePhoto: Bool, uploads: URL, token: String) -> URLRequest {
        var request = URLRequest(url: uploads)
        request.httpMethod = "POST"
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        let group = livePhoto ? resource.assetLocalIdentifier : nil
        for header in uploadHeaders(fileName: resource.fileName ?? "", group: group) {
            request.setValue(header.value, forHTTPHeaderField: header.name)
        }
        return request
    }
}

/// One run of the upload extension (or of the app's "queue now"), in Apple's order: deal with
/// finished jobs first so their places are freed, then hand new files to the system, within a
/// time budget, and say `.processing` only when more could be done right now.
///
/// A finished job is matched to its file through the event log (its `queued` event carries the
/// job's identifier), never with `PHAssetResource.assetResource(forUploadJob:)`: that call can
/// raise an exception Swift cannot catch (other apps saw it kill every run mid-acknowledge).
struct JobPump {
    let settings: Settings
    let token: String
    let who: String
    /// Set by "Send what's missing": cancel the jobs in flight for files whose last upload
    /// failed, so they are made again. After many failures in a row the system holds a job back
    /// and does not send it, even once the server answers (seen 2026-12-03: 46 min and counting).
    var cancelFailing = false
    /// Set when the app comes to the screen: cancel every job the system has not finished, so
    /// the app, faster while open, sends their files itself. One the system is sending now
    /// starts again from the app.
    var takeBack = false
    /// The log of the account this run is for, also if the person logs in elsewhere meanwhile.
    var log: EventLog.Log { EventLog.of(settings) }

    /// Time for making new jobs in one run; Apple publishes no budget.
    static let budget: TimeInterval = 15
    /// A job still not sent after this long is cancelled, and the file is queued again.
    static let stuckAfter: TimeInterval = 24 * 3600
    /// An upload of the app's own with no answer for this long is no longer taken to be going:
    /// its answer may have been lost with the app.
    static let appUploadHolds: TimeInterval = 6 * 3600

    /// One run, unless another holds the lock: then nothing.
    func run() -> PHBackgroundResourceUploadProcessingResult {
        guard let lock = Store.lock("pump") else {
            note("another run is in progress")
            return .completed
        }
        defer { Store.unlock(lock) }
        return runHoldingLock()
    }

    /// One run, for a caller that holds the lock already.
    func runHoldingLock() -> PHBackgroundResourceUploadProcessingResult {
        let started = Date()
        // Paused, finished jobs are still dealt with, but nothing is sent: see below.
        let paused = Pause.isOn
        let library = PHPhotoLibrary.shared()
        let uploads: URL
        do {
            uploads = settings.server.appending(path: try uploadPath(slug: settings.slug))
        } catch {
            note("no upload route for library \(settings.slug): \(error)")
            return .failure
        }
        var ledger = Ledger(events: log.readAll())

        // 1. Finished jobs: retry what failed for a passing reason, acknowledge the rest, and
        //    record what happened only once the change is made.
        let retryable = Set(ids(PHAssetResourceUploadJob.fetchJobs(action: .retry, options: nil)))
        var finished: [(job: PHAssetResourceUploadJob, retry: Bool)] = []
        var finishedNow = Set<String>()
        // Files that failed in this run with fotela's own answer; only these ask for another run.
        var answeredNow = Set<String>()
        // A job the server refused with `log_in` while carrying this phone's current token means
        // the token was revoked: nothing is retried or made until the person logs in again. One
        // that carries an older token (made before logging in again) is retried with the new one.
        var refusedLogin = false
        PHAssetResourceUploadJob.fetchJobs(action: .acknowledge, options: nil).enumerateObjects { job, _, _ in
            // Made for another server, before the person logged out and in elsewhere: only
            // acknowledged. Retried, it would carry this account's token to that server.
            let ours = Self.goes(Self.destination(of: job), to: settings.server)
            let refusal = ours && job.state == .failed
                && codeNeedsLogin(code: readUploadAnswer(headers: Self.headers(of: job) ?? [:]).code)
            let stale = Self.carriesOtherToken(job, token: token)
            if refusal && !stale { refusedLogin = true }
            // While a refusal stands, the token in use is refused: nothing is retried with it.
            let worth = ledger.needsLogin() != nil ? false : (refusal ? stale : Self.worthRetrying(job))
            let retry = ours && retryable.contains(job.localIdentifier) && worth
            // Paused, a job worth retrying is left for the first run after resume: a retry would
            // send it, and acknowledging it instead would count fotela's answer against its file.
            if paused && retry { return }
            finished.append((job, retry))
        }
        if !finished.isEmpty {
            let records = finished.map { event(for: $0.job, retried: $0.retry, ledger: ledger) }
            // Photos refuses a new job for a file whose job was acknowledged in the same run
            // (PHPhotosErrorDomain -1, measured 2026-12-03); a later run may make one.
            for record in records where record.kind == .failed {
                guard let key = record.key else { continue }
                finishedNow.insert(key)
                if record.outcome != nil { answeredNow.insert(key) }
            }
            do {
                try library.performChangesAndWait {
                    for (job, retry) in finished {
                        guard let change = PHAssetResourceUploadJobChangeRequest(for: job) else { continue }
                        if retry {
                            var destination = Self.destination(of: job)
                            destination?.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
                            change.retry(destination: destination)
                        } else {
                            change.acknowledge()
                        }
                    }
                }
                records.forEach(log.append)
                // Not if the person logged in again while this run was going: the token it holds is
                // then an old one, and its refusal must not stop the loop again.
                if refusedLogin && ledger.needsLogin() == nil && Token.load() == token {
                    log.append(Event(t: Date(), who: who, kind: .logIn,
                                          detail: "the server refused this phone's token on an upload (log_in)"))
                }
                ledger = Ledger(events: log.readAll())
            } catch {
                note("acknowledging \(finished.count) finished jobs failed: \(error)")
            }
        }

        // Paused by the person: every job not yet finished is cancelled, and none is made. The
        // system acknowledges a cancelled job itself and the log gets no final answer for its
        // file, which stays wanted and is queued again after resume. Before iOS 26.5 the system
        // does not list its unfinished jobs, so they go on.
        if paused {
            var cancelled = 0
            if #available(iOS 26.5, *) {
                var unfinished: [PHAssetResourceUploadJob] = []
                PHAssetResourceUploadJob.fetchJobs(action: .process, options: nil).enumerateObjects { job, _, _ in
                    if job.state != .cancelled { unfinished.append(job) }
                }
                if !unfinished.isEmpty {
                    do {
                        try library.performChangesAndWait {
                            for job in unfinished { PHAssetResourceUploadJobChangeRequest(for: job)?.cancel() }
                        }
                        cancelled = unfinished.count
                    } catch {
                        note("cancelling \(unfinished.count) jobs while paused failed: \(error)")
                    }
                }
            }
            log.append(Event(t: Date(), who: who, kind: .slept, count: 0,
                                  detail: "completed; paused, cancelled \(cancelled), finished \(finished.count)"))
            return .completed
        }

        // Until the person logs in again, only finished jobs are dealt with: anything made now
        // would carry the refused token.
        if let refused = ledger.needsLogin() {
            log.append(Event(t: Date(), who: who, kind: .slept, count: 0,
                                  detail: "completed; waiting for the person to log in again (refused \(refused.t.formatted(.iso8601))), finished \(finished.count)"))
            return .completed
        }

        // 2. Jobs in flight; cancel the ones stuck for a day. Before iOS 26.5 the system does not
        //    list its unfinished jobs: what the log handed over in the last day and has had no
        //    final answer is taken to be in flight. Before 26.4 a job cannot be cancelled.
        var inFlight = Set<String>()
        var stuck: [PHAssetResourceUploadJob] = []
        if #available(iOS 26.5, *) {
            let failing = Set(ledger.failures().compactMap(\.key))
            var unknown = 0
            PHAssetResourceUploadJob.fetchJobs(action: .process, options: nil).enumerateObjects { job, _, _ in
                // Cancelled a moment ago and still listed: nothing is sending it.
                if job.state == .cancelled { return }
                // Made with a token from before logging in again: it would only be refused.
                if Self.carriesOtherToken(job, token: token) {
                    stuck.append(job)
                    return
                }
                let queued = ledger.queued(job: job.localIdentifier)
                if queued == nil { unknown += 1 }
                guard let queued, let key = queued.key else { return }
                let age = started.timeIntervalSince(queued.t)
                if age > Self.stuckAfter || (cancelFailing && failing.contains(key) && age > 60) || takeBack {
                    stuck.append(job)
                } else {
                    inFlight.insert(key)
                }
            }
            // If the platform's job identifiers did not match the ones logged at creation, every file
            // would be queued again on each run: say so loudly.
            if unknown > 0 { note("\(unknown) jobs in flight are not in the log") }
            if !stuck.isEmpty {
                do {
                    try library.performChangesAndWait {
                        for job in stuck { PHAssetResourceUploadJobChangeRequest(for: job)?.cancel() }
                    }
                    note("cancelled \(stuck.count) jobs \(cancelFailing ? "held back after failures, " : "")\(takeBack ? "taken back for the app to send, " : "")made with an earlier token or not sent for a day; their files are queued again")
                } catch {
                    note("cancelling \(stuck.count) stuck jobs failed: \(error)")
                }
            }
        } else {
            // Only the system's jobs: the app's own uploads ("fg") are no jobs of the system.
            inFlight = Set(ledger.awaitingAnswer(now: started, withinSecs: UInt64(Self.stuckAfter))
                .filter { $0.who != "fg" }.compactMap(\.key))
        }

        // The app's own uploads, which the system does not list: their files are being sent.
        let appUploads = Set(ledger.awaitingAnswer(now: started, withinSecs: UInt64(Self.appUploadHolds))
            .filter { $0.who == "fg" }.compactMap(\.key))

        // 3. What is waiting, from the change history.
        var discovery = Discovery.load()
        guard let cutoff = settings.cutoff else { return .completed }
        if let text = discovery.update(cutoff: cutoff, library: library) { note(text) }
        do {
            try discovery.save()
        } catch {
            note("saving the list of waiting photos failed: \(error)")
            return .failure
        }

        // The app is open and sends what is waiting itself: no new job, so no file goes twice.
        // When it leaves the screen it ends this and runs the loop, which then makes them.
        if AppSending.isOn {
            log.append(Event(t: Date(), who: who, kind: .slept, count: 0,
                                  detail: "completed; the app is sending, finished \(finished.count), cancelled \(stuck.count), waiting \(discovery.pending.count)"))
            return .completed
        }

        // 4. New jobs, oldest first, while there is room and time. A Live Photo's two halves go
        //    in the same run.
        func count(_ action: PHAssetResourceUploadJob.Action) -> Int {
            PHAssetResourceUploadJob.fetchJobs(action: action, options: nil).count
        }
        let used: Int
        if #available(iOS 26.5, *) {
            used = [count(.process), count(.acknowledge), count(.retry)].reduce(0, +)
        } else {
            used = inFlight.count + count(.acknowledge) + count(.retry)
        }
        var room = PHAssetResourceUploadJob.jobLimit - used
        var todo: [(resource: PHAssetResource, live: Bool, taken: Date?)] = []
        var settled = Set<String>()
        var outOfTime = false
        var full = false
        func consider(_ ids: [String]) {
            for id in ids {
                if Date().timeIntervalSince(started) > Self.budget { outOfTime = true; break }
                guard let asset = PHAsset.fetchAssets(withLocalIdentifiers: [id], options: nil).firstObject else {
                    settled.insert(id) // deleted from the library
                    continue
                }
                let resources = Upload.resources(of: asset)
                // A photo leaves the list only when none of its files is wanted any more (on the
                // server, refused, or given up); one with a job in flight stays, in case it fails.
                if resources.allSatisfy({ !ledger.wanted(key: Upload.key($0)) }) {
                    settled.insert(id)
                    continue
                }
                let live = resources.contains { $0.type == .pairedVideo }
                let needed = resources.filter {
                    let key = Upload.key($0)
                    return ledger.wanted(key: key) && !inFlight.contains(key) && !finishedNow.contains(key) && !appUploads.contains(key)
                }
                if needed.count > room { full = true; break }
                todo += needed.map { ($0, live, asset.creationDate) }
                room -= needed.count
            }
        }
        consider(discovery.pending)
        // With scope "everything", the older photos the app has not looked at go to the system
        // too once what is waiting has a job, newest first. Unchecked: only the app reads and
        // hashes a file before sending it, so a file the server has is answered `duplicate`.
        if settings.scope == .everything, !full, !outOfTime, room > 0 {
            if !discovery.backlogListed { discovery.listBacklog(cutoff: cutoff) }
            let older = Array(discovery.backlog.prefix(room))
            if !older.isEmpty {
                // Saved before any job is made from it, as the rest of the list is.
                discovery.handOver(older)
                do {
                    try discovery.save()
                } catch {
                    note("saving the list of waiting photos failed: \(error)")
                    return .failure
                }
                consider(older)
            }
        }
        // One batch; if Photos refuses it, each file on its own, so one refused file does not
        // hold back the rest.
        var made = 0
        switch todo.isEmpty ? .made : make(todo, library: library, uploads: uploads) {
        case .made: made = todo.count
        case .full: break
        case .refused where todo.count > 1:
            for item in todo where make([item], library: library, uploads: uploads) == .made { made += 1 }
        case .refused: break
        }
        if !settled.isEmpty {
            discovery.pending.removeAll { settled.contains($0) }
            try? discovery.save()
        }

        // More can be done if time ran out with room left, or if a file failed in this run and
        // can be given a new job only in the next one: without `.processing` nothing would call
        // the extension again until the next photo.
        // A failure without fotela's answer (a proxy's 502, no network) does not: asking would
        // bring the extension straight back to fail again (31 POSTs in 11 min, 2026-12-03). Such
        // a file waits for the next photo, the app being opened, or "Send what's missing".
        let deferred = answeredNow.filter { ledger.wanted(key: $0) }.count
        let more = (outOfTime && room > 0 && !(discovery.pending.isEmpty && discovery.backlog.isEmpty)) || deferred > 0
        log.append(Event(t: Date(), who: who, kind: .slept, count: UInt32(made),
                              detail: "\(more ? "processing" : "completed"); limit \(PHAssetResourceUploadJob.jobLimit), in use \(used), finished \(finished.count) (retried \(finished.filter(\.retry).count)), made \(made), cancelled \(stuck.count), deferred \(deferred), waiting \(discovery.pending.count), \(String(format: "%.1f", Date().timeIntervalSince(started))) s"))
        return more ? .processing : .completed
    }

    /// The files the system holds a job for, unfinished or finished and not yet dealt with: the
    /// app leaves them to the system. Before iOS 26.5 the system does not list its unfinished
    /// jobs, so what the log handed to it in the last day without a final answer stands in.
    static func systemKeys(ledger: Ledger) -> Set<String> {
        guard #available(iOS 26.5, *) else {
            return Set(ledger.awaitingAnswer(now: Date(), withinSecs: UInt64(stuckAfter))
                .filter { $0.who != "fg" }.compactMap(\.key))
        }
        var keys = Set<String>()
        for action in [PHAssetResourceUploadJob.Action.process, .acknowledge, .retry] {
            PHAssetResourceUploadJob.fetchJobs(action: action, options: nil).enumerateObjects { job, _, _ in
                // Cancelled: the system acknowledges it itself and sends nothing.
                if job.state == .cancelled { return }
                if let key = ledger.queued(job: job.localIdentifier)?.key { keys.insert(key) }
            }
        }
        return keys
    }

    /// Whether a failed job gets its one retry: always, unless fotela refused the file. An HTTP
    /// error (a proxy's 502 while fotela restarts) comes back with `job.error` nil and no
    /// status (measured 2026-12-03), so it cannot be told from a lasting failure; the retry
    /// limit and `ATTEMPTS` bound what that costs.
    static func worthRetrying(_ job: PHAssetResourceUploadJob) -> Bool {
        switch readUploadAnswer(headers: Self.headers(of: job) ?? [:]).outcome {
        case .skipped, .hashMismatch: false
        default: true
        }
    }

    /// Whether a job was made with another token than the phone's current one (before the person
    /// logged in again). The token is compared, never logged.
    static func carriesOtherToken(_ job: PHAssetResourceUploadJob, token: String) -> Bool {
        // Only a readable bearer value that differs counts: if the system ever kept the header
        // back or blanked it, no job would be taken for stale and cancelled.
        guard let sent = destination(of: job)?.value(forHTTPHeaderField: "Authorization"), sent.hasPrefix("Bearer "),
              sent.count > "Bearer ".count else { return false }
        return sent != "Bearer \(token)"
    }

    /// The job's request. Photos declares it never nil yet gives nil for a job cancelled a moment
    /// before (iOS 27.2.1, 2026-12-08: resuming after a pause stopped the app reading it), so it
    /// is read as the optional it is.
    static func destination(of job: PHAssetResourceUploadJob) -> URLRequest? {
        job.value(forKey: "destination") as? URLRequest
    }

    /// The server's answer headers of a finished job; nil before iOS 26.4, which cannot read them.
    static func headers(of job: PHAssetResourceUploadJob) -> [String: String]? {
        if #available(iOS 26.4, *) { job.responseHeaderFields } else { nil }
    }

    /// Before iOS 26.4 a job has no identifier the log knows (no placeholder when it is made), so
    /// a finished job is matched to its file by the resource it carries, through the `queued`
    /// event the log has for that file. From 26.4 the log's job identifiers are used, never this.
    static func queuedByResource(_ job: PHAssetResourceUploadJob, ledger: Ledger, server: URL) -> Event? {
        if #available(iOS 26.4, *) { return nil }
        // Another account's job for the same photo would pass for this account's.
        guard goes(destination(of: job), to: server) else { return nil }
        let resource = job.resource
        let key = resourceKey(asset: resource.assetLocalIdentifier, resource: String(resource.type.rawValue))
        return ledger.awaitingAnswer(now: Date(), withinSecs: UInt64.max).last { $0.key == key }
    }

    enum Made { case made, full, refused }

    /// Makes one job per item in one change, and logs each.
    private func make(_ items: [(resource: PHAssetResource, live: Bool, taken: Date?)], library: PHPhotoLibrary, uploads: URL) -> Made {
        var jobIDs: [String?] = []
        do {
            try library.performChangesAndWait {
                for item in items {
                    let request = Upload.request(for: item.resource, livePhoto: item.live, uploads: uploads, token: token)
                    if #available(iOS 26.4, *) {
                        let change = PHAssetResourceUploadJobChangeRequest.creationRequestForJob(destination: request, resource: item.resource)
                        jobIDs.append(change.placeholderForCreatedAssetResourceUploadJob?.localIdentifier)
                    } else {
                        // No placeholder before 26.4: the finished job is matched by its resource.
                        PHAssetResourceUploadJobChangeRequest.createJob(destination: request, resource: item.resource)
                        jobIDs.append(nil)
                    }
                }
            }
        } catch let error as PHPhotosError where error.code == .limitExceeded {
            note("the system's job limit (\(PHAssetResourceUploadJob.jobLimit)) is full; nothing new was handed over")
            return .full
        } catch {
            let names = items.map { $0.resource.fileName ?? "?" }.joined(separator: ", ")
            note("making \(items.count) jobs (\(names)) failed: \(error)")
            return .refused
        }
        for (item, job) in zip(items, jobIDs) {
            log.append(Event(t: Date(), who: who, kind: .queued, asset: item.resource.assetLocalIdentifier,
                                  resource: String(item.resource.type.rawValue), name: item.resource.fileName,
                                  taken: item.taken, job: job))
        }
        return .made
    }

    private func ids(_ result: PHFetchResult<PHAssetResourceUploadJob>) -> [String] {
        var out: [String] = []
        result.enumerateObjects { job, _, _ in out.append(job.localIdentifier) }
        return out
    }

    private func event(for job: PHAssetResourceUploadJob, retried: Bool, ledger: Ledger) -> Event {
        let queued = ledger.queued(job: job.localIdentifier) ?? Self.queuedByResource(job, ledger: ledger, server: settings.server)
        // Names as fotela wrote them, whatever their case once they reach here.
        let headers = Self.headers(of: job).map { fields in
            fields.reduce(into: [String: String]()) { lowered, field in lowered[field.0.lowercased()] = field.1 }
        }
        let code = readUploadAnswer(headers: headers ?? [:]).code
        var detail: [String] = []
        if #available(iOS 26.4, *), let error = job.error as NSError? {
            detail.append("error \(error.domain) \(error.code): \(error.localizedDescription)")
        }
        if let headers {
            detail.append("headers: " + headers.keys.sorted().joined(separator: ","))
        }
        if queued == nil { detail.append("job not in the log") }
        let (kind, why) = Self.kind(of: job.state, headers: headers)
        if let why { detail.append(why) }
        detail.insert("job \(job.state.rawValue)", at: 0)
        return Event(t: Date(), who: who, kind: kind, asset: queued?.asset, resource: queued?.resource, name: queued?.name,
                     outcome: headers?["fotela-outcome"], assetId: headers?["fotela-asset"], isFinal: !retried,
                     serverDate: headers?["date"], detail: detail.isEmpty ? nil : detail.joined(separator: "; "),
                     job: job.localIdentifier, code: code)
    }

    private func note(_ text: String) {
        log.append(Event(t: Date(), who: who, kind: .note, detail: text))
    }

    /// Whether a job's request goes to `server`. A request that cannot be read is taken to:
    /// before, every job was this account's.
    static func goes(_ destination: URLRequest?, to server: URL) -> Bool {
        guard let url = destination?.url else { return true }
        return url.scheme?.lowercased() == server.scheme?.lowercased()
            && url.host()?.lowercased() == server.host()?.lowercased()
            && (url.port ?? defaultPort(url)) == (server.port ?? defaultPort(server))
    }

    private static func defaultPort(_ url: URL) -> Int? {
        switch url.scheme?.lowercased() {
        case "https": 443
        case "http": 80
        default: nil
        }
    }

    /// Cancels every job the system has not finished, when the person logs out: the jobs carry
    /// this account's token to its server, and their answers would come when another account
    /// may be logged in. Before iOS 26.5 the system does not list them, and they go on; a run
    /// for another account then only acknowledges them.
    static func cancelUnfinished() {
        guard #available(iOS 26.5, *) else { return }
        var unfinished: [PHAssetResourceUploadJob] = []
        PHAssetResourceUploadJob.fetchJobs(action: .process, options: nil).enumerateObjects { job, _, _ in
            if job.state != .cancelled { unfinished.append(job) }
        }
        guard !unfinished.isEmpty else { return }
        try? PHPhotoLibrary.shared().performChangesAndWait {
            for job in unfinished { PHAssetResourceUploadJobChangeRequest(for: job)?.cancel() }
        }
    }

    /// What a finished job is logged as, and why when it is not what the system says. A job
    /// cancelled here (stuck for a day) is noted, not counted as a failure of its file.
    ///
    /// The system's "succeeded" only means some 2xx came back. Something between the phone and
    /// the server (a hotel's login page, a proxy) can answer that in fotela's place, and the photo
    /// would then be taken for sent and never sent again; fotela says how each upload ended. So a
    /// success whose answer can be read and says nothing of the upload is a failure that says
    /// nothing about the file either: it is sent again. Before iOS 26.4 the answer cannot be read,
    /// and the system's word is all there is.
    static func kind(of state: PHAssetResourceUploadJob.State, headers: [String: String]?) -> (EventKind, String?) {
        switch state {
        case .succeeded:
            guard let headers, !headers.isEmpty, case .missing = readUploadAnswer(headers: headers).outcome else { return (.sent, nil) }
            return (.failed, "the answer is not fotela's: it says nothing of the upload (no Fotela-Outcome)")
        case .failed: return (.failed, nil)
        default: return (.note, nil)
        }
    }
}

extension PHAssetResource {
    /// The file's name on the phone: `filename` from iOS 27, `originalFilename` before it.
    var fileName: String? {
        if #available(iOS 27.0, *) { filename } else { originalFilename }
    }
}
