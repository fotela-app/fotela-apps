import Photos
import SwiftUI

/// The phone's own photos, newest first, whether or not a server is set up; once one is, the menu
/// under the title also offers its libraries, read online, with selecting. The avatar at the top
/// right sets up sync, or opens the account and sync once it is set up.
struct PhotosTab: View {
    let model: AppModel
    let state: LibraryState
    @State private var phone = PhoneLibrary()
    @State private var accountOpen = false
    @State private var selection = Selection()
    @State private var topDay: [String] = []

    private var total: UInt64 { (state.current?.dated ?? 0) + (state.current?.undated ?? 0) }
    /// The phone's photos rather than a library on the server.
    private var showsPhone: Bool { !model.loggedIn || state.onPhone }

    /// The library sync sends to, where the phone's photos have their copies, whatever library is
    /// viewed. Nil while sync is not set up or the libraries are not read.
    private var syncedLibrary: LibraryState? {
        guard model.loggedIn, let slug = model.settings?.slug, state.libraries.contains(where: { $0.slug == slug }) else { return nil }
        return state.viewing(slug)
    }

    var body: some View {
        NavigationStack {
            content
                .background(Palette.bg)
                .navigationTitle("Photos")
                // The large title shares its row with the avatar and Select.
                .toolbarTitleDisplayMode(selection.on ? .inline : .inlineLarge)
                .toolbar { toolbar }
        }
        .toolbar(selection.on ? .hidden : .automatic, for: .tabBar)
        .sheet(isPresented: $accountOpen) { AccountSheet(model: model, state: state) }
        // An opened link's own sheet comes only once this one is closed.
        .onChange(of: model.opened?.id) { _, opened in if opened != nil { accountOpen = false } }
        #if DEBUG
        .onAppear {
            let environment = ProcessInfo.processInfo.environment
            if environment["FOTELA_DEBUG_ACCOUNT"] != nil { accountOpen = true }
            if environment["FOTELA_DEBUG_SETUP"] != nil { model.setupOpen = true }
        }
        #endif
        .onChange(of: state.slug) { selection.end() }
        .onChange(of: showsPhone) { selection.end() }
        .task(id: model.photoAccess) { phone.start() }
        // A mark goes as soon as its photo reaches the server, not at the next half-minute read.
        .onChange(of: ForegroundUpload.shared.photosDone) { model.refreshIfIdle() }
    }

    @ToolbarContentBuilder private var toolbar: some ToolbarContent {
        if selection.on {
            ToolbarItem(placement: .topBarLeading) { Button("Cancel") { selection.end() } }
            ToolbarItem(placement: .principal) {
                Text(selection.count == 0 ? "Select items" : "\(selection.count.formatted()) selected")
                    .scaledFont(17, weight: .semibold)
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button("Select day") { selection.add(topDay) }.disabled(topDay.isEmpty)
            }
        } else {
            // The avatar, then Select at the right, each in a glass shape of its own.
            ToolbarItem(placement: .topBarTrailing) {
                Button { if model.loggedIn { accountOpen = true } else { model.setupOpen = true } } label: { avatar }
                    .accessibilityLabel(avatarLabel)
            }
            // The ring is the avatar's own shape: no glass behind it.
            .sharedBackgroundVisibility(.hidden)
            if !showsPhone && total > 0 {
                ToolbarSpacer(.fixed, placement: .topBarTrailing)
                ToolbarItem(placement: .topBarTrailing) { Button("Select") { selection.start() } }
            }
        }
    }

    /// Something about sync needs the person: the server refuses this phone, or does not answer.
    private var syncTrouble: Color? {
        if model.needsLogin { return Palette.danger }
        if model.status.unreachable != nil { return .orange }
        return nil
    }

    private var avatarLabel: String {
        if !model.loggedIn { return "Set up sync" }
        if model.needsLogin { return "Account and sync: sync has stopped" }
        if model.status.unreachable != nil { return "Account and sync: the server is not answering" }
        return "Account and sync"
    }

    @ViewBuilder private var avatar: some View {
        if model.loggedIn {
            // A ring around the avatar, a gap between: its colour says how sync is.
            Avatar(name: state.accountName ?? model.settings?.login ?? "?", size: 34)
                .padding(5)
                .overlay(Circle().strokeBorder(syncTrouble ?? Palette.accent, lineWidth: 2))
                .overlay(alignment: .topTrailing) {
                    if let trouble = syncTrouble {
                        Circle().fill(trouble).frame(width: 14, height: 14)
                            .overlay(Circle().strokeBorder(Palette.bg, lineWidth: 2))
                            .offset(x: 4, y: -4)
                    }
                }
        } else {
            Image(systemName: "person.crop.circle")
                .font(.system(size: 28))  // fixed: an icon inside a fixed 32-pt frame
                .foregroundStyle(Palette.accent)
                .frame(width: 32, height: 32)
        }
    }

    @ViewBuilder private var content: some View {
        if showsPhone { phoneContent } else { libraryContent }
    }

    // MARK: The phone's photos

