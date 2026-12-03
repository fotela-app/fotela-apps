import SwiftUI

/// What the "Not sent" row of the account sheet opens: how many photos are not yet on the server,
/// the older photos still to check, and what failed.
struct NotSentView: View {
    @Bindable var model: AppModel

    var body: some View {
        List {
            Section {
                LabeledContent("Photos not yet on the server", value: "\(model.status.waiting)")
                if model.backgroundOn {
                    Button(model.status.waiting > 0 ? "Send what's missing (\(model.status.waiting))" : "Send what's missing") {
                        Task { await model.sendMissing() }
                    }
                    .disabled(model.busy)
                    if let result = model.sendResult {
                        Text(result).font(.caption).foregroundStyle(Palette.muted)
                    }
                }
                LabeledContent("Last photo reached the server") {
                    Text(model.status.lastReached.map { $0.formatted(.relative(presentation: .named)) } ?? "not yet")
                }
                if let left = model.backlogLeft, left > 0 || model.backlogRunning {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(model.backlogRunning
                             ? "Checking older photos with the server: \(left) left"
                             : "\(left) older photo\(left == 1 ? "" : "s") still to check. This goes on while the app is open.")
                        if let why = model.backlogProblem { Text(why).font(.caption).foregroundStyle(Palette.danger) }
                    }
                }
                if let problem = model.problem { Text(problem).foregroundStyle(Palette.danger) }
            }
            if !model.status.failures.isEmpty {
                Section("What failed") {
                    ForEach(Array(model.status.failures.enumerated()), id: \.offset) { _, e in
                        VStack(alignment: .leading) {
                            Text(e.name ?? e.asset ?? "?").font(.body)
                            Text([e.outcome, e.detail].compactMap { $0 }.joined(separator: " · "))
                                .font(.caption).foregroundStyle(Palette.muted)
                        }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle("Not sent")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { model.refresh(); await model.check() }
        .onAppear { model.refresh() }
    }
}
