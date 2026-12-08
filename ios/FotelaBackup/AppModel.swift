import Foundation
import Observation
import os
import Photos
import UIKit

/// The status the screen shows (D23 S6): when the last photo reached the server, how many are
/// waiting, and what failed. Read from the event log and the system's job list.
struct BackupStatus: Sendable {
    var lastReached: Date?
    var inFlight: InFlight? = nil
    var waiting = 0
    var failures: [Event] = []
    var lastWake: Date?
    /// Since when, and how, the server has not answered the app's checks.
    var unreachable: Event?
}

/// What one read of the status found, made off the main thread and applied on it: the whole
/// event log and every waiting photo are read, and both grow with the library.
struct StatusSnapshot: Sendable {
    var photoAccess: PHAuthorizationStatus
    var backgroundOn: Bool
    var events: [Event]
    var needsLogin: Bool
    var status = BackupStatus()
    /// Only once the older photos are listed (scope "everything").
    var backlogLeft: Int?
    /// The photos on the list of waiting ones, each looked at: for the log line only.
    var pending = 0
}

@MainActor
@Observable
final class AppModel {
    var settings = Settings.load()
    var photoAccess = PHPhotoLibrary.authorizationStatus(for: .readWrite)
    var backgroundOn = PHPhotoLibrary.shared().uploadJobExtensionEnabled
    var status = BackupStatus()
    var events: [Event] = []
    var problem: String?
    var busy = false
    /// The server no longer accepts this phone's token (an upload or the app's check was answered
    /// `log_in`), and the person has not logged in again since. From the event log.
    var needsLogin = false
    private var lastCheck: Date?
    /// With backup scope "everything": the older photos not yet checked against the server. Nil
    /// before the first check lists them, and with scope "from now".
    var backlogLeft: Int?
    /// Whether the check of older photos is running now (only while the app is in the foreground).
    var backlogRunning = false
    /// Why the last check of older photos stopped early, if it did.
    var backlogProblem: String?
    private var backlogGo: GoFlag?
    /// Whether the app is in the foreground now.
    private var active = false
    /// Whether the app is sending photos itself (the extension cannot run); true while the
    /// uploader's loop is going.
    var foregroundActive = false
    /// `Pause.isOn`, kept here so the screen sees it change.
    private(set) var paused = Pause.isOn
    /// Reads of the status, numbered: the newest started and the newest applied. A read is
    /// applied only if no other started after it, so an older read never overwrites a newer one.
    private var readsStarted = 0
    private var readsApplied = 0
    private var newestRead: Task<Void, Never>?
    private static let logger = Logger(subsystem: "app.fotela.ios", category: "status")

    var loggedIn: Bool { settings != nil && Token.load() != nil }

    /// Whether Apple's upload extension can send: it needs access to all photos and the switch on.
    var extensionUsable: Bool { photoAccess == .authorized && backgroundOn }

    func logIn(server text: String, login: String, password: String) async {
        busy = true
        defer { busy = false }
        problem = nil
        do {
            guard let base = URL(string: text.trimmingCharacters(in: .whitespaces)), base.scheme == "https" else {
                throw ServerError(status: 0, code: nil, message: "the address must start with https://")
            }
            // The keychain first: a failure after the login would leave a device on the server.
            try Token.save("probe")
            Token.remove()
            var server = Server(base: base)
            try await server.discover()
            let device = try await server.logIn(login: login, password: password, deviceName: "\(UIDevice.current.model) (fotela backup)")
            server.token = device.token
            guard let library = try await server.libraries().first(where: \.takesUploads) else {
                throw ServerError(status: 0, code: nil, message: "this account cannot upload to any library")
            }
            try Token.save(device.token)
            let s = Settings(server: base, login: login, deviceID: device.deviceID, slug: library.slug, libraryName: library.name)
            try s.save()
            settings = s
            needsLogin = false
            log(.loggedIn, "logged in as \(login), library \(library.slug)")
            refresh()
        } catch {
            problem = error.localizedDescription
        }
    }

