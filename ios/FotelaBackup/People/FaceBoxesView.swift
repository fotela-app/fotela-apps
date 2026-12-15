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

    /// A box of a face is as small as the face; what is tapped is never smaller than this.
    private static let touch: CGFloat = 44

    var body: some View {
        ForEach(faces, id: \.faceBox) { face in
            let place = rect(face.faceBox)
            Group {
                frame(face)
                    .frame(width: place.width, height: place.height)
                    .offset(x: place.minX, y: place.minY)
                name(face)
                    .offset(x: place.minX, y: place.maxY + 4)
                    .allowsHitTesting(false)
                if asks(face) {
                    let touch = touchArea(place)
                    Button { onAsk(face) } label: {
                        Color.clear
                            .frame(width: touch.width, height: touch.height)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .offset(x: touch.minX, y: touch.minY)
                    .accessibilityLabel(face.state == .unknown ? "Name this face"
                                                               : FaceWords.isThis(face.name ?? ""))
                }
            }
        }
    }

    /// Whether this face asks something of this account.
    private func asks(_ face: AssetFace) -> Bool { writer && face.state != .assigned }

    /// The box grown to at least 44 pt each way, about its middle.
    private func touchArea(_ place: CGRect) -> CGRect {
        place.insetBy(dx: min(0, (place.width - Self.touch) / 2), dy: min(0, (place.height - Self.touch) / 2))
    }

    private func rect(_ box: FaceBox) -> CGRect {
        CGRect(x: picture.minX + CGFloat(box.x) / Self.parts * picture.width,
               y: picture.minY + CGFloat(box.y) / Self.parts * picture.height,
               width: max(8, CGFloat(box.w) / Self.parts * picture.width),
               height: max(8, CGFloat(box.h) / Self.parts * picture.height))
    }

    /// The box itself: drawn, never tapped — what is tapped is the area over it.
    private func frame(_ face: AssetFace) -> some View {
        RoundedRectangle(cornerRadius: 10, style: .continuous)
            .strokeBorder(colour(face), style: style(face))
            .allowsHitTesting(false)
            .accessibilityHidden(asks(face))
            .accessibilityLabel(FaceWords.onPhoto(face))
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
            .font(.system(size: 12, weight: .semibold)) // fixed: drawn over a photo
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
