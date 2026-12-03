import SwiftUI

/// Shown once after logging in: which photos to back up. PLACEHOLDER: brief 12 builds it.
struct SetupView: View {
    @Bindable var model: AppModel
    /// Called after "Start backup" or "Not now".
    let onDone: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            Button("Start backup") { model.setBackground(true, scope: .everything); onDone() }
            Button("Not now") { onDone() }
        }
    }
}
