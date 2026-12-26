import SwiftUI

/// Setting up sync, opened from the avatar or a tab's "Set up sync" while no server is set up: log
/// in, then choose which photos. The app works without it; it is only for sync and the server's
/// library.
struct SyncSetupSheet: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var scan = CodeScan()

    var body: some View {
        NavigationStack {
            Group {
                if model.loggedIn {
                    // Not now, or a swipe down, leaves sync off; it is switched on later in the account sheet.
                    SetupView(model: model) { dismiss() }
                } else {
                    LoginView(model: model, scan: scan)
                        .toolbar {
                            ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                        }
                }
            }
        }
        // Logged in, this sheet goes on to its next screen by itself.
        .scans(scan, model: model) {}
        .onAppear { model.problem = nil }
        .sheet(item: $model.openedInSetup) { OpenedLinkSheet(model: model, opened: $0) }
    }
}

/// What a tab that shows the server's library says while no server is set up.
struct SetUpSyncPrompt: View {
    let title: String
    let symbol: String
    let text: String
    let open: () -> Void

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                Image(systemName: symbol).font(.system(size: 26)).foregroundStyle(Palette.tintInk)  // fixed: an icon inside a fixed 64-pt circle
                    .frame(width: 64, height: 64).background(Palette.tint, in: Circle())
                    .accessibilityHidden(true)
                Text(text)
                    .scaledFont(15).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
                Button("Set up sync", action: open).buttonStyle(.wideSoft).padding(.horizontal, 24).padding(.top, 8)
            }
            .padding(.horizontal, 32)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Palette.bg)
            .navigationTitle(title)
        }
    }
}
