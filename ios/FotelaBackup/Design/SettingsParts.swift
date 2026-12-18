import SwiftUI

/// How something stands, as the web page's Settings say it: fine, worth a look, wrong, at work, or
/// neither. It picks a status card's badge colours.
enum Tone {
    case ok, attention, bad, busy, neutral

    var fill: Color {
        switch self {
        case .ok, .busy: Palette.tint
        case .attention: Palette.warn
        case .bad: Palette.danger
        case .neutral: Palette.field
        }
    }

    var ink: Color {
        switch self {
        case .ok, .busy: Palette.tintInk
        case .attention: Palette.warnInk
        case .bad: Palette.surface
        case .neutral: Palette.muted
        }
    }
}

/// Where a part of the settings stands, first: a badge in its tone, a line that names the state, a
/// line more, then whatever the state needs below (a bar, a button). Put it alone in a section.
struct StatusCard<Content: View>: View {
    let tone: Tone
    let symbol: String
    let title: String
    var detail: String? = nil
    @ViewBuilder var content: Content
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        // At the accessibility sizes the badge goes above the words, which then have the width.
        let layout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10)) : AnyLayout(HStackLayout(spacing: 14))
        VStack(alignment: .leading, spacing: 14) {
            layout {
                Image(systemName: symbol)
                    .font(.system(size: 19, weight: .semibold)) // fixed: a glyph in a circle of a set size
                    .foregroundStyle(tone.ink)
                    .frame(width: 44, height: 44)
                    .background(tone.fill, in: Circle())
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).scaledFont(17, weight: .semibold).foregroundStyle(Palette.ink)
                    if let detail {
                        Text(detail).scaledFont(15).foregroundStyle(Palette.muted)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .accessibilityElement(children: .combine)
            content
        }
        .padding(.vertical, 6)
    }
}

extension StatusCard where Content == EmptyView {
    init(tone: Tone, symbol: String, title: String, detail: String? = nil) {
        self.init(tone: tone, symbol: symbol, title: title, detail: detail) { EmptyView() }
    }
}

/// A settings row's label: a symbol, what the row is, and a short line beneath when one is needed.
/// The row's value or control goes beside it (`LabeledContent`, `Toggle`, `Picker`).
///
/// Drawn as its own row of symbol and words rather than a `Label`: at the accessibility sizes a
/// list's `Label` puts the symbol inline with the first line and wraps the rest beneath it, which
/// breaks the hint away from its title.
struct RowLabel: View {
    let title: String
    let symbol: String
    var hint: String? = nil
    var hintTone: Color = Palette.muted

    /// The symbols' column, grown with the text so the words stay in line.
    @ScaledMetric(relativeTo: .body) private var column: CGFloat = 28

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Image(systemName: symbol)
                .foregroundStyle(Palette.muted)
                .frame(width: column)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).foregroundStyle(Palette.ink)
                if let hint {
                    Text(hint).scaledFont(13).foregroundStyle(hintTone)
                }
            }
            // The line between rows starts under the words, as with a Label.
            .alignmentGuide(.listRowSeparatorLeading) { $0[.leading] }
        }
    }
}