    /// After the server stopped accepting this phone's token: a new token for the same server,
    /// login and library. Unlike logging out, the cutoff, the list of waiting photos and the event
    /// log stay, so photos taken in the meantime are still sent. Jobs made with the old token are
    /// retried or made again with the new one by the job loop.
    func logInAgain(password: String) async {
        guard var s = settings else { return }
        busy = true
        defer { busy = false }
        problem = nil
        do {
            var server = Server(base: s.server)
            try await server.discover()
            let device = try await server.logIn(login: s.login, password: password, deviceName: "\(UIDevice.current.model) (fotela backup)")
            server.token = device.token
            guard let library = try await server.libraries().first(where: { $0.slug == s.slug }), library.takesUploads else {
                throw ServerError(status: 0, code: nil, message: "this account can no longer upload to the library \(s.libraryName)")
            }
            try Token.save(device.token)
            // The old device is most likely revoked already; if not, it goes now.
            let old = s.deviceID
            try? await server.logOut(deviceID: old)
            s.deviceID = device.deviceID
            try s.save()
            settings = s
            needsLogin = false
            log(.loggedIn, "logged in again as \(s.login)")
            // A read already going would bring back the need to log in.
            refresh()
            let token = device.token
            let current = s
            // The system's jobs only where the extension can run; otherwise the app sends itself.
            if extensionUsable {
                await Task.detached { _ = JobPump(settings: current, token: token, who: "app").run() }.value
            }
            startBacklog()
            startForeground()
            refresh()
        } catch {
            problem = error.localizedDescription
        }
    }

    func logOut() async {
        if let s = settings, let token = Token.load() {
            try? await Server(base: s.server, token: token).logOut(deviceID: s.deviceID)
        }
        stopBacklog()
        setBackground(false)
        stopForeground()
        Token.remove()
        Settings.remove()
        Discovery.remove()
        try? Pause.set(false)
        paused = Pause.isOn
        needsLogin = false
        settings = nil
        log(.note, "logged out")
        refresh()
    }

    func askForPhotos() async {
        photoAccess = await PHPhotoLibrary.requestAuthorization(for: .readWrite)
        refresh()
    }

    /// Whether switching on asks which photos to back up: only the first time, before a cutoff.
    var asksScope: Bool { settings != nil && settings?.cutoff == nil }

