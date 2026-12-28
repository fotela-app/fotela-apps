import SwiftUI
import UIKit

/// Hands the background session's completion handler to the uploader.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        ForegroundUpload.shared.reconnect()
        return true
    }

    func application(_ application: UIApplication, handleEventsForBackgroundURLSession identifier: String,
                     completionHandler: @escaping () -> Void) {
        guard identifier == ForegroundUpload.identifier else { return completionHandler() }
        ForegroundUpload.shared.handleEvents(completionHandler: completionHandler)
    }
}

@main
struct FotelaBackupApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @State private var model = AppModel()
    @State private var state = LibraryState()
    @Environment(\.scenePhase) private var phase
    @State private var tab = "photos"
    @State private var askingWho = false
    /// The app was in the background since the library was last read.
    @State private var wasAway = false
    @State private var query = ""
    /// The tab chosen before Search, where its close button goes back to.
    @State private var beforeSearch = "photos"

    var body: some Scene {
        WindowGroup {
            // The phone's photos show from the first launch; a server is set up only for sync,
            // from the avatar or a tab's "Set up sync".
            TabView(selection: $tab) {
                Tab("Photos", systemImage: "photo.on.rectangle", value: "photos") {
                    PhotosTab(model: model, state: state)
                }
                Tab("Albums", systemImage: "rectangle.stack", value: "albums") {
                    if model.loggedIn {
                        AlbumsTab(state: state)
                    } else {
                        SetUpSyncPrompt(title: "Albums", symbol: "rectangle.stack",
                                        text: "Albums, people, favourites and the trash are kept on your fotela server. Set up sync to see them here.") {
                            model.setupOpen = true
                        }
                    }
                }
                Tab(value: "search", role: .search) {
                    if model.loggedIn {
                        SearchView(state: state, query: $query) { tab = beforeSearch }
                    } else {
                        SetUpSyncPrompt(title: "Search", symbol: "magnifyingglass",
                                        text: "Search finds the photos on your fotela server by what is in them, and its tags, albums and months. Set up sync to use it.") {
                            model.setupOpen = true
                        }
                    }
                }
            }
            .sheet(isPresented: $model.setupOpen) { SyncSetupSheet(model: model) }
            // The Camera opens `fotela://sign-in#…` from a browser's QR code and `fotela://phone#…`
            // from "Add a phone".
            .onOpenURL { model.open($0) }
            .sheet(item: $model.opened) { OpenedLinkSheet(model: model, opened: $0) }
            .sheet(isPresented: $askingWho) {
                IsThisYouView(state: state, onDone: {
                    askingWho = false
                    state.changed()
                })
                .presentationDetents([.large])
            }
            .task(id: state.generation) { await askWhoYouAre() }
            .tint(Palette.accent)
            .onChange(of: tab) { old, new in if new == "search" && old != "search" { beforeSearch = old } }
            #if DEBUG
            .task { await model.debugLogIn() }
            .onAppear {
                let environment = ProcessInfo.processInfo.environment
                if let open = environment["FOTELA_DEBUG_TAB"] { tab = open }
                // `FOTELA_DEBUG_SEARCH`: words already typed in Search.
                if let words = environment["FOTELA_DEBUG_SEARCH"] { query = words }
            }
            // `FOTELA_DEBUG_SIGN_IN`: a sign-in link to open as the Camera would, once logged in.
            .task(id: model.loggedIn) {
                guard model.loggedIn, model.opened == nil,
                      let text = ProcessInfo.processInfo.environment["FOTELA_DEBUG_SIGN_IN"], let url = URL(string: text) else { return }
                model.open(url)
            }
            #endif
            .task(id: model.settings) { await state.load(settings: model.settings) }
            .task { await showArrivals() }
        }
        // Not on `.inactive` (Control Centre, a call's banner): sending stops only once the app
        // is in the background.
        .onChange(of: phase, initial: true) { _, now in
            switch now {
            case .active:
                model.setActive(true)
                // What reached the server while the app was away, from this phone or elsewhere.
                if wasAway { Task { await state.refresh() } }
                wasAway = false
            case .background:
                wasAway = true
                model.setActive(false)
            default: break
            }
        }
    }

    /// Reads the library again when photos this phone sent have arrived there (`look_at_arrivals`).
    @MainActor private func showArrivals() async {
        let uploads = ForegroundUpload.shared
        var seen = Arrivals(read: nil, sinceMs: nil, underWay: false)
        while !Task.isCancelled {
            let look = lookAtArrivals(seen: seen, arrived: UInt64(uploads.photosDone), sending: uploads.running || uploads.sending > 0,
                                      nowMs: Int64(ProcessInfo.processInfo.systemUptime * 1000))
            seen = look.seen
            if look.readNow, model.loggedIn { await state.refresh() }
            try? await Task.sleep(for: .seconds(5))
        }
    }
}

extension FotelaBackupApp {
    /// After the first login on this phone: asks once which face is the person's own, when there
    /// are named faces and none is linked to the account.
    private func askWhoYouAre() async {
        guard model.asksWhoYouAre, let client = state.client, !state.libraries.isEmpty else { return }
        // The flag is cleared only once the reads have run to the end: a newer generation cancels
        // this task, and the next one must still ask.
        let family: Family
        do { family = try await client.family() } catch {
            if !Task.isCancelled { model.asksWhoYouAre = false }
            return
        }
        var people: [NamedPerson] = []
        for info in state.libraries where ["writer", "owner"].contains(info.level) {
            if let found = try? await client.namedPeople(slug: info.slug) { people += found }
        }
        if Task.isCancelled { return }
        model.asksWhoYouAre = false
        if asksWhoYouAre(me: family.me, people: people) { askingWho = true }
    }
}
