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
    /// The event log's key of every file the server has (`Ledger.filesOnServer`).
    var onServer: Set<String> = []
    /// The server's asset id of those files where an answer named it (`Ledger.serverAssets`).
    var serverAssets: [String: String] = [:]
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
    /// Whether the sheet that sets up sync (log in, then which photos) is open.
    var setupOpen = false
    /// The link the app was opened with, while its sheet is up: over the setup sheet when that is
    /// open, else over the tabs.
    var openedInSetup: OpenedLink?
    var opened: OpenedLink?
    /// The account the first login on this phone answered with, for the setup screen to name. Not saved.
    private(set) var account: DeviceAccount?
    /// The server no longer accepts this phone's token (an upload or the app's check was answered
    /// `log_in`), and the person has not logged in again since. From the event log.
    var needsLogin = false
    private var lastCheck: Date?
    /// With scope "everything": the older photos not yet looked at. The app, open, checks them
    /// with the server first; otherwise the job loop hands them to the system. Nil before they
    /// are listed, and with scope "from now".
    var backlogLeft: Int?
    /// The event log's key of every file the server has, for the marks on the phone's photos.
    private(set) var onServer: Set<String> = []
    /// The server's asset id of each of the phone's files whose upload or check named one, by the
    /// file's key: how a phone photo opened in the viewer finds its copy on the server.
    private(set) var serverAssets: [String: String] = [:]
    /// Whether the app is in the foreground now.
    private var active = false
    private var heartbeat: Task<Void, Never>?
    /// Whether the app is sending photos itself, open on the screen; true while the uploader's
    /// loop is going.
    var foregroundActive = false { didSet { keepScreenOn() } }
    /// "Keep the screen on while syncing": the person's choice, off by default. Only the app reads
    /// it, so it lives in the app's own defaults, not in the settings.
    var keepAwake = UserDefaults.standard.bool(forKey: "sync.keepAwake") {
        didSet {
            UserDefaults.standard.set(keepAwake, forKey: "sync.keepAwake")
            keepScreenOn()
        }
    }
    /// The photos left when this stretch of syncing began, or more if more came: what the
    /// progress bar counts down from. Zero when nothing is left. Kept across launches, so the
    /// bar goes on where it was after the app was killed.
    private(set) var runTotal = UserDefaults.standard.integer(forKey: "sync.runTotal") {
        didSet { if runTotal != oldValue { UserDefaults.standard.set(runTotal, forKey: "sync.runTotal") } }
    }
    /// The app's count of photos done when this stretch began.
    private(set) var runStartDone = 0
    /// Photos done in this stretch: by the count of photos left, or by the app's own count when
    /// that is ahead, as it is until the status is next read.
    var runDone: Int {
        let total = max(runTotal, photosLeft)
        return min(total, max(total - photosLeft, ForegroundUpload.shared.photosDone - runStartDone))
    }
    /// Why sending may be slow, from the phone: too hot, or Low Power Mode.
    private(set) var hot = false
    private(set) var lowPower = false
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

    /// Set after a login on this phone; the app asks once who the person is, then clears it. Not saved.
    var asksWhoYouAre = false

    func logIn(server text: String, login: String, password: String) async {
        busy = true
        defer { busy = false }
        problem = nil
        do {
            // https://, or http:// on the home network or Tailscale: the core's rule.
            let address = text.trimmingCharacters(in: .whitespaces)
            do { try checkServerAddress(address: address) } catch let CoreError.Invalid(message) {
                throw ServerError(status: 0, code: nil, message: message)
            }
            guard let base = URL(string: address) else {
                throw ServerError(status: 0, code: nil, message: "the address must start with https:// or http://")
            }
            // The keychain first: a failure after the login would leave a device on the server.
            try Token.check()
            let server = Server(base: base)
            try await server.discover()
            let device = try await server.logIn(login: login, password: password, deviceName: Self.deviceName)
            try await begin(device, login: login, on: server)
        } catch {
            problem = error.localizedDescription
        }
    }

    private static var deviceName: String { "\(UIDevice.current.model) (fotela)" }

    /// The first login on this phone, answered with `device`: its library, token and settings.
    private func begin(_ device: DeviceLogin, login: String, on server: Server) async throws {
        var server = server
        server.token = device.token
        guard let library = try await server.libraries().first(where: \.takesUploads) else {
            throw ServerError(status: 0, code: nil, message: "this account cannot upload to any library")
        }
        try Token.save(device.token)
        let s = Settings(server: server.base, login: login, deviceID: device.deviceId, slug: library.slug, libraryName: library.name)
        try s.save()
        settings = s
        account = device.account
        needsLogin = false
        log(.loggedIn, "logged in as \(login), library \(library.slug)")
        refresh()
        asksWhoYouAre = true
    }

    /// After the server stopped accepting this phone's token: a new token for the same server,
    /// login and library. Unlike logging out, the cutoff, the list of waiting photos and the event
    /// log stay, so photos taken in the meantime are still sent. Jobs made with the old token are
    /// retried or made again with the new one by the job loop.
    func logInAgain(password: String) async {
        guard let s = settings else { return }
        busy = true
        defer { busy = false }
        problem = nil
        do {
            let server = Server(base: s.server)
            try await server.discover()
            let device = try await server.logIn(login: s.login, password: password, deviceName: Self.deviceName)
            try await goOn(as: device, settings: s)
        } catch {
            problem = error.localizedDescription
        }
    }

    /// Goes on with the new token of `device` where the settings `s` left off.
    private func goOn(as device: DeviceLogin, settings s: Settings) async throws {
        var s = s
        let server = Server(base: s.server, token: device.token)
        guard let library = try await server.libraries().first(where: { $0.slug == s.slug }), library.takesUploads else {
            throw ServerError(status: 0, code: nil, message: "this account can no longer upload to the library \(s.libraryName)")
        }
        try Token.save(device.token)
        // The old device is most likely revoked already; if not, it goes now.
        let old = s.deviceID
        try? await server.logOut(deviceID: old)
        s.deviceID = device.deviceId
        try s.save()
        settings = s
        needsLogin = false
        log(.loggedIn, "logged in again as \(s.login)")
        // A read already going would bring back the need to log in.
        refresh()
        let token = device.token
        let current = s
        // The app sends while open; the job loop deals with the jobs made with the old token
        // and, while the app sends, makes none.
        startForeground()
        if extensionUsable {
            await Task.detached { _ = JobPump(settings: current, token: token, who: "app").run() }.value
        }
        refresh()
    }

    /// A link the app was opened with: from the Camera, or "Open in fotela" on the page.
    func open(_ url: URL) {
        let link = OpenedLink(link: readFotelaLink(text: url.absoluteString))
        if case .phone = link.link, !loggedIn { setupOpen = true }
        if setupOpen { openedInSetup = link } else { opened = link }
    }

    /// Why a code of "Add a phone" is not for this phone, found without a word to any server.
    func refusal(of link: AddPhoneLink) -> CodeProblem? {
        do { try checkServerAddress(address: link.origin) } catch let CoreError.Invalid(message) {
            return CodeProblem(text: "The address in the code, \(link.origin), will not do: \(message).")
        } catch {
            return CodeProblem(text: error.localizedDescription)
        }
        guard loggedIn, let s = settings else { return nil }
        let base = s.server.absoluteString
        guard needsLogin else {
            return CodeProblem(title: "Already logged in",
                               text: "This phone syncs to \(serverName(address: base)) as \(s.login), and the code was not used. To use another account, log out of this phone first.")
        }
        guard sameServer(origin: link.origin, base: base) else {
            // The same name twice says nothing: then the two differ in http and https.
            let names = (link.serverName, serverName(address: base))
            let (other, own) = names.0 == names.1 ? (link.origin, base) : names
            return CodeProblem(title: "A code of another server",
                               text: "This code is for \(other). This phone syncs to \(own): open fotela there and show a code.")
        }
        return nil
    }

    /// Logs in with a code of "Add a phone", once the person has said yes to its server: the first
    /// login of this phone, or again where the server stopped accepting it. Nil when logged in.
    func logIn(with link: AddPhoneLink) async -> CodeProblem? {
        if let refusal = refusal(of: link) { return refusal }
        guard !busy, let base = URL(string: link.origin) else { return CodeProblem(text: "fotela is busy. Try again.", codeLeft: true) }
        busy = true
        defer { busy = false }
        problem = nil
        let server = Server(base: base)
        let device: DeviceLogin
        do {
            try await server.discover()
            // The keychain before the code: a failure after it would use it up for nothing.
            if !loggedIn { try Token.check() }
            device = try await server.logIn(code: link.code, deviceName: Self.deviceName)
        } catch {
            return CodeProblem(error, origin: link.origin)
        }
        // The code is used up from here, and the server has a device for this phone.
        do {
            if loggedIn, let s = settings {
                guard sameAccount(answered: device.account, login: s.login) else {
                    throw CodeProblem(title: "A code of another account",
                                      text: "This is a code of \(device.account.words). This phone stays with \(s.login), and what waits to be sent stays. Show a code while logged in as \(s.login).")
                }
                try await goOn(as: device, settings: s)
            } else {
                try await begin(device, login: device.account.login, on: server)
            }
            return nil
        } catch {
            // Not left behind on the account: this phone never uses the device it was given.
            let removed = (try? await Server(base: base, token: device.token).revoke(deviceID: device.deviceId)) != nil
            var problem = error as? CodeProblem ?? CodeProblem(text: error.localizedDescription)
            if !removed { problem.text += "\n\nThe server still lists this phone for \(device.account.words). Log it out on your computer: click your name, then find it in the list." }
            return problem
        }
    }

    func logOut() async {
        if let s = settings, let token = Token.load() {
            try? await Server(base: s.server, token: token).logOut(deviceID: s.deviceID)
        }
        setBackground(false)
        stopForeground()
        // Their answers would come when another account may be logged in.
        await Task.detached { JobPump.cancelUnfinished() }.value
        // In the account's own log, which is found again when the person logs in there again.
        log(.note, "logged out")
        Token.remove()
        Settings.remove()
        account = nil
        Discovery.remove()
        try? Pause.set(false)
        paused = Pause.isOn
        needsLogin = false
        settings = nil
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
                    if s.scope == .everything { log(.note, "syncing everything: photos taken before now are sent too") }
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
                // from "Start sync" in a TestFlight build and switched the extension on all the same.
                // What counts is the state afterwards; the error is kept in the log.
                log(on ? .enabled : .disabled, "background upload \(on ? "on" : "off"), though iOS answered: \(error.localizedDescription)")
            } else {
                problem = message
                log(.note, message)
            }
        }
        backgroundOn = PHPhotoLibrary.shared().uploadJobExtensionEnabled
        startForeground()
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
        if scope == .everything { log(.note, "syncing everything: photos taken before now are sent too") }
        startForeground()
    }

    /// The app came to the foreground or went to the background (not merely inactive, as under
    /// Control Centre). Open, the app sends what is waiting itself; gone, it hands it to the system.
    func setActive(_ active: Bool) {
        self.active = active
        keepScreenOn()
        guard active else {
            heartbeat?.cancel()
            stopForeground()
            handOver()
            return
        }
        // The start decides on the need to log in and the access, so it waits for a read of them.
        // While open, the status is read every half minute even with the sync settings closed:
        // each read starts the app's sending again if it stopped with photos left.
        heartbeat?.cancel()
        heartbeat = Task {
            await refresh().value
            while !Task.isCancelled && self.active {
                startForeground()
                try? await Task.sleep(for: .seconds(30))
                refreshIfIdle()
            }
        }
    }

    /// Starts the app's own uploads while the app is open, the phone is logged in, a cutoff was
    /// chosen and sync is not paused.
    func startForeground() {
        guard !Pause.isOn, active, !foregroundActive, !needsLogin, photoAccess == .authorized || photoAccess == .limited,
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
        takeBack(settings: s, token: token)
    }

    /// What was handed to the system while the app was away and is not sent yet is cancelled,
    /// so the app, now open, sends it itself. Off the main thread: the run may wait for the
    /// extension's. The app's loop may have finished before the files were freed: then it starts
    /// again.
    private func takeBack(settings s: Settings, token: String) {
        guard extensionUsable else { return }
        Task {
            await Task.detached {
                _ = await JobPump.locked { JobPump(settings: s, token: token, who: "app", takeBack: true).runHoldingLock() }
            }.value
            await refresh().value
            startForeground()
        }
    }

    /// Stops the app's own uploads: those already started finish in the session.
    func stopForeground() {
        ForegroundUpload.shared.stop()
    }

    /// The app left the screen: what is waiting, older photos included, goes to the system now,
    /// rather than at the extension's next run. Under a background task, and without waiting for the lock: a run
    /// that holds it is making the jobs already, and one waiting here could be suspended
    /// holding it.
    private func handOver() {
        guard extensionUsable, !Pause.isOn, !needsLogin, let s = settings, s.cutoff != nil, let token = Token.load() else { return }
        let app = UIApplication.shared
        let task = BackgroundTask()
        task.id = app.beginBackgroundTask(withName: "hand over to iOS") { task.end() }
        Task {
            await Task.detached { _ = JobPump(settings: s, token: token, who: "app").run() }.value
            task.end()
        }
    }

    /// The screen stays on only while the app is open and sending, and the person asked for it.
    private func keepScreenOn() {
        UIApplication.shared.isIdleTimerDisabled = keepAwake && active && foregroundActive
    }

    /// Pauses backup or resumes it. Paused, nothing is checked or sent: the check of older
    /// photos and the app's own uploads stop, and the job loop cancels the system's jobs and
    /// makes none, in the app and in the extension, until backup is resumed.
    func setPaused(_ on: Bool) async {
        problem = nil
        do {
            try Pause.set(on)
        } catch {
            problem = "Could not \(on ? "pause" : "resume") sync: \(error.localizedDescription)"
            log(.note, problem!)
        }
        paused = Pause.isOn
        guard paused == on else { return }
        // Not busy: the job loop's run below may wait for the extension's, and the button must
        // stay usable meanwhile.
        log(.note, on ? "backup paused" : "backup resumed")
        if on {
            ForegroundUpload.shared.cancelAll()
        } else {
            startForeground()
        }
        // The system's jobs now rather than at the extension's next run: cancelled when paused;
        // when resumed, finished ones are dealt with, and new ones are made only if the app is
        // not sending itself. A run going now is waited for; it may have read the flag before it
        // changed.
        if extensionUsable, let s = settings, let token = Token.load() {
            await Task.detached {
                _ = await JobPump.locked { JobPump(settings: s, token: token, who: "app").runHoldingLock() }
            }.value
        }
        await refresh().value
    }

    /// What "Send what's missing" last did, for the screen.
    var sendResult: String?

    /// After a long outage the system may not call the extension until the next photo. This
    /// sends what is missing now: it checks the server first, gives files that were given up one
    /// more round of attempts (a file fotela refused stays refused), cancels the jobs the system
    /// holds back, and sends from the app while it is open; where the app cannot send, the job
    /// loop makes the jobs. Two passes, because Photos refuses a new job for a file whose failed
    /// job was dealt with in the same pass. Events are marked `app`.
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
        // Before the passes: while the app sends, they make no jobs.
        startForeground()
        let made = await Task.detached {
            let log = EventLog.of(s)
            let ledger = Ledger(events: log.readAll())
            for failure in ledger.failures() {
                guard let asset = failure.asset, let resource = failure.resource, !ledger.wanted(key: resourceKey(asset: asset, resource: resource)) else { continue }
                log.append(Event(t: Date(), who: "app", kind: .reset, asset: asset, resource: resource, name: failure.name,
                                      detail: "tried again at the person's request"))
            }
            let started = Date()
            // The first pass also cancels jobs the system holds back after failures; Photos may
            // refuse to make a job for a file in the same pass that dealt with its old one.
            _ = JobPump(settings: s, token: token, who: "app", cancelFailing: true).run()
            _ = JobPump(settings: s, token: token, who: "app").run()
            _ = JobPump(settings: s, token: token, who: "app").run()
            return log.readAll().filter { $0.kind == .queued && $0.who == "app" && $0.t >= started }.count
        }.value
        // Files the passes took back from the system, if the app's loop ended meanwhile.
        startForeground()
        await refresh().value
        if foregroundActive {
            sendResult = "Sending from the app while it is open."
            return
        }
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

    /// The photos not yet on the server: those waiting, and the older ones not yet looked at.
    var photosLeft: Int { status.waiting + (backlogLeft ?? 0) }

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
        if onServer != read.onServer { onServer = read.onServer }
        if serverAssets != read.serverAssets { serverAssets = read.serverAssets }
        if let left = read.backlogLeft { backlogLeft = left }
        let left = photosLeft
        if runTotal == 0 && left > 0 { runStartDone = ForegroundUpload.shared.photosDone }
        runTotal = left == 0 ? 0 : max(runTotal, left)
        hot = ProcessInfo.processInfo.thermalState.rawValue >= ProcessInfo.ThermalState.serious.rawValue
        lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        if lastCheck.map({ Date().timeIntervalSince($0) > 30 }) ?? true {
            lastCheck = Date()
            Task { await check() }
        }
    }

    /// Everything the status screen shows, from the event log, the system's job lists and the
    /// list of waiting photos. Touches nothing on the main actor.
    nonisolated static func readStatus(settings: Settings?) -> StatusSnapshot {
        #if DEBUG
        // For runs on the simulator: a read as slow as on a phone with a big library.
        if let slow = ProcessInfo.processInfo.environment["FOTELA_DEBUG_SLOW_READ"].flatMap(Double.init) {
            Thread.sleep(forTimeInterval: slow)
        }
        #endif
        let photoAccess = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        let events = EventLog.of(settings).readAll()
        let ledger = Ledger(events: events)
        var read = StatusSnapshot(photoAccess: photoAccess, backgroundOn: PHPhotoLibrary.shared().uploadJobExtensionEnabled,
                                  events: events, needsLogin: ledger.needsLogin() != nil)
        read.onServer = Set(ledger.filesOnServer())
        read.serverAssets = ledger.serverAssets()
        var st = BackupStatus()
        st.lastReached = ledger.lastReached()
        st.failures = ledger.failures()
        st.lastWake = events.last { $0.kind == .wake }?.t
        // From the log alone: with only some photos allowed, a server that does not answer still shows.
        st.unreachable = ledger.unreachable()
        guard photoAccess == .authorized else { read.status = st; return read }
        var ids: [String]
        if #available(iOS 26.5, *) {
            ids = []
            PHAssetResourceUploadJob.fetchJobs(action: .process, options: nil).enumerateObjects { job, _, _ in
                if job.state != .cancelled { ids.append(job.localIdentifier) }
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
                  let queued = ledger.queued(job: job.localIdentifier) ?? settings.flatMap({ JobPump.queuedByResource(job, ledger: ledger, server: $0.server) }) else { return }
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
        // The answer is about this account, also if the person logs in elsewhere meanwhile.
        let account = EventLog.of(s)
        let wasUnreachable = await Self.readLedger(account).unreachable() != nil
        var refused = false
        do {
            let known = try await Server(base: s.server, token: token).session()
            if wasUnreachable { log(.reachable, "the server answers again", in: account) }
            refused = !known
        } catch let error as ServerError where error.needsLogin {
            if wasUnreachable { log(.reachable, "the server answers again", in: account) }
            refused = true
        } catch {
            // A 401 without fotela's `log_in` too: something in between answered, not the server.
            if !wasUnreachable { log(.unreachable, error.localizedDescription, in: account) }
        }
        // The person may have logged in again while the check was going: its answer was for the old token.
        if refused, Token.load() == token {
            if await Self.readLedger(account).needsLogin() == nil {
                log(.logIn, "the server no longer accepts this phone's token", in: account)
            }
            needsLogin = true
        }
        await refresh().value
    }

    /// The ledger of the whole event log, made off the main thread: the log grows with every upload.
    private nonisolated static func readLedger(_ log: EventLog.Log = EventLog.current) async -> Ledger {
        await Task.detached { Ledger(events: log.readAll()) }.value
    }

    private func log(_ kind: EventKind, _ text: String, in log: EventLog.Log = EventLog.current) {
        log.append(Event(t: Date(), who: "app", kind: kind, detail: text))
    }
}

/// A background task's identifier, ended once, whichever comes first: the work's end or the
/// system's call that time is up.
@MainActor
private final class BackgroundTask {
    var id = UIBackgroundTaskIdentifier.invalid

    func end() {
        guard id != .invalid else { return }
        UIApplication.shared.endBackgroundTask(id)
        id = .invalid
    }
}

private extension Duration {
    var milliseconds: Double {
        Double(components.seconds) * 1000 + Double(components.attoseconds) / 1e15
    }
}

#if DEBUG
extension AppModel {
    /// For runs on the simulator without touching the screen: with `FOTELA_DEBUG_LOGIN` set to
    /// "<server> <login> <password>", a phone not logged in logs in and syncs everything.
    func debugLogIn() async {
        guard !loggedIn, let text = ProcessInfo.processInfo.environment["FOTELA_DEBUG_LOGIN"] else { return }
        let parts = text.split(separator: " ").map(String.init)
        guard parts.count == 3 else { return }
        await logIn(server: parts[0], login: parts[1], password: parts[2])
        chooseScope(.everything)
    }
}
#endif
