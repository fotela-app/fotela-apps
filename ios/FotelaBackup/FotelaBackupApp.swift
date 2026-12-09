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
                        SearchView(state: state)
                    } else {
                        SetUpSyncPrompt(title: "Search", symbol: "magnifyingglass",
                                        text: "Search looks through the tags, albums and months on your fotela server. Set up sync to use it.") {
                            model.setupOpen = true
                        }
                    }
                }
            }
            .sheet(isPresented: $model.setupOpen) { SyncSetupSheet(model: model) }
            .tint(Palette.accent)
            #if DEBUG
            .task { await model.debugLogIn() }
            .onAppear { if let open = ProcessInfo.processInfo.environment["FOTELA_DEBUG_TAB"] { tab = open } }
            #endif
            .task(id: model.settings) { await state.load(settings: model.settings) }
        }
        // Not on `.inactive` (Control Centre, a call's banner): sending stops only once the app
        // is in the background.
        .onChange(of: phase, initial: true) { _, now in
            switch now {
            case .active: model.setActive(true)
            case .background: model.setActive(false)
            default: break
            }
        }
    }
}
