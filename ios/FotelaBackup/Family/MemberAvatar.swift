import SwiftUI

/// A family member's round picture: the face they chose when they have one, their initial on the
/// accent otherwise and while the picture loads.
struct MemberAvatar: View {
    let client: LibraryClient?
    let name: String
    let memberId: String?
    let hasPicture: Bool
    var size: CGFloat = 40

    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
                    .frame(width: size, height: size)
                    .clipShape(Circle())
            } else {
                Avatar(name: name, size: size)
            }
        }
        .accessibilityHidden(true)
        .task(id: hasPicture ? memberId : nil) {
            guard hasPicture, let memberId, let client else { image = nil; return }
            image = await client.memberPicture(memberId, size: Int(size * UIScreen.main.scale))
        }
    }
}
