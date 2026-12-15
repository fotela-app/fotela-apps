import SwiftUI

/// What became of the answers sent: nothing while they go through, how many are not saved and a way
/// to send them again when sending stopped, and the server's sentence for an answer it refused.
struct UnsavedBanner: View {
    let outbox: FaceOutbox
    @Environment(\.dynamicTypeSize) private var textSize

    /// At the larger text sizes the button goes under the words; at the default it sits beside them.
    private var stacked: Bool { textSize >= .xxxLarge }

    var body: some View {
        if let stopped = outbox.stopped {
            banner {
                VStack(alignment: .leading, spacing: 2) {
                    Text(outbox.waiting == 1 ? "1 answer is not saved yet." : "\(outbox.waiting.formatted()) answers are not saved yet.")
                        .scaledFont(15, weight: .semibold)
                    Text(stopped).scaledFont(13)
                }
                if !stacked { Spacer(minLength: 8) }
                if !outbox.loggedOut {
                    Button { outbox.tryAgain() } label: {
                        Text("Try again")
                            .scaledFont(15, weight: .semibold)
                            .foregroundStyle(Palette.tintInk)
                            .padding(.horizontal, 12).frame(minHeight: 44)
                            .background(Palette.surface, in: Capsule())
                            .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
        } else if let refused = outbox.refused {
            banner {
                VStack(alignment: .leading, spacing: 2) {
                    Text("An answer was refused:").scaledFont(15, weight: .semibold)
                    Text(refused).scaledFont(13)
                }
                if !stacked { Spacer(minLength: 0) }
            }
        }
    }

    private func banner<C: View>(@ViewBuilder _ content: () -> C) -> some View {
        Group {
            if stacked {
                VStack(alignment: .leading, spacing: 8, content: content)
            } else {
                HStack(alignment: .center, spacing: 8, content: content)
            }
        }
        .foregroundStyle(Palette.warnInk)
        .multilineTextAlignment(.leading)
        .padding(.horizontal, 14).padding(.vertical, 8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.warn, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityElement(children: .contain)
    }
}
