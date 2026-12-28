import Combine
import Photos
import SwiftUI

/// The sheet the avatar at the top of Photos opens: who is logged in, where sync stands and its
/// settings, family and sharing, the library viewed, the server. Each part opens with where it
/// stands and keeps its explanations to a short line beside the row they belong to.
struct AccountSheet: View {
    @Bindable var model: AppModel
    let state: LibraryState

    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    private let tick = Timer.publish(every: 5, on: .main, in: .common).autoconnect()
    @State private var loggingInAgain = false
    @State private var askingScope = false
    @State private var askingForegroundScope = false
    @State private var askingLogOut = false
    @State private var showingNotSent = false
    @State private var sharedCount = 0
    @State private var sharedNew = false
    #if DEBUG
    /// For runs on the simulator without touching the screen: `FOTELA_DEBUG_OPEN` names a page to
    /// open over the sheet (family, shared, devices, password, notsent, about, licences, name, server,
    /// share:<library slug>, person:<account id>, invite, review, isthisyou, link: the first named
    /// person's "Who is this?", trash, people, album: the first album).
    @State private var debugOpen = ProcessInfo.processInfo.environment["FOTELA_DEBUG_OPEN"]
    #endif

    private var host: String { model.settings.map { $0.server.host() ?? $0.server.absoluteString } ?? "" }

