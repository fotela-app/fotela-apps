import SwiftUI

/// A person to push onto the details' own stack, told apart from the album ids it also pushes.
struct PersonLink: Hashable {
    let personId: String
}

/// The People group at the top of a photo's details: a named face opens the person, a face
/// suggested for someone has Yes and No, and a face nobody knows asks who it is. The answer goes
/// back to the viewer, which sends it and changes the faces on screen at once.
struct ViewerPeopleGroup: View {
    let asset: String
    let faces: [AssetFace]
    let people: [NamedPerson]
    let thumbnails: Thumbnails?
    /// This account may answer: not a reader, and not a photo in the trash.
    let writer: Bool
    let answer: (AssetFace, Answer) -> Void

    @State private var asking: AssetFace?

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("People").font(.system(size: 12)).foregroundStyle(Palette.muted)
                .padding(.horizontal, 14).padding(.top, 10)
            ForEach(faces, id: \.faceBox) { face in row(face) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.bottom, 6)
        .background(Palette.field, in: RoundedRectangle(cornerRadius: 14))
        .sheet(item: $asking) { face in
            FaceQuestionSheet(asset: asset, face: face, people: people, thumbnails: thumbnails) { given in
                answer(face, given)
            }
        }
    }

    @ViewBuilder private func row(_ face: AssetFace) -> some View {
        switch face.state {
        case .assigned:
            if let personId = face.personId {
                NavigationLink(value: PersonLink(personId: personId)) {
                    HStack(spacing: 12) {
                        crop(face)
                        Text(face.name ?? "").font(.system(size: 16)).foregroundStyle(Palette.ink)
                        Spacer(minLength: 0)
                        Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(Palette.muted)
                    }
                    .padding(.horizontal, 14).frame(minHeight: 56)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        case .suggested:
            HStack(spacing: 12) {
                crop(face)
                Text(FaceWords.isThis(face.name ?? "")).font(.system(size: 16)).foregroundStyle(Palette.ink)
                    .lineLimit(2)
                Spacer(minLength: 0)
                if writer, let personId = face.personId {
                    small("No") { answer(face, .no(personId: personId, faces: [it(face)])) }
                    small("Yes", strong: true) { answer(face, .yes(personId: personId, faces: [it(face)])) }
                }
            }
            .padding(.horizontal, 14).frame(minHeight: 56)
        case .unknown:
            HStack(spacing: 12) {
                crop(face)
                Text(FaceWords.whoIsThis).font(.system(size: 16)).foregroundStyle(Palette.ink)
                Spacer(minLength: 0)
                if writer { small("Name", strong: true) { asking = face } }
            }
            .padding(.horizontal, 14).frame(minHeight: 56)
        }
    }

    private func it(_ face: AssetFace) -> Face { Face(asset: asset, faceBox: face.faceBox) }

    private func crop(_ face: AssetFace) -> some View {
        FaceCrop(face: it(face), thumbnails: thumbnails, size: 40)
    }

    private func small(_ title: String, strong: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(strong ? Palette.onAccent : Palette.ink)
                .padding(.horizontal, 14).frame(minHeight: 44)
                .background(strong ? Palette.accent : Palette.surface, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

extension AssetFace: Identifiable {
    /// One face of a photo is its box: two faces of one photo never have the same one.
    public var id: FaceBox { faceBox }
}
