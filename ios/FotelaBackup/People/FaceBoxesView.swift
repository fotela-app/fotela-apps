import SwiftUI

/// Whether the viewer draws boxes over the faces: remembered for as long as the app runs, as the
/// page remembers it for the session.
@MainActor
enum ViewerFaces {
    static var shown = false
}

/// A box over each face of the photo, where it is in the picture as it is shown: a named face solid
/// with its name, a face suggested for someone amber with that name and a question mark, a face
/// nobody knows dashed with "Who is this?". A box that asks opens its question; a named one is not
/// a button.
struct FaceBoxesView: View {
    let faces: [AssetFace]
    let writer: Bool
    /// Where the picture itself is, inside the view the boxes are drawn in.
    let picture: CGRect
    let onAsk: (AssetFace) -> Void

    /// The amber of a suggestion, light enough to be seen on any picture.
    private static let amber = Color(red: 0.94, green: 0.85, blue: 0.65)
    /// A box is given in whole units of this many parts of the picture.
    private static let parts: CGFloat = 10000

    var body: some View {
        ForEach(faces, id: \.faceBox) { face in
            let place = rect(face.faceBox)
            box(face)
                .frame(width: place.width, height: place.height, alignment: .topLeading)
                .overlay(alignment: .topLeading) {
                    name(face).offset(y: place.height + 4).allowsHitTesting(false)
                }
                .offset(x: place.minX, y: place.minY)
        }
    }

    private func rect(_ box: FaceBox) -> CGRect {
        CGRect(x: picture.minX + CGFloat(box.x) / Self.parts * picture.width,
               y: picture.minY + CGFloat(box.y) / Self.parts * picture.height,
               width: max(8, CGFloat(box.w) / Self.parts * picture.width),
               height: max(8, CGFloat(box.h) / Self.parts * picture.height))
    }

    @ViewBuilder private func box(_ face: AssetFace) -> some View {
        if writer, face.state != .assigned {
            Button { onAsk(face) } label: { frame(face) }
                .buttonStyle(.plain)
                .accessibilityLabel(face.state == .unknown ? "Name this face" : FaceWords.isThis(face.name ?? ""))
        } else {
            frame(face).allowsHitTesting(false).accessibilityLabel(FaceWords.onPhoto(face))
        }
    }

    private func frame(_ face: AssetFace) -> some View {
        RoundedRectangle(cornerRadius: 10, style: .continuous)
            .strokeBorder(colour(face), style: style(face))
            .contentShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    private func colour(_ face: AssetFace) -> Color {
        switch face.state {
        case .assigned: .white
        case .suggested: Self.amber
        case .unknown: .white.opacity(0.7)
        }
    }

    private func style(_ face: AssetFace) -> StrokeStyle {
        face.state == .assigned || face.state == .suggested
            ? StrokeStyle(lineWidth: 2)
            : StrokeStyle(lineWidth: 2, dash: [6, 4])
    }

    private func name(_ face: AssetFace) -> some View {
        Text(FaceWords.onPhoto(face))
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(.white)
            .lineLimit(1)
            .padding(.horizontal, 7).padding(.vertical, 2)
            .background(.black.opacity(0.55), in: Capsule())
            .fixedSize()
            .accessibilityHidden(true)
    }
}

extension FaceBoxesView {
    /// Where a picture of this size sits inside `area` when it is fitted to it, as the viewer shows
    /// it. An empty rectangle when either is empty.
    static func fitted(_ picture: CGSize, in area: CGSize) -> CGRect {
        guard picture.width > 0, picture.height > 0, area.width > 0, area.height > 0 else { return .zero }
        let scale = min(area.width / picture.width, area.height / picture.height)
        let size = CGSize(width: picture.width * scale, height: picture.height * scale)
        return CGRect(x: (area.width - size.width) / 2, y: (area.height - size.height) / 2,
                      width: size.width, height: size.height)
    }
}