    var body: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                List {
                    profile
                    syncCard
                    syncRows.id("sync")
                    people
                    library.id("library")
                    server.id("server")
                    about
                    logOut
                    #if DEBUG
                    events
                    #endif
                }
                #if DEBUG
                // `FOTELA_DEBUG_SCROLL` (sync, library, server) scrolls the sheet there once it is read.
                .task {
                    guard let anchor = ProcessInfo.processInfo.environment["FOTELA_DEBUG_SCROLL"] else { return }
                    try? await Task.sleep(for: .seconds(2))
                    proxy.scrollTo(anchor, anchor: .top)
                }
                #endif
            }
            .listSectionSpacing(.compact)
            .scrollContentBackground(.hidden)
            .background(Palette.bg)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { dismiss() } label: { Image(systemName: "xmark") }
                        .accessibilityLabel("Close")
                }
            }
            // The spinner waits for the account (its name, what is shared), which the server
            // answers at once; the sync status, slow to read on a phone with many photos, follows
            // when its read ends.
            .refreshable {
                Task { await model.check() }
                await state.refresh()
            }
            .onAppear { model.refresh() }
            .onReceive(tick) { _ in model.refreshIfIdle() }
            .task(id: state.generation) { await loadShared() }
            .confirmationDialog("Which photos should be synced?", isPresented: $askingScope, titleVisibility: .visible) {
                Button("Only photos taken from now on") { model.setBackground(true, scope: .fromNow) }
                Button("Everything, older photos too") { model.setBackground(true, scope: .everything) }
            } message: { scopeMessage }
            .confirmationDialog("Which photos should be synced?", isPresented: $askingForegroundScope, titleVisibility: .visible) {
                Button("Only photos taken from now on") { model.chooseScope(.fromNow) }
                Button("Everything, older photos too") { model.chooseScope(.everything) }
            } message: { scopeMessage }
            .navigationDestination(isPresented: $showingNotSent) { NotSentView(model: model) }
            .sheet(isPresented: $loggingInAgain) {
                LogInAgainView(model: model)
            }
            #if DEBUG
            .navigationDestination(isPresented: Binding(get: { debugOpen != nil && debugOpen != "invite" },
                                                         set: { if !$0 { debugOpen = nil } })) {
                debugPage(debugOpen ?? "")
            }
            .sheet(isPresented: Binding(get: { debugOpen == "invite" }, set: { if !$0 { debugOpen = nil } })) {
                InviteView(state: state, onDone: { debugOpen = nil })
            }
            #endif
        }
        .presentationDetents([.large])
        .background(Palette.bg)
    }

    #if DEBUG
    @ViewBuilder private func debugPage(_ name: String) -> some View {
        if name == "family" { FamilyView(state: state) }
        else if name == "shared" { SharedWithYouView(state: state) }
        else if name == "devices" { DevicesView(model: model) }
        else if name == "password" { NewPasswordView(model: model) }
        else if name == "notsent" { NotSentView(model: model) }
        else if name == "about" { AboutView() }
        else if name == "licences" { LicenceView(title: "Open source used", files: ["rust-crates"]) }
        else if name == "name" { OwnNameView(state: state) }
        else if name == "server", let client = state.client { ServerView(client: client, host: host) }
        else if name.hasPrefix("share:") { LibraryShareView(state: state, slug: String(name.dropFirst(6))) }
        else if name.hasPrefix("person:") { FamilyPersonView(state: state, accountId: String(name.dropFirst(7))) }
        else if name == "review" { ReviewView(state: state) }
        else if name == "isthisyou" { IsThisYouView(state: state, onDone: { debugOpen = nil }) }
        else if name == "link" { DebugPersonLink(state: state) }
        else if name == "trash" { TrashView(state: state) }
        else if name == "people" { PeopleView(state: state) }
        else if name == "album" { DebugFirstAlbum(state: state) }
    }
    #endif

    private func loadShared() async {
        guard let client = state.client else { sharedCount = 0; sharedNew = false; return }
        do {
            let lists = try await client.sharedLists()
            sharedCount = lists.libraries.count + lists.albums.count
            sharedNew = anyNew(lists: lists)
        } catch {
            sharedCount = 0
            sharedNew = false
        }
    }

    // MARK: Profile

    /// The person logged in: their initial, name, login and role. Opens the page that changes the
    /// name.
    @ViewBuilder private var profile: some View {
        let name = state.accountName ?? model.settings?.login ?? ""
        // At the accessibility sizes the initial goes above the name, as on a family row.
        let layout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10)) : AnyLayout(HStackLayout(spacing: 14))
        let face = layout {
            Avatar(name: name, size: 56)
            VStack(alignment: .leading, spacing: 2) {
                Text(name).scaledFont(20, weight: .semibold).foregroundStyle(Palette.ink)
                Text([model.settings?.login, state.client == nil ? nil : state.administrator ? "Administrator" : "Member"]
                    .compactMap { $0 }.joined(separator: " · "))
                    .scaledFont(15).foregroundStyle(Palette.muted)
            }
        }
        .padding(.vertical, 4)
        Section {
            if state.client != nil {
                NavigationLink { OwnNameView(state: state) } label: { face }
                    .accessibilityHint("Change your name")
            } else {
                face
            }
        }
    }

    // MARK: Sync

    /// Where sync stands, one state at a time, the most pressing first.
    private enum SyncState {
        case stopped, paused, unreachable(since: Date, why: String?), sending, held(Int, since: Date?)
        case askAccess, noAccess, choose, failed(Int), synced(Date), nothingYet
    }

    private var syncState: SyncState {
        #if DEBUG
        if let forced = Self.debugSyncState { return forced }
        #endif
        if model.needsLogin { return .stopped }
        if model.paused { return .paused }
        if let down = model.status.unreachable { return .unreachable(since: down.t, why: down.detail) }
        // The app sends itself, and takes back what iOS held: no "held back" while it does.
        if model.foregroundActive { return .sending }
        if let flight = model.status.inFlight, flight.heldBack > 0 { return .held(Int(flight.heldBack), since: flight.oldestHeld) }
        if model.photosLeft > 0 || (model.status.inFlight?.sending ?? 0) > 0 { return .sending }
        switch model.photoAccess {
        case .notDetermined: return .askAccess
        case .denied, .restricted: return .noAccess
        default: break
        }
        if model.settings != nil && model.settings?.cutoff == nil { return .choose }
        // A failure is never hidden behind "Up to date" (S6).
        if !model.status.failures.isEmpty { return .failed(model.status.failures.count) }
        if let t = model.status.lastReached { return .synced(t) }
        return .nothingYet
    }

    #if DEBUG
    /// `FOTELA_DEBUG_SYNC` shows the card in one state whatever sync is doing: stopped, paused,
    /// unreachable, sending, held, access, noaccess, choose, failed, synced, nothing.
    private static var debugSyncState: SyncState? {
        switch ProcessInfo.processInfo.environment["FOTELA_DEBUG_SYNC"] {
        case "stopped": .stopped
        case "paused": .paused
        case "unreachable": .unreachable(since: .now.addingTimeInterval(-1500), why: "Could not connect to the server.")
        case "sending": .sending
        case "held": .held(6, since: .now.addingTimeInterval(-7200))
        case "access": .askAccess
        case "noaccess": .noAccess
        case "choose": .choose
        case "failed": .failed(2)
        case "synced": .synced(.now.addingTimeInterval(-90))
        case "nothing": .nothingYet
        default: nil
        }
    }
    #endif

    private var waiting: String {
        model.status.waiting == 0 ? "Nothing waiting" : "\(model.status.waiting.formatted()) waiting"
    }

    private var syncCard: some View {
        Section {
            switch syncState {
            case .stopped:
                StatusCard(tone: .bad, symbol: "exclamationmark", title: "Sync has stopped",
                           detail: "This phone was logged out · \(waiting)") {
                    Button("Log in again") { loggingInAgain = true }.buttonStyle(.wideFill)
                    problem
                }
            case .paused:
                StatusCard(tone: .neutral, symbol: "pause.fill", title: "Sync paused", detail: waiting) {
                    Button("Resume sync") { Task { await model.setPaused(false) } }
                        .buttonStyle(.wideSoft).disabled(model.busy)
                    problem
                }
            case .unreachable(let since, let why):
                StatusCard(tone: .bad, symbol: "wifi.exclamationmark", title: "Server not answering",
                           detail: "Since \(since.formatted(date: .omitted, time: .shortened)) · \(waiting)") {
                    if let why { Text(why).scaledFont(14).foregroundStyle(Palette.muted) }
                    problem
                }
            case .sending:
                SyncProgress(model: model, host: host)
                problem
            case .held(let count, let since):
                StatusCard(tone: .attention, symbol: "clock", title: "\(count.formatted()) held back by iOS",
                           detail: since.map { "Waiting since \($0.formatted(.relative(presentation: .named)))" } ?? "Waiting over 30 minutes") {
                    Button("Send what's missing") { Task { await model.sendMissing() } }
                        .buttonStyle(.wideSoft).disabled(model.busy)
                    if let result = model.sendResult {
                        Text(result).scaledFont(14).foregroundStyle(Palette.muted)
                    }
                    problem
                }
            case .askAccess:
                StatusCard(tone: .attention, symbol: "photo", title: "Allow access to photos",
                           detail: host.isEmpty ? nil : "So they can sync to \(host)") {
                    Button("Allow access") { Task { await model.askForPhotos() } }.buttonStyle(.wideFill)
                    problem
                }
            case .noAccess:
                StatusCard(tone: .bad, symbol: "lock", title: "No access to photos",
                           detail: "Allow it in Settings to sync") {
                    Button("Open Settings", action: openSettings).buttonStyle(.wideSoft)
                    problem
                }
            case .choose:
                StatusCard(tone: .attention, symbol: "photo.on.rectangle", title: "Choose what to sync",
                           detail: "New photos only, or older ones too") {
                    Button("Choose…", action: chooseScope).buttonStyle(.wideFill)
                    problem
                }
            case .failed(let count):
                StatusCard(tone: .bad, symbol: "exclamationmark", title: count == 1 ? "1 photo failed" : "\(count.formatted()) photos failed",
                           detail: lastSynced) {
                    Button("See what failed") { showingNotSent = true }.buttonStyle(.wideSoft)
                    problem
                }
            case .synced(let t):
                StatusCard(tone: .ok, symbol: "checkmark", title: "Up to date",
                           detail: "Last synced \(t.formatted(.relative(presentation: .named)))") { problem }
            case .nothingYet:
                StatusCard(tone: .neutral, symbol: "arrow.up", title: "Nothing synced yet",
                           detail: goesTo) { problem }
            }
        }
    }

    private var lastSynced: String? {
        model.status.lastReached.map { "Last synced \($0.formatted(.relative(presentation: .named)))" }
    }

    private var goesTo: String? {
        guard let name = model.settings?.libraryName else { return nil }
        return "Photos go to \(name)"
    }

    /// What last went wrong, under the state it concerns.
    @ViewBuilder private var problem: some View {
        if let problem = model.problem {
            Text(problem).scaledFont(14).foregroundStyle(Palette.danger)
        }
    }

    private var scopeMessage: some View {
        Text("Photos already on the server are not sent again. This is asked once.")
    }

    /// The first choice of what to sync: with the background switch on it goes through
    /// `setBackground`, otherwise only the choice is kept.
    private func chooseScope() {
        if model.extensionUsable { askingScope = true } else { askingForegroundScope = true }
    }

    private func openSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
    }

    private var whichPhotos: String {
        guard let s = model.settings, let cutoff = s.cutoff else { return "Not chosen" }
        return s.scope == .everything ? "Everything" : "From \(cutoff.formatted(date: .abbreviated, time: .omitted))"
    }

    private var syncRows: some View {
        Section {
            background
            if model.settings != nil && model.settings?.cutoff == nil {
                Button(action: chooseScope) {
                    LabeledContent {
                        Text("Choose").foregroundStyle(Palette.accent)
                    } label: {
                        RowLabel(title: "Which photos", symbol: "photo.on.rectangle")
                    }
                }
            } else {
                LabeledContent {
                    Text(whichPhotos)
                } label: {
                    RowLabel(title: "Which photos", symbol: "photo.on.rectangle")
                }
            }
            NavigationLink {
                NotSentView(model: model)
            } label: {
                let failed = model.status.failures.count
                LabeledContent {
                    Text("\(model.status.waiting + failed)").monospacedDigit()
                } label: {
                    RowLabel(title: "Not sent", symbol: "tray.and.arrow.up",
                             hint: failed > 0 ? "\(failed) failed" : nil, hintTone: Palette.danger)
                }
            }
            if model.loggedIn && model.settings?.cutoff != nil {
                Toggle(isOn: $model.keepAwake) {
                    RowLabel(title: "Keep screen on", symbol: "sun.max", hint: "While the app syncs")
                }
                if !model.paused {
                    Button { Task { await model.setPaused(true) } } label: {
                        RowLabel(title: "Pause sync", symbol: "pause.circle")
                    }
                    .disabled(model.busy)
                }
            }
        } header: {
            Text("Sync")
        }
    }

    /// Whether iOS sends photos while the app is closed. Without access to every photo there is no
    /// switch: photos are sent only while the app is open.
    @ViewBuilder private var background: some View {
        let title = "Sync in the background"
        let symbol = "arrow.triangle.2.circlepath"
        switch model.photoAccess {
        case .authorized:
            Toggle(isOn: Binding(get: { model.backgroundOn }, set: { on in
                if on && model.asksScope { askingScope = true } else { model.setBackground(on) }
            })) {
                RowLabel(title: title, symbol: symbol, hint: model.backgroundOn ? nil : "Off: only while the app is open")
            }
        case .limited:
            Button(action: openSettings) {
                LabeledContent {
                    Text("Needs all photos")
                } label: {
                    RowLabel(title: title, symbol: symbol, hint: "Only while the app is open")
                }
            }
        default:
            LabeledContent {
                Text("Off")
            } label: {
                RowLabel(title: title, symbol: symbol)
            }
        }
    }

    // MARK: Family and sharing

    @ViewBuilder private var people: some View {
        if state.client != nil {
            Section {
                NavigationLink {
                    FamilyView(state: state)
                } label: {
                    RowLabel(title: "Family & friends", symbol: "person.2")
                }
                NavigationLink {
                    SharedWithYouView(state: state)
                } label: {
                    LabeledContent {
                        HStack(spacing: 8) {
                            if sharedCount > 0 { Text("\(sharedCount)").monospacedDigit() }
                            if sharedNew {
                                Circle().fill(Palette.accent).frame(width: 8, height: 8)
                                    .accessibilityLabel("New")
                            }
                        }
                    } label: {
                        RowLabel(title: "Shared with you", symbol: "rectangle.stack.badge.person.crop")
                    }
                }
            }
        }
    }

    // MARK: Library

    /// The library viewed (the backup target stays the one chosen at login), where this phone
    /// syncs, and sharing the one viewed.
    @ViewBuilder private var library: some View {
        if !state.libraries.isEmpty || model.settings?.libraryName != nil {
            Section {
                let items = state.current.map { DayHeading.items(Int($0.dated) + Int($0.undated)) }
                let synced = model.settings?.libraryName
                if state.libraries.count == 1, let info = state.current, synced == nil || synced == info.name {
                    // One library, the one this phone syncs to: one row says both.
                    RowLabel(title: info.name, symbol: "photo.stack",
                             hint: [items, synced == nil ? nil : "this phone syncs here"].compactMap { $0 }.joined(separator: " · "))
                } else if state.libraries.count > 1 {
                    Picker(selection: Binding(get: { state.slug ?? "" }, set: { state.choose($0) })) {
                        ForEach(state.libraries, id: \.slug) { info in
                            Text(info.name).tag(info.slug)
                        }
                    } label: {
                        RowLabel(title: "Showing", symbol: "photo.stack", hint: items)
                    }
                    .pickerStyle(.menu)
                    .tint(Palette.muted)
                } else if let info = state.current {
                    LabeledContent {
                        Text(info.name)
                    } label: {
                        RowLabel(title: "Showing", symbol: "photo.stack", hint: items)
                    }
                }
                if let name = synced, state.libraries.count != 1 || state.current?.name != name {
                    LabeledContent {
                        Text(name)
                    } label: {
                        RowLabel(title: "This phone syncs to", symbol: "iphone")
                    }
                }
                if let info = state.current, mayShareLibrary(level: info.level, administrator: state.administrator) {
                    NavigationLink {
                        LibraryShareView(state: state, slug: info.slug)
                    } label: {
                        RowLabel(title: "Share \(info.name)", symbol: "person.badge.plus")
                    }
                }
            } header: {
                Text("Library")
            }
        }
    }

    // MARK: Server

    private var server: some View {
        Section {
            let address = LabeledContent {
                Text(host)
            } label: {
                RowLabel(title: "Server", symbol: "server.rack")
            }
            if state.administrator, let client = state.client {
                NavigationLink { ServerView(client: client, host: host) } label: { address }
            } else {
                address
            }
            NavigationLink {
                DevicesView(model: model)
            } label: {
                RowLabel(title: "Devices", symbol: "laptopcomputer.and.iphone")
            }
            if state.outside {
                RowLabel(title: "Password", symbol: "key", hint: "You sign in with another service. Change it there.")
            } else {
                NavigationLink {
                    NewPasswordView(model: model)
                } label: {
                    RowLabel(title: "New password", symbol: "key")
                }
            }
        } header: {
            Text("Account")
        }
    }

    private var about: some View {
        Section {
            NavigationLink { AboutView() } label: {
                LabeledContent {
                    Text(AboutView.version).monospacedDigit()
                } label: {
                    RowLabel(title: "About fotela", symbol: "info.circle")
                }
            }
        }
    }

    private var logOut: some View {
        Section {
            Button(role: .destructive) { askingLogOut = true } label: {
                Label("Log out of this phone", systemImage: "rectangle.portrait.and.arrow.right")
                    .foregroundStyle(Palette.danger)
            }
            .confirmationDialog("Log out of this phone?", isPresented: $askingLogOut, titleVisibility: .visible) {
                Button("Log out", role: .destructive) { Task { await model.logOut() } }
            }
        }
    }

    // MARK: Debug

    #if DEBUG
    private var events: some View {
        Section {
            LabeledContent("Extension last ran") {
                Text(model.status.lastWake.map { $0.formatted(.relative(presentation: .named)) } ?? "never")
            }
            ShareLink("Share the event log", item: EventLog.file)
            ForEach(Array(model.events.suffix(40).reversed().enumerated()), id: \.offset) { _, e in
                VStack(alignment: .leading, spacing: 2) {
                    Text("\(e.t.formatted(date: .omitted, time: .standard)) \(e.who) \(String(describing: e.kind)) \(e.outcome ?? "")")
                        .font(.caption.monospaced())
                    if let line = e.name ?? e.detail {
                        Text(line).font(.caption2).foregroundStyle(Palette.muted)
                    }
                }
            }
        } header: {
            Text("Events")
        }
    }
    #endif
}

