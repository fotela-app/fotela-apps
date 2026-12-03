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
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            if model.loggedIn {
                TabView {
                    Tab("Photos", systemImage: "photo.on.rectangle") {
                        PhotosTab(model: model)
                    }
                    Tab("Backup", systemImage: "arrow.up.circle") {
                        NavigationStack { StatusView(model: model) }
                    }
                }
            } else {
                NavigationStack { LoginView(model: model) }
            }
        }
        .onChange(of: phase, initial: true) { _, now in model.setActive(now == .active) }
    }
}
