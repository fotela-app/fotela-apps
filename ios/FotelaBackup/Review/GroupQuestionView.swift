import SwiftUI

/// "Who is this?": the faces of one person nobody has named, each ticked until it is unticked, and
/// a name field offering the people of the library and a new person.
struct GroupQuestionView: View {
    let faces: [Face]
    /// How many faces the group has, of which `faces` are shown.
    let size: UInt64
    let people: [NamedPerson]
    let thumbnails: Thumbnails?
    let unticked: Set<String>
    @Binding var name: String
    let toggle: (String) -> Void
    let pick: (PersonPick) -> Void

    @State private var width: CGFloat = 0

    /// Four across, as the design has them.
    private static let across = 4

    private var faceSize: CGFloat { max(56, min(92, (width - CGFloat(Self.across - 1) * 12) / CGFloat(Self.across))) }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(FaceWords.whoIsThis)
                    .font(.system(size: 28, weight: .bold)).foregroundStyle(Palette.ink)
                Text(shownLine)
                    .font(.system(size: 14)).foregroundStyle(Palette.muted).monospacedDigit()
            }
            grid
            Text("Untick any face that is not the same person.")
                .font(.system(size: 13)).foregroundStyle(Palette.muted)
            PersonPickerField(people: people, thumbnails: thumbnails, text: $name, onPick: pick)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .readWidth($width)
    }

    private var shownLine: String {
        size > UInt64(faces.count)
            ? "\(faces.count.formatted()) of \(size.formatted()) faces shown: naming them names these."
            : FaceWords.faces(faces.count)
    }

    private var grid: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: Self.across), spacing: 12) {
            ForEach(Array(faces.enumerated()), id: \.element) { index, one in
                TickableFace(face: one, thumbnails: thumbnails, size: faceSize, corner: 16,
                             ticked: !unticked.contains(faceKey(face: one)),
                             label: "Face \(index + 1)") {
                    toggle(faceKey(face: one))
                }
            }
        }
    }
}
