/// The month label on the right edge: follows the timeline while it scrolls, and drags to a month.
import SwiftUI

struct MonthScrubber: View {
    /// Newest first, as "YYYY-MM".
    let months: [String]
    /// The month at the top of the screen.
    let current: String?
    /// True while the timeline scrolls and for a moment after.
    let visible: Bool
    let onPick: (String) -> Void

    @State private var dragged: Int?
    private let height: CGFloat = 36

    var body: some View {
        GeometryReader { geo in
            let track = max(geo.size.height - height, 1)
            let index = dragged ?? current.flatMap { months.firstIndex(of: $0) }
            if let index, months.indices.contains(index) {
                let fraction = months.count > 1 ? CGFloat(index) / CGFloat(months.count - 1) : 0
                Text(Dates.monthShort(months[index]))
                    .font(.system(size: 14, weight: .semibold))  // fixed: the scrubber's track
                    .foregroundStyle(Palette.ink)
                    .padding(.horizontal, 12)
                    .frame(height: height)
                    .glassEffect(.regular, in: Capsule())
                    .opacity(visible || dragged != nil ? 1 : 0)
                    .animation(.easeOut(duration: 0.25), value: visible)
                    .allowsHitTesting(visible || dragged != nil)
                    .gesture(
                        DragGesture(minimumDistance: 0, coordinateSpace: .named("scrubber"))
                            .onChanged { drag in
                                let at = min(max((drag.location.y - height / 2) / track, 0), 1)
                                let picked = Int((at * CGFloat(months.count - 1)).rounded())
                                if picked != dragged {
                                    dragged = picked
                                    onPick(months[picked])
                                }
                            }
                            .onEnded { _ in dragged = nil }
                    )
                    .accessibilityLabel("Month")
                    .accessibilityValue(Dates.monthShort(months[index]))
                    // Its right edge 6 pt in from the screen's, all of it on screen.
                    .frame(maxWidth: .infinity, alignment: .trailing)
                    .padding(.trailing, 6)
                    .offset(y: fraction * track)
            }
        }
        .coordinateSpace(.named("scrubber"))
    }
}
