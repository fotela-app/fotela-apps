import SwiftUI

/// What the review is doing while a list has nothing to ask: still checking, with a mark that
/// turns (still where the system asks for less motion), or finished, with a tick; then the first
/// other list that has questions left.
struct ReviewStatusView: View {
    let status: ReviewStatus
    let elsewhere: QuestionsElsewhere?
    let canUndo: Bool
    let goTo: (ReviewTab) -> Void
    let undo: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var checking: Bool { if case .finished = status { false } else { true } }

    var body: some View {
        VStack(spacing: 12) {
            mark
            words
            if let elsewhere {
                Button("Go to \(FaceWords.list(elsewhere.tab)) (\(elsewhere.count.formatted()))") { goTo(elsewhere.tab) }
                    .buttonStyle(.wideSoft)
                    .padding(.top, 8)
                    .accessibilityLabel("Go to \(FaceWords.list(elsewhere.tab)), \(FaceWords.questions(elsewhere.count))")
            }
            if canUndo {
                Button("Undo", action: undo).buttonStyle(.widePlain)
            }
        }
        .frame(maxWidth: .infinity)
        .multilineTextAlignment(.center)
        .padding(.horizontal, 32).padding(.top, 48)
        .accessibilityElement(children: .contain)
    }

    @ViewBuilder private var mark: some View {
        if checking {
            if reduceMotion {
                Image(systemName: "arrow.trianglehead.2.clockwise")
                    .font(.system(size: 26)).foregroundStyle(Palette.accent) // fixed: drawn inside the 56-pt frame
                    .frame(width: 56, height: 56)
                    .accessibilityHidden(true)
            } else {
                ProgressView().controlSize(.large).tint(Palette.accent)
                    .frame(width: 56, height: 56)
                    .accessibilityHidden(true)
            }
        } else {
            Image(systemName: "checkmark")
                .font(.system(size: 24, weight: .semibold)).foregroundStyle(Palette.tintInk) // fixed: drawn inside the 56-pt circle
                .frame(width: 56, height: 56).background(Palette.tint, in: Circle())
                .accessibilityHidden(true)
        }
    }

    @ViewBuilder private var words: some View {
        switch status {
        case .finding(let done, let total):
            Text(FindingLine.words(FaceProgress(done: done, total: total, running: true)))
                .monospacedDigit().scaledFont(19, weight: .semibold).foregroundStyle(Palette.ink)
            Text("More questions appear as faces are found.")
                .scaledFont(15).foregroundStyle(Palette.muted)
        case .updating:
            Text("Updating the questions…")
                .scaledFont(19, weight: .semibold).foregroundStyle(Palette.ink)
        case .finished(let checked):
            Text("No more questions here.")
                .scaledFont(19, weight: .semibold).foregroundStyle(Palette.ink)
            if let checked {
                Text(checked == 1 ? "The 1 photo is checked." : "All \(checked.formatted()) photos checked.")
                    .monospacedDigit().scaledFont(15).foregroundStyle(Palette.muted)
            }
        }
    }
}
