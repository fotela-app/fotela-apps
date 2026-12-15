import SwiftUI

/// "To look at": answers given before the face model changed that match no face it finds now. Each
/// one opens its photo, so the face can be named again, and can then be let go of.
struct UnmatchedListView: View {
    let entries: [UnmatchedQuestion]
    let people: [NamedPerson]
    let thumbnails: Thumbnails?
    let openPhoto: (String) -> Void
    let forget: (UnmatchedQuestion) -> Void

    var body: some View {
        if entries.isEmpty {
            Text("Nothing to look at.")
                .scaledFont(15).foregroundStyle(Palette.muted)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            VStack(alignment: .leading, spacing: 12) {
                Text("These answers were given before the face model changed, and match no face it finds. Open the photo to name the face again, then forget the old answer.")
                    .scaledFont(14).foregroundStyle(Palette.muted)
                ForEach(entries, id: \.key) { entry in row(entry) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func row(_ entry: UnmatchedQuestion) -> some View {
        let name = people.first { $0.personId == entry.personId }?.name ?? FaceWords.removedPerson
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                FaceCrop(face: entry.face, thumbnails: thumbnails, size: 56, corner: 12)
                Text(FaceWords.unmatched(verdict: entry.verdict, name: name))
                    .scaledFont(16).foregroundStyle(Palette.ink)
                Spacer(minLength: 0)
            }
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) {
                    chip("Open photo", tint: Palette.accent) { openPhoto(entry.face.asset) }
                    chip("Forget", tint: Palette.ink) { forget(entry) }
                    Spacer(minLength: 0)
                }
                VStack(alignment: .leading, spacing: 8) {
                    chip("Open photo", tint: Palette.accent) { openPhoto(entry.face.asset) }
                    chip("Forget", tint: Palette.ink) { forget(entry) }
                }
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func chip(_ title: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .scaledFont(15, weight: .semibold).foregroundStyle(tint)
                .padding(.horizontal, 12).frame(minHeight: 44)
                .background(Palette.field, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}
