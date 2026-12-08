import SwiftUI

/// "Is this {name}?": the person's small face beside the question, the face asked about large, the way
/// to its photo, and the faces near-identical to it, ticked, which the answer answers too.
struct SuggestionQuestionView: View {
    let name: String
    let face: Face
    let alike: [Face]
    let person: NamedPerson?
    let thumbnails: Thumbnails?
    /// The faces of this question that are not the same person.
    let unticked: Set<String>
    let toggle: (String) -> Void
    let openPhoto: () -> Void

    var body: some View {
        VStack(spacing: 14) {
            HStack(spacing: 10) {
                FaceCrop(face: person?.cover, thumbnails: thumbnails, size: 36)
                Text(FaceWords.isThis(name))
                    .font(.system(size: 28, weight: .bold)).foregroundStyle(Palette.ink)
                    .lineLimit(2).minimumScaleFactor(0.7)
            }
            .accessibilityElement(children: .combine)
            FaceCrop(face: face, thumbnails: thumbnails, size: 232, corner: 32,
                     label: "The face asked about")
            Button(action: openPhoto) {
                Text("Open photo")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Palette.accent)
                    .padding(.horizontal, 16).frame(minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if !alike.isEmpty { alikeFaces }
        }
        .frame(maxWidth: .infinity)
        .multilineTextAlignment(.center)
    }

    /// At most five to a row: a question lists at most eight faces alike.
    private static let perRow = 5

    private var alikeFaces: some View {
        VStack(spacing: 10) {
            Text(alike.count == 1 ? "And 1 more like it." : "And \(alike.count.formatted()) more like it.")
                .font(.system(size: 15, weight: .semibold)).foregroundStyle(Palette.ink)
            VStack(spacing: 10) {
                ForEach(Array(stride(from: 0, to: alike.count, by: Self.perRow)), id: \.self) { start in
                    HStack(spacing: 14) {
                        ForEach(start..<min(start + Self.perRow, alike.count), id: \.self) { index in
                            let one = alike[index]
                            TickableFace(face: one, thumbnails: thumbnails, size: 56, corner: 14,
                                         ticked: !unticked.contains(faceKey(face: one)),
                                         label: "Face \(index + 1)") {
                                toggle(faceKey(face: one))
                            }
                        }
                    }
                }
            }
            Text("Your answer goes for each one ticked.")
                .font(.system(size: 13)).foregroundStyle(Palette.muted)
        }
    }
}
