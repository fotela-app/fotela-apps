import Combine
import Photos
import SwiftUI

/// The sheet the avatar at the top of Photos opens: the account, sync, the library viewed, the
/// server.
struct AccountSheet: View {
    @Bindable var model: AppModel
    let state: LibraryState

    @Environment(\.dismiss) private var dismiss
    private let tick = Timer.publish(every: 5, on: .main, in: .common).autoconnect()
    @State private var loggingInAgain = false
    @State private var askingScope = false
    @State private var askingForegroundScope = false
    @State private var askingLogOut = false
    @State private var sharedCount = 0
    @State private var sharedNew = false
    @State private var sharedAlbums: [SharedAlbum] = []
    @State private var editingName = false
    #if DEBUG
    /// For runs on the simulator without touching the screen: `FOTELA_DEBUG_OPEN` names a page to
    /// open over the sheet (family, shared, devices, password, share:<library slug>, person:<account id>, invite,
    /// review, isthisyou, link: the first named person's "Who is this?", trash, people, album: the first
    /// album).
    @State private var debugOpen = ProcessInfo.processInfo.environment["FOTELA_DEBUG_OPEN"]
    #endif

    private var host: String { model.settings.map { $0.server.host() ?? $0.server.absoluteString } ?? "" }

    var body: some View {
        NavigationStack {
            List {
                head
                shownAlbums
                links
                backup
                library
                server
                #if DEBUG
                events
                #endif
            }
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
            .navigationDestination(isPresented: $editingName) { OwnNameView(state: state) }
            .sheet(isPresented: $loggingInAgain) {
                NavigationStack { LogInAgainView(model: model) }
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
        guard let client = state.client else { sharedCount = 0; sharedNew = false; sharedAlbums = []; return }
        do {
            let lists = try await client.sharedLists()
            sharedCount = lists.libraries.count + lists.albums.count
            sharedNew = anyNew(lists: lists)
            sharedAlbums = lists.albums
        } catch {
            sharedCount = 0
            sharedNew = false
            sharedAlbums = []
        }
    }

    // MARK: Head

    private var head: some View {
        VStack(spacing: 4) {
            let name = state.accountName ?? model.settings?.login ?? ""
            Avatar(name: name, size: 96)
                .padding(.bottom, 10)
            Text(name).scaledFont(28, weight: .bold).foregroundStyle(Palette.ink)
            if state.client != nil {
                // A button, not a link: a link in a list row takes the whole row and a chevron.
                Button("Change your name") { editingName = true }
                    .scaledFont(15).foregroundStyle(Palette.accent)
                    .buttonStyle(.borderless)
            }
            if let current = state.current {
                Text(DayHeading.items(Int(current.dated) + Int(current.undated)))
                    .monospacedDigit().scaledFont(17, weight: .semibold).foregroundStyle(Palette.ink)
                    .padding(.top, 8)
            }
            statusLine.padding(.top, 6)
            if let problem = model.problem {
                Text(problem).scaledFont(14).foregroundStyle(Palette.danger)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .listRowBackground(Color.clear)
        .listRowSeparator(.hidden)
    }

    @ViewBuilder private var statusLine: some View {
        if model.needsLogin {
            Text("Sync has stopped · \(model.status.waiting) waiting")
                .scaledFont(15, weight: .semibold).foregroundStyle(Palette.danger)
            Text("The server no longer accepts this phone. Photos taken meanwhile are kept for later.")
                .scaledFont(14).foregroundStyle(Palette.muted)
            Button("Log in again") { loggingInAgain = true }
                .buttonStyle(.wideFill).padding(.top, 8)
        } else if model.paused {
            Text("Sync paused · \(model.status.waiting) waiting")
                .monospacedDigit().scaledFont(15).foregroundStyle(Palette.muted)
        } else if let down = model.status.unreachable {
            Text("The server has not answered since \(down.t.formatted(date: .omitted, time: .shortened))")
                .scaledFont(15).foregroundStyle(Palette.danger)
            if let why = down.detail {
                Text(why).scaledFont(14).foregroundStyle(Palette.muted)
            }
        } else if model.foregroundActive {
            // The app sends itself, and takes back what iOS held: no "held back" while it does.
            SyncProgress(model: model, host: host)
        } else if let flight = model.status.inFlight, flight.heldBack > 0 {
            let since = flight.oldestHeld.map { " since \($0.formatted(.relative(presentation: .named)))" } ?? ""
            Text("\(flight.heldBack) held back by iOS\(since)")
                .scaledFont(15, weight: .semibold).foregroundStyle(Palette.warnInk)
            Text("The server answers, but iOS has not sent these for over 30 minutes.")
                .scaledFont(14).foregroundStyle(Palette.muted)
            Button("Send what's missing") { Task { await model.sendMissing() } }
                .buttonStyle(.wideSoft).disabled(model.busy).padding(.top, 8)
            if let result = model.sendResult {
                Text(result).scaledFont(14).foregroundStyle(Palette.muted)
            }
        } else if model.photosLeft > 0 || model.foregroundActive || (model.status.inFlight?.sending ?? 0) > 0 {
            SyncProgress(model: model, host: host)
        } else {
            if let t = model.status.lastReached {
                Text("Synced to \(host) \(t.formatted(.relative(presentation: .named)))")
                    .scaledFont(15).foregroundStyle(Palette.ink)
            } else {
                Text("Nothing synced yet").scaledFont(15).foregroundStyle(Palette.ink)
            }
            if model.loggedIn && !model.extensionUsable {
                Text(model.settings?.cutoff == nil
                     ? "Choose which photos to sync"
                     : model.photoAccess == .limited
                        ? "Photos are sent only while the app is open, because access is limited to selected photos"
                        : "Photos are sent only while the app is open")
                    .scaledFont(14).foregroundStyle(Palette.muted)
            }
        }
    }

    // MARK: Family and sharing

    /// The albums others show to this account, the first two as covers, under a heading that opens
    /// everything shared with it.
    @ViewBuilder private var shownAlbums: some View {
        if !sharedAlbums.isEmpty {
            Section {
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 10, alignment: .top),
                                    GridItem(.flexible(), spacing: 10, alignment: .top)], spacing: 10) {
                    ForEach(sharedAlbums.prefix(2), id: \.albumId) { album in
                        NavigationLink { AlbumView(state: state, albumId: album.albumId) } label: {
                            AlbumCard(title: album.title, count: album.count, cover: album.cover, thumbnails: state.thumbnails)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.vertical, 6)
            } header: {
                NavigationLink { SharedWithYouView(state: state) } label: {
                    HStack(spacing: 4) {
                        Text("Shared with you").scaledFont(22, weight: .bold)
                        Image(systemName: "chevron.right").scaledFont(15, weight: .semibold).foregroundStyle(Palette.muted)
                    }
                    .foregroundStyle(Palette.ink)
                }
                .textCase(nil)
            }
        }
    }

    @ViewBuilder private var links: some View {
        if state.client != nil {
            Section {
                NavigationLink {
                    FamilyView(state: state)
                } label: {
                    Label("Family & friends", systemImage: "person.2").foregroundStyle(Palette.ink)
                }
                NavigationLink {
                    SharedWithYouView(state: state)
                } label: {
                    HStack {
                        Label("Shared with you", systemImage: "rectangle.stack.badge.person.crop")
                            .foregroundStyle(Palette.ink)
                        Spacer()
                        if sharedCount > 0 {
                            Text("\(sharedCount)").foregroundStyle(Palette.muted).monospacedDigit()
                        }
                        if sharedNew {
                            Circle().fill(Palette.accent).frame(width: 8, height: 8)
                                .accessibilityLabel("New")
                        }
                    }
                }
            }
        }
    }

    // MARK: Sync

    private var scopeMessage: some View {
        Text("While this app is open, older photos are checked with the server first, so what it already has is not sent again. This is asked once.")
    }

    private var whichPhotos: String {
        guard let s = model.settings, let cutoff = s.cutoff else { return "Not chosen yet" }
        return s.scope == .everything ? "Everything" : "From \(cutoff.formatted(date: .abbreviated, time: .omitted))"
    }

    private var backgroundUpload: String {
        if model.extensionUsable { return "On" }
        return model.photoAccess == .authorized ? "Off" : "Only while open"
    }

    private var backup: some View {
        Section {
            switch model.photoAccess {
            case .authorized:
                Toggle("Sync this phone", isOn: Binding(get: { model.backgroundOn }, set: { on in
                    if on && model.asksScope { askingScope = true } else { model.setBackground(on) }
                }))
                .confirmationDialog("Which photos should be synced?", isPresented: $askingScope, titleVisibility: .visible) {
                    Button("Only photos taken from now on") { model.setBackground(true, scope: .fromNow) }
                    Button("Everything, older photos too") { model.setBackground(true, scope: .everything) }
                } message: { scopeMessage }
            case .notDetermined:
                Button("Allow access to all photos") { Task { await model.askForPhotos() } }
            default:
                Text("Background sync needs access to all photos. Change it in Settings › Privacy › Photos.")
                    .foregroundStyle(Palette.danger)
            }
            if model.settings?.cutoff == nil && model.settings != nil {
                Button {
                    if model.extensionUsable { askingScope = true } else { askingForegroundScope = true }
                } label: {
                    LabeledContent("Which photos", value: whichPhotos)
                }
                .foregroundStyle(Palette.ink)
                .confirmationDialog("Which photos should be synced?", isPresented: $askingForegroundScope, titleVisibility: .visible) {
                    Button("Only photos taken from now on") { model.chooseScope(.fromNow) }
                    Button("Everything, older photos too") { model.chooseScope(.everything) }
                } message: { scopeMessage }
            } else {
                LabeledContent("Which photos", value: whichPhotos)
            }
            LabeledContent("Background upload", value: backgroundUpload)
            NavigationLink {
                NotSentView(model: model)
            } label: {
                LabeledContent("Not sent", value: "\(model.status.waiting + model.status.failures.count)")
                    .monospacedDigit()
            }
            if model.loggedIn && model.settings?.cutoff != nil {
                Toggle("Keep screen on while syncing", isOn: $model.keepAwake)
                Button(model.paused ? "Resume sync" : "Pause sync") {
                    Task { await model.setPaused(!model.paused) }
                }
                .disabled(model.busy)
            }
        } header: {
            Text("Sync")
        }
    }

    // MARK: Library

    private var library: some View {
        Section {
            ForEach(state.libraries, id: \.slug) { info in
                Button { state.choose(info.slug) } label: {
                    HStack {
                        Text(info.name).foregroundStyle(Palette.ink)
                        Spacer()
                        if info.slug == state.slug {
                            Image(systemName: "checkmark").foregroundStyle(Palette.accent)
                        }
                    }
                }
                .accessibilityAddTraits(info.slug == state.slug ? .isSelected : [])
            }
            if let info = state.current, mayShareLibrary(level: info.level, administrator: state.administrator) {
                NavigationLink {
                    LibraryShareView(state: state, slug: info.slug)
                } label: {
                    Label("Share \(info.name)…", systemImage: "person.badge.plus").foregroundStyle(Palette.ink)
                }
            }
        } header: {
            Text("Library")
        } footer: {
            if let name = model.settings?.libraryName {
                Text("This phone syncs to \(name).")
            }
        }
    }

    // MARK: Server

    private var server: some View {
        Section {
            LabeledContent(host, value: model.settings?.login ?? "")
            if state.administrator, let client = state.client {
                NavigationLink {
                    ServerView(client: client, host: host)
                } label: {
                    Text("Server status")
                }
            }
            NavigationLink {
                DevicesView(model: model)
            } label: {
                Text("Devices")
            }
            NavigationLink {
                NewPasswordView(model: model)
            } label: {
                Text("Set a new password")
            }
            Button("Log out of this phone", role: .destructive) { askingLogOut = true }
                .foregroundStyle(Palette.danger)
                .confirmationDialog("Log out of this phone?", isPresented: $askingLogOut, titleVisibility: .visible) {
                    Button("Log out", role: .destructive) { Task { await model.logOut() } }
                }
        } header: {
            Text("Server")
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

/// Where syncing is: how many photos are left of this stretch, what is being sent now and by
/// whom, and why it may be slow.
private struct SyncProgress: View {
    let model: AppModel
    let host: String

    var body: some View {
        let total = max(model.runTotal, model.photosLeft)
        let done = model.runDone
        let left = total - done
        let uploader = ForegroundUpload.shared
        Text(left == 0 ? "Sending to \(host)" : "\(left.formatted()) photo\(left == 1 ? "" : "s") left to sync")
            .monospacedDigit().scaledFont(15, weight: .semibold).foregroundStyle(Palette.ink)
        Group {
            if total > 0 {
                ProgressView(value: Double(done), total: Double(total))
            } else {
                ProgressView()
            }
        }
        .progressViewStyle(.linear).tint(Palette.accent).frame(width: 240).padding(.top, 4)
        if total > 0 {
            Text("\(done.formatted()) of \(total.formatted()) done")
                .monospacedDigit().scaledFont(13).foregroundStyle(Palette.muted)
        }
        Text(activity(uploader))
            .monospacedDigit().scaledFont(14).foregroundStyle(Palette.muted).padding(.top, 2)
        if uploader.cooling || model.hot {
            Text("The phone is hot: sending waits until it cools down.")
                .scaledFont(14).foregroundStyle(Palette.warnInk)
        } else if model.lowPower {
            Text("Low Power Mode is on: iOS may hold uploads back.")
                .scaledFont(14).foregroundStyle(Palette.warnInk)
        }
    }

    private func activity(_ uploader: ForegroundUpload) -> String {
        let megabytes = (Double(uploader.sentBytes) / 1_000_000).formatted(.number.precision(.fractionLength(0)))
        let sent = uploader.sentBytes > 0 ? " · \(megabytes) MB sent" : ""
        if uploader.sending > 0 { return "Sending \(uploader.sending) at a time from the app\(sent)" }
        if model.foregroundActive { return "Checking photos with the server\(sent)" }
        let system = model.status.inFlight?.sending ?? 0
        if system > 0 { return "iOS is sending \(system) in the background" }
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