/// Sync at work, as a status card: how many photos are left of this stretch, a bar, what is being
/// sent now and by whom, and why it may be slow.
private struct SyncProgress: View {
    let model: AppModel
    let host: String

    var body: some View {
        let total = max(model.runTotal, model.photosLeft)
        let done = model.runDone
        let left = total - done
        let uploader = ForegroundUpload.shared
        StatusCard(tone: .busy, symbol: "arrow.up",
                   title: left == 0 ? "Sending to \(host)" : "\(left.formatted()) photo\(left == 1 ? "" : "s") left",
                   detail: activity(uploader)) {
            VStack(alignment: .leading, spacing: 6) {
                Group {
                    if total > 0 {
                        ProgressView(value: Double(done), total: Double(total))
                    } else {
                        ProgressView()
                    }
                }
                .progressViewStyle(.linear).tint(Palette.accent)
                if total > 0 {
                    Text("\(done.formatted()) of \(total.formatted()) done")
                        .monospacedDigit().scaledFont(13).foregroundStyle(Palette.muted)
                }
            }
            if uploader.cooling || model.hot {
                Label("The phone is hot: sending waits until it cools", systemImage: "thermometer.high")
                    .scaledFont(14).foregroundStyle(Palette.warnInk)
            } else if let until = uploader.refusedUntil {
                Label("The server takes no photos now. Next try at \(until.formatted(date: .omitted, time: .shortened))",
                      systemImage: "clock.arrow.circlepath")
                    .scaledFont(14).foregroundStyle(Palette.warnInk)
            } else if model.lowPower {
                Label("Low Power Mode: iOS may hold uploads back", systemImage: "battery.25")
                    .scaledFont(14).foregroundStyle(Palette.warnInk)
            }
        }
    }