    @ViewBuilder private var phoneContent: some View {
        switch model.photoAccess {
        case .notDetermined:
            notice {
                symbol("photo.on.rectangle")
                Text("Your photos, here").scaledFont(20, weight: .bold).foregroundStyle(Palette.ink)
                Text("fotela shows the photos and videos on this phone. They are copied only to a fotela server you set up, and only once you do.")
                    .scaledFont(15).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
                Button("Show my photos") { Task { await model.askForPhotos() } }
                    .buttonStyle(.wideFill).padding(.horizontal, 24).padding(.top, 8)
            }
        case .denied, .restricted:
            notice {
                symbol("photo.badge.exclamationmark")
                Text("fotela cannot see your photos").scaledFont(20, weight: .bold).foregroundStyle(Palette.ink)
                Text("Allow fotela to see your photos in Settings, then come back.")
                    .scaledFont(15).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
                Button("Open Settings") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                }
                .buttonStyle(.wideSoft).padding(.horizontal, 24).padding(.top, 8)
            }
        default:
            if !phone.loaded {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if phone.items.isEmpty {
                ScrollView {
                    sourceLine
                    notice {
                        symbol("photo")
                        Text("No photos on this phone").scaledFont(20, weight: .bold).foregroundStyle(Palette.ink)
                        Text(model.photoAccess == .limited
                             ? "fotela sees only the photos you chose for it. Allow more in Settings."
                             : "Photos you take appear here.")
                            .scaledFont(15).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
                    }
                    .padding(.top, 60)
                }
                .refreshable { phone.reload() }
            } else {
                PhoneTimelineView(library: phone, marks: SyncMarks(settings: model.settings, onServer: model.onServer),
                                  synced: syncedLibrary, links: model.serverAssets) { sourceLine }
            }
        }
    }

    private func symbol(_ name: String) -> some View {
        Image(systemName: name).font(.system(size: 26)).foregroundStyle(Palette.tintInk)  // fixed: an icon inside a fixed 64-pt circle
            .frame(width: 64, height: 64).background(Palette.tint, in: Circle())
            .accessibilityHidden(true)
    }

    // MARK: A library on the server

    @ViewBuilder private var libraryContent: some View {
        if let problem = state.problem {
            notice {
                Text(problem).scaledFont(15).foregroundStyle(Palette.danger).multilineTextAlignment(.center)
                Button("Try again") { Task { await state.load(settings: model.settings) } }.buttonStyle(.wideSoft)
            }
        } else if !state.loadedOnce {
            ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let slug = state.slug, let client = state.client, let thumbnails = state.thumbnails {
            if total == 0 {
                ScrollView {
                    sourceLine
                    empty
                }
                .refreshable { await state.refresh() }
            } else {
                // A new device id (after logging in again) means a new token: the timeline starts again with it.
                TimelineView(slug: slug, client: client, thumbnails: thumbnails, state: state,
                             selection: selection, topDay: $topDay) { sourceLine }
                    .id([slug, model.settings?.deviceID ?? ""])
            }
        } else {
            notice { Text("This account has no library to show.").scaledFont(15).foregroundStyle(Palette.muted) }
        }
    }

    private func notice<C: View>(@ViewBuilder _ body: () -> C) -> some View {
        VStack(spacing: 12, content: body).padding(24).frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    /// "On this phone · <N items>" or "<library> · <N items>"; once a server is set up, a menu of
    /// this phone and the server's libraries.
    @ViewBuilder private var sourceLine: some View {
        let text = showsPhone
            ? "On this phone · \(DayHeading.items(phone.items.count))"
            : "\(state.current?.name ?? "") · \(DayHeading.items(Int(total)))"
        Group {
            if model.loggedIn && !state.libraries.isEmpty {
                Menu {
                    Button { state.showOnPhone(true) } label: {
                        if showsPhone { Label("This phone", systemImage: "checkmark") } else { Text("This phone") }
                    }
                    Section("On \(model.settings?.server.host() ?? "the server")") {
                        ForEach(state.libraries, id: \.slug) { l in
                            Button {
                                state.choose(l.slug)
                                state.showOnPhone(false)
                            } label: {
                                if !showsPhone && l.slug == state.slug { Label(l.name, systemImage: "checkmark") } else { Text(l.name) }
                            }
                        }
                    }
                } label: {
                    HStack(spacing: 4) {
                        Text(text)
                        Image(systemName: "chevron.down").scaledFont(12, weight: .semibold)
                    }
                }
            } else {
                Text(text)
            }
        }
        .scaledFont(15)
        .foregroundStyle(Palette.muted)
        .padding(.horizontal, 16)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var empty: some View {
        VStack(spacing: 12) {
            Image(systemName: "photo").font(.system(size: 26)).foregroundStyle(Palette.tintInk)  // fixed: an icon inside a fixed 64-pt circle
                .frame(width: 64, height: 64).background(Palette.tint, in: Circle())
            Text("No photos yet").scaledFont(20, weight: .bold).foregroundStyle(Palette.ink)
            Text("Photos from this phone appear here as they sync. Photos added on the web page or from a watched folder appear too.")
                .scaledFont(15).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
            Button("Sync settings") { accountOpen = true }.buttonStyle(.wideSoft).padding(.horizontal, 24).padding(.top, 8)
        }
        .padding(.horizontal, 32).padding(.top, 80)
        .frame(maxWidth: .infinity)
    }
}
