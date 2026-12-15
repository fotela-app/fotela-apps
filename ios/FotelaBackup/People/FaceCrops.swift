import SwiftUI
import UIKit

/// One face, cut square from its photo: round for a person, with rounded corners for a face being
/// asked about. While it loads, and when no crop can be had, the tile colour in the same shape, so
/// that nothing moves.
struct FaceCrop: View {
    let face: Face?
    let thumbnails: Thumbnails?
    var size: CGFloat
    /// nil: round. A number: that corner radius.
    var corner: CGFloat?
    /// A face unticked: shown faint, as the page shows it.
    var faded = false
    /// What a screen reader says of it; nothing when the words around it say it already.
    var label: String?

    @State private var image: UIImage?

    var body: some View {
        Palette.tile
            .frame(width: size, height: size)
            .overlay {
                if let image { Image(uiImage: image).resizable().scaledToFill() }
            }
            .clipShape(shape)
            .opacity(faded ? 0.35 : 1)
            .accessibilityHidden(label == nil)
            .accessibilityLabel(label ?? "")
            .task(id: key) {
                guard let face, let thumbnails else { image = nil; return }
                let loaded = await thumbnails.face(face, size: size)
                if !Task.isCancelled { image = loaded }
            }
    }

    private var shape: AnyShape {
        corner.map { AnyShape(RoundedRectangle(cornerRadius: $0, style: .continuous)) } ?? AnyShape(Circle())
    }

    private var key: String { face.map { "\(faceKey(face: $0))/\(Int(size))" } ?? "" }
}

/// A face of one photo, as the review and the viewer name it.
func faceOf(asset: String, box: FaceBox) -> Face { Face(asset: asset, faceBox: box) }

/// A face with a tick that can be taken off: the answer goes for the ticked ones only.
struct TickableFace: View {
    let face: Face
    let thumbnails: Thumbnails?
    let size: CGFloat
    let corner: CGFloat
    let ticked: Bool
    /// "Face 3", as the page labels them.
    let label: String
    let toggle: () -> Void

    var body: some View {
        Button(action: toggle) {
            FaceCrop(face: face, thumbnails: thumbnails, size: size, corner: corner, faded: !ticked)
                .overlay(alignment: .bottomTrailing) { tick }
                .frame(minWidth: 44, minHeight: 44)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityAddTraits(ticked ? [.isSelected] : [])
        .accessibilityHint(ticked ? "Answers this face too. Double tap to leave it out." : "Left out of the answer. Double tap to take it in.")
    }

    private var tick: some View {
        ZStack {
            Circle().fill(ticked ? Palette.accent : Color.black.opacity(0.35))
            Circle().strokeBorder(Palette.bg, lineWidth: 2)
            if ticked {
                Image(systemName: "checkmark").font(.system(size: 11, weight: .bold)).foregroundStyle(Palette.onAccent) // fixed: drawn inside the 22-pt tick circle
            }
        }
        .frame(width: 22, height: 22)
        .offset(x: 3, y: 3)
    }
}