    private func activity(_ uploader: ForegroundUpload) -> String {
        let megabytes = (Double(uploader.sentBytes) / 1_000_000).formatted(.number.precision(.fractionLength(0)))
        let sent = uploader.sentBytes > 0 ? " · \(megabytes) MB sent" : ""
        if uploader.sending > 0 { return "Sending \(uploader.sending) at a time\(sent)" }
        if uploader.refusedUntil != nil { return "Waiting for the server" }
        if model.foregroundActive { return "Checking with the server\(sent)" }
        let system = model.status.inFlight?.sending ?? 0
        if system > 0 { return "iOS is sending \(system)" }
        return "Waiting for iOS to send them"
    }
}

#if DEBUG
/// The first album of the library viewed: for runs on the simulator.
private struct DebugFirstAlbum: View {
    let state: LibraryState
    @State private var albumId: String?

    var body: some View {
        Group { if let albumId { AlbumView(state: state, albumId: albumId) } else { ProgressView() } }
            .task(id: state.slug) {
                guard let client = state.client, let slug = state.slug else { return }
                albumId = try? await client.albums(slug: slug).first?.albumId
            }
    }
}

/// The first named person of the library viewed, on their "Who is this?" page: for runs on the
/// simulator.
private struct DebugPersonLink: View {
    let state: LibraryState
    @State private var person: NamedPerson?

    var body: some View {
        Group { if let person { PersonLinkView(state: state, person: person) } else { ProgressView() } }
            .task(id: state.slug) {
                guard let client = state.client, let slug = state.slug else { return }
                person = try? await client.namedPeople(slug: slug).first
            }
    }
}
#endif
