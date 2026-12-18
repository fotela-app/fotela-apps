import SwiftUI

/// What the "Not sent" row of the account sheet opens: how many photos are not yet on the server
/// and when the last one reached it, the older photos still to check, and what failed.
struct NotSentView: View {
    @Bindable var model: AppModel

    var body: some View {
        let waiting = model.status.waiting
        let failed = model.status.failures.count
        List {
            Section {
                StatusCard(tone: failed > 0 ? .bad : waiting > 0 ? .busy : .ok,
                           symbol: failed > 0 ? "exclamationmark" : waiting > 0 ? "arrow.up" : "checkmark",
                           title: waiting > 0 ? "\(waiting.formatted()) not on the server yet"
                               : failed > 0 ? (failed == 1 ? "1 photo failed" : "\(failed.formatted()) photos failed")
                               : "Nothing waiting",
                           detail: model.status.lastReached.map { "Last photo reached it \($0.formatted(.relative(presentation: .named)))" }
                               ?? "No photo has reached it yet") {
                    if model.backgroundOn {
                        Button("Send what's missing") { Task { await model.sendMissing() } }
                            .buttonStyle(.wideSoft)
                            .disabled(model.busy || model.paused)
                        if let result = model.sendResult {
                            Text(result).scaledFont(14).foregroundStyle(Palette.muted)
                        }
                    }
                    if let problem = model.problem {
                        Text(problem).scaledFont(14).foregroundStyle(Palette.danger)
                    }
                }
            }
            if let left = model.backlogLeft, left > 0 {
                Section {
                    LabeledContent {
                        Text(left.formatted()).monospacedDigit()
                    } label: {
                        RowLabel(title: "Older photos to check", symbol: "clock.arrow.circlepath",
                                 hint: "Checked while the app is open")
                    }
                }
            }
            if failed > 0 {
                Section("What failed") {
                    ForEach(Array(model.status.failures.enumerated()), id: \.offset) { _, e in
                        Label {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(e.name ?? e.asset ?? "?").foregroundStyle(Palette.ink)
                                Text([e.outcome, e.detail].compactMap { $0 }.joined(separator: " · "))
                                    .scaledFont(13).foregroundStyle(Palette.muted)
                            }
                        } icon: {
                            Image(systemName: "exclamationmark.triangle").foregroundStyle(Palette.danger)
                        }
                    }
                }
            }
        }
        .listSectionSpacing(.compact)
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle("Not sent")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await model.check() }
        .onAppear { model.refresh() }
    }
}
