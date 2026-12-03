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
    /// "Not now" on the setup screen: not shown again until the next login.
    @AppStorage("setup.notNow") private var setupNotNow = false

    var body: some Scene {
        WindowGroup {
            Group {
                if !model.loggedIn {
                    LoginView(model: model)
                } else if model.asksScope && !setupNotNow {
                    SetupView(model: model) { if model.asksScope { setupNotNow = true } }
                } else {
                    TabView {
                        Tab("Photos", systemImage: "photo.on.rectangle") {
                            PhotosTab(model: model, state: state)
                        }
                        Tab("Albums", systemImage: "rectangle.stack") {
                            AlbumsTab(state: state)
                        }
                        Tab(role: .search) {
                            SearchView(state: state)
                        }
                    }
                }
            }
            .tint(Palette.accent)
            .task(id: model.settings) {
                if model.settings == nil { setupNotNow = false }
                await state.load(settings: model.settings)
            }
        }
        .onChange(of: phase, initial: true) { _, now in model.setActive(now == .active) }
    }
}