    /// `scope` is asked the first time backup is switched on, and kept from then on.
    func setBackground(_ on: Bool, scope: Settings.Scope? = nil) {
        problem = nil
        do {
            if on {
                if var s = settings, s.cutoff == nil {
                    s.cutoff = Date()
                    s.scope = scope ?? .fromNow
                    try s.save()
                    settings = s
                    if s.scope == .everything { log(.note, "backing up everything: photos taken before now are checked with the server first") }
                }
                if #available(iOS 27.0, *) {
                    let options = PHAssetResourceUploadJobOptions()
                    options.preventsExpensiveNetworkAccess = false
                    try PHPhotoLibrary.shared().enableUploadJobExtension(with: options)
                } else {
                    try PHPhotoLibrary.shared().setUploadJobExtensionEnabled(true)
                }
                log(.enabled, "background upload on")
            } else if PHPhotoLibrary.shared().uploadJobExtensionEnabled {
                if #available(iOS 27.0, *) {
                    try PHPhotoLibrary.shared().disableUploadJobExtension()
                } else {
                    try PHPhotoLibrary.shared().setUploadJobExtensionEnabled(false)
                }
                log(.disabled, "background upload off")
            }
        } catch {
            let message = "Could not switch background upload \(on ? "on" : "off"): \(error.localizedDescription)"
            if PHPhotoLibrary.shared().uploadJobExtensionEnabled == on {
                // iOS 27.2 has answered PHPhotosErrorDomain 3202 (more than one identifier found)
                // from "Start backup" in a TestFlight build and switched the extension on all the same.
                // What counts is the state afterwards; the error is kept in the log.
                log(on ? .enabled : .disabled, "background upload \(on ? "on" : "off"), though iOS answered: \(error.localizedDescription)")
            } else {
                problem = message
                log(.note, message)
            }
        }
        backgroundOn = PHPhotoLibrary.shared().uploadJobExtensionEnabled
        if backgroundOn { startBacklog() } else { stopBacklog() }
        // Switched off, or the switch failed: the app sends while open instead.
        if extensionUsable { stopForeground() } else { startForeground() }
        refresh()
    }

    /// With access limited to selected photos there is no switch: this is how the person chooses
    /// what the app sends, once. With full access `setBackground(_:scope:)` is the way.
    func chooseScope(_ scope: Settings.Scope) {
        guard var s = settings, s.cutoff == nil else { return }
        problem = nil
        s.cutoff = Date()
        s.scope = scope
        do {
            try s.save()
        } catch {
            problem = "Could not save the choice: \(error.localizedDescription)"
            log(.note, problem!)
            return
        }
        settings = s
        if scope == .everything { log(.note, "backing up everything: photos taken before now are checked with the server first") }
        startForeground()
    }

    /// The app came to the foreground or left it. The check of older photos runs only in the
    /// foreground: hashing originals is the app's work, not the extension's.
    func setActive(_ active: Bool) {
        self.active = active
        guard active else {
            stopBacklog()
            stopForeground()
            return
        }
        // The starts decide on the need to log in, what is left to check and the access, so
        // they wait for a read of them.
        Task {
            await refresh().value
            guard self.active else { return }
            startBacklog()
            startForeground()
            if extensionUsable { stopForeground() }
        }
    }

    /// Starts the app's own uploads when the extension cannot run (limited access, or background
    /// backup off), the app is open, the phone is logged in and a cutoff was chosen.
    func startForeground() {
        guard !Pause.isOn, active, !foregroundActive, !extensionUsable, !needsLogin, photoAccess == .authorized || photoAccess == .limited,
              let s = settings, s.cutoff != nil, let token = Token.load() else { return }
        foregroundActive = true
        let uploader = ForegroundUpload.shared
        uploader.onFinish = { [weak self] interrupted in
            guard let self else { return }
            foregroundActive = false
            Task {
                await self.refresh().value
                // Stopped by a trip to the background that ended before the loop noticed: the
                // foreground's own start was refused while it ran, so go on here.
                if interrupted { self.startForeground() }
            }
        }
        uploader.start(settings: s, token: token)
    }

    func stopForeground() {
        ForegroundUpload.shared.stop()
    }

    /// Starts the check of older photos if backup is on with scope "everything" and some are left.
    func startBacklog() {
        guard !Pause.isOn, !backlogRunning, backgroundOn, !needsLogin, photoAccess == .authorized,
              let s = settings, s.scope == .everything, let token = Token.load() else { return }
        if let left = backlogLeft, left == 0 { return }
        let go = GoFlag()
        backlogGo = go
        backlogRunning = true
        backlogProblem = nil
        Task {
            let result = await Task.detached {
                await BacklogCheck.run(settings: s, token: token, shouldGo: { go.go }, progress: { left in
                    Task { @MainActor in self.backlogLeft = left }
                })
            }.value
            backlogRunning = false
            switch result {
            case .done:
                backlogLeft = 0
                log(.note, "all photos taken before backup was switched on are checked")
            case .stopped:
                // Stopped by a trip to the background that ended before this run noticed: the
                // foreground's own start was refused while this one ran, so go on here.
                if active { startBacklog() }
            case .failed(let why):
                backlogProblem = why
                log(.note, "checking older photos stopped: \(why)")
            }
            refresh()
        }
    }

    func stopBacklog() {
        backlogGo?.stop()
        backlogGo = nil
    }

    /// Pauses backup or resumes it. Paused, nothing is checked or sent: the check of older
    /// photos and the app's own uploads stop, and the job loop cancels the system's jobs and
    /// makes none, in the app and in the extension, until backup is resumed.
    func setPaused(_ on: Bool) async {
        problem = nil
        do {
            try Pause.set(on)
        } catch {
            problem = "Could not \(on ? "pause" : "resume") backup: \(error.localizedDescription)"
            log(.note, problem!)
        }
        paused = Pause.isOn
        guard paused == on else { return }
        busy = true
        defer { busy = false }
        log(.note, on ? "backup paused" : "backup resumed")
        if on {
            stopBacklog()
            ForegroundUpload.shared.cancelAll()
        } else {
            startBacklog()
            startForeground()
        }
        // The system's jobs now rather than at the extension's next run: cancelled when paused,
        // handed over when resumed. A run going now is waited for; it may have read the flag
        // before it changed.
        if extensionUsable, let s = settings, let token = Token.load() {
            await Task.detached {
                _ = await BacklogCheck.locked { JobPump(settings: s, token: token, who: "app").runHoldingLock() }
            }.value
        }
        await refresh().value
    }

    /// What "Send what's missing" last did, for the screen.
    var sendResult: String?

    /// After a long outage the system may not call the extension until the next photo. This
    /// sends what is missing now: it checks the server first, gives files that were given up one
    /// more round of attempts (a file fotela refused stays refused), and makes the jobs from the
    /// app. Two passes, because Photos refuses a new job for a file whose failed job was dealt
    /// with in the same pass. Events are marked `app`.
    func sendMissing() async {
        guard !Pause.isOn, let s = settings, let token = Token.load() else { return }
        busy = true
        defer { busy = false }
        sendResult = nil
        await check()
        if status.unreachable != nil {
            sendResult = "The server is not answering, so nothing was sent."
            return
        }
        if needsLogin {
            sendResult = "The server no longer accepts this phone. Log in again first."
            return
        }
        let made = await Task.detached {
            let ledger = Ledger(events: EventLog.readAll())
            for failure in ledger.failures() {
                guard let asset = failure.asset, let resource = failure.resource, !ledger.wanted(key: resourceKey(asset: asset, resource: resource)) else { continue }
                EventLog.append(Event(t: Date(), who: "app", kind: .reset, asset: asset, resource: resource, name: failure.name,
                                      detail: "tried again at the person's request"))
            }
            let started = Date()
            // The first pass also cancels jobs the system holds back after failures; Photos may
            // refuse to make a job for a file in the same pass that dealt with its old one.
            _ = JobPump(settings: s, token: token, who: "app", cancelFailing: true).run()
            _ = JobPump(settings: s, token: token, who: "app").run()
            _ = JobPump(settings: s, token: token, who: "app").run()
            return EventLog.readAll().filter { $0.kind == .queued && $0.who == "app" && $0.t >= started }.count
        }.value
        await refresh().value
        let left = status.waiting
        sendResult = switch (made, left) {
        case (0, 0): "Nothing was missing."
        case (0, _): "\(left) photo\(left == 1 ? " is" : "s are") with the system already; it sends when it can."
        default: "Handed \(made) file\(made == 1 ? "" : "s") to the system."
        }
    }

    /// Reads the status again, off the main thread, and applies it here. Call it right after
    /// changing anything a read looks at: a read already going is then not applied, since it may
    /// have missed the change. The task returned ends once a read started by this call, or a
    /// later one, is applied.
    @discardableResult
    func refresh() -> Task<Void, Never> {
        readsStarted += 1
        let number = readsStarted
        let settings = settings
        newestRead = Task {
            let (read, took) = await Task.detached(priority: .userInitiated) {
                let start = ContinuousClock.now
                let read = Self.readStatus(settings: settings)
                return (read, ContinuousClock.now - start)
            }.value
            guard number == readsStarted else {
                Self.logger.notice("status read: \(took.milliseconds, format: .fixed(precision: 1), privacy: .public) ms off main, \(read.events.count, privacy: .public) events, \(read.pending, privacy: .public) pending; not applied, a newer read started")
                return
            }
            let start = ContinuousClock.now
            apply(read)
            readsApplied = number
            Self.logger.notice("status read: \(took.milliseconds, format: .fixed(precision: 1), privacy: .public) ms off main, \(read.events.count, privacy: .public) events, \(read.pending, privacy: .public) pending; applied in \((ContinuousClock.now - start).milliseconds, format: .fixed(precision: 2), privacy: .public) ms")
        }
        return Task {
            while readsApplied < number, let read = newestRead { await read.value }
        }
    }

    /// For the screen's timer: a read only when none is going, so slow reads do not pile up.
    func refreshIfIdle() {
        if readsApplied == readsStarted { refresh() }
    }

    private func apply(_ read: StatusSnapshot) {
        photoAccess = read.photoAccess
        backgroundOn = read.backgroundOn
        events = read.events
        needsLogin = read.needsLogin
        status = read.status
        if let left = read.backlogLeft { backlogLeft = left }
        if lastCheck.map({ Date().timeIntervalSince($0) > 30 }) ?? true {
            lastCheck = Date()
            Task { await check() }
        }
    }

    /// Everything the status screen shows, from the event log, the system's job lists and the
    /// list of waiting photos. Touches nothing on the main actor.
    nonisolated static func readStatus(settings: Settings?) -> StatusSnapshot {
        let photoAccess = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        let events = EventLog.readAll()
        let ledger = Ledger(events: events)
        var read = StatusSnapshot(photoAccess: photoAccess, backgroundOn: PHPhotoLibrary.shared().uploadJobExtensionEnabled,
                                  events: events, needsLogin: ledger.needsLogin() != nil)
        var st = BackupStatus()
        st.lastReached = ledger.lastReached()
        st.failures = ledger.failures()
        st.lastWake = events.last { $0.kind == .wake }?.t
        guard photoAccess == .authorized else { read.status = st; return read }
        st.unreachable = ledger.unreachable()
        var ids: [String]
        if #available(iOS 26.5, *) {
            ids = []
            PHAssetResourceUploadJob.fetchJobs(action: .process, options: nil).enumerateObjects { job, _, _ in
                ids.append(job.localIdentifier)
            }
        } else {
            ids = ledger.awaitingAnswer(now: Date(), withinSecs: UInt64(JobPump.stuckAfter))
                .filter { $0.who != "fg" }.compactMap(\.job)
        }
        st.inFlight = ledger.inFlight(jobs: ids, now: Date(), serverAnswers: st.unreachable == nil)
        // Failed jobs not yet acknowledged, so a failure shows before the extension's next run.
        // Matched to their file through the log, never by asking PhotoKit (see JobPump).
        PHAssetResourceUploadJob.fetchJobs(action: .acknowledge, options: nil).enumerateObjects { job, _, _ in
            guard job.state == .failed,
                  let queued = ledger.queued(job: job.localIdentifier) ?? JobPump.queuedByResource(job, ledger: ledger) else { return }
            var error: String?
            if #available(iOS 26.4, *) { error = job.error.map { ($0 as NSError).localizedDescription } }
            st.failures.insert(Event(t: Date(), who: "system", kind: .failed, asset: queued.asset, resource: queued.resource,
                                     name: queued.name, outcome: JobPump.headers(of: job)?["fotela-outcome"],
                                     detail: error ?? "failed, not yet retried", job: job.localIdentifier), at: 0)
        }
        if let settings, let cutoff = settings.cutoff {
            // A copy brought up to date and not saved: the extension owns the stored list.
            var discovery = Discovery.load()
            if settings.scope == .everything, discovery.backlogListed { read.backlogLeft = discovery.backlog.count }
            _ = discovery.update(cutoff: cutoff)
            read.pending = discovery.pending.count
            // Only photos with a file still wanted: the list keeps finished ones until the
            // extension's next run settles them.
            PHAsset.fetchAssets(withLocalIdentifiers: discovery.pending, options: nil).enumerateObjects { asset, _, _ in
                if Upload.resources(of: asset).contains(where: { ledger.wanted(key: Upload.key($0)) }) { st.waiting += 1 }
            }
        }
        read.status = st
        return read
    }

    /// Asks the server who this phone is, and logs a change in whether it answers. Pending jobs
    /// look the same whether they are being sent or cannot reach the server, so the app must
    /// look for itself (D23 S6). Ends with a read of the status that includes the answer.
    func check() async {
        guard let s = settings, let token = Token.load() else { await refresh().value; return }
        let wasUnreachable = await Self.readLedger().unreachable() != nil
        var refused = false
        do {
            let known = try await Server(base: s.server, token: token).session()
            if wasUnreachable { log(.reachable, "the server answers again") }
            refused = !known
        } catch let error as ServerError where error.status == 401 {
            if wasUnreachable { log(.reachable, "the server answers again") }
            refused = true
        } catch {
            if !wasUnreachable { log(.unreachable, error.localizedDescription) }
        }
        // The person may have logged in again while the check was going: its answer was for the old token.
        if refused, Token.load() == token {
            if await Self.readLedger().needsLogin() == nil {
                log(.logIn, "the server no longer accepts this phone's token")
            }
            needsLogin = true
        }
        await refresh().value
    }

    /// The ledger of the whole event log, made off the main thread: the log grows with every upload.
    private nonisolated static func readLedger() async -> Ledger {
        await Task.detached { Ledger(events: EventLog.readAll()) }.value
    }

    private func log(_ kind: EventKind, _ text: String) {
        EventLog.append(Event(t: Date(), who: "app", kind: kind, detail: text))
    }
}

private extension Duration {
    var milliseconds: Double {
        Double(components.seconds) * 1000 + Double(components.attoseconds) / 1e15
    }
}
