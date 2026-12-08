import SwiftUI

/// A person to push onto the details' own stack, told apart from the album ids it also pushes.
struct PersonLink: Hashable {
    let personId: String
}

/// The People group at the top of a photo's details: the people it is known to show, each opening
/// the person. Faces still waiting for an answer are asked about on the photo itself and in the
/// review, not here.
struct ViewerPeopleGroup: View {
    let asset: String
    /// Named faces only (`ViewerPeopleGroup.named`).
    let faces: [AssetFace]
    let thumbnails: Thumbnails?

    /// The faces assigned to a person, in the order given.
    static func named(_ faces: [AssetFace]) -> [AssetFace] {
        faces.filter { $0.state == .assigned && $0.personId != nil }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("People").font(.system(size: 12)).foregroundStyle(Palette.muted)
                .padding(.horizontal, 14).padding(.top, 10)
            ForEach(faces, id: \.faceBox) { face in
                if let personId = face.personId { row(face, personId: personId) }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.bottom, 6)
        .background(Palette.field, in: RoundedRectangle(cornerRadius: 14))
    }

    private func row(_ face: AssetFace, personId: String) -> some View {
        NavigationLink(value: PersonLink(personId: personId)) {
            HStack(spacing: 12) {
                FaceCrop(face: Face(asset: asset, faceBox: face.faceBox), thumbnails: thumbnails, size: 40)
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
}

extension AssetFace: Identifiable {
    /// One face of a photo is its box: two faces of one photo never have the same one.
    public var id: FaceBox { faceBox }
}
