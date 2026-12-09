import AVKit
import Photos
import SwiftUI

/// One of the phone's photos in the viewer: a picture that zooms, with the faces the server found on
/// it, or a video that plays while its page is the current one.
struct PhonePage: View {
    let item: PhoneItem
    let isCurrent: Bool
    /// The faces to draw over the picture; empty when they are hidden or this is not the page shown.
    let faces: [AssetFace]
    let writer: Bool
    let onAsk: (AssetFace) -> Void
    let onTap: () -> Void
    let onDismiss: () -> Void

    @State private var image: UIImage?
    @State private var player: AVPlayer?
    @State private var failed = false
    /// Zoomed or moved, the boxes no longer sit where the faces are, so they go.
    @State private var zoomed = false
    @Environment(\.displayScale) private var scale

    var body: some View {
        GeometryReader { geo in
            ZStack {
                if let player {
                    VideoPlayer(player: player)
                } else if let image {
                    ZoomableImage(image: image, onTap: onTap, onZoomChange: { zoomed = $0 }, onDismiss: onDismiss)
                    if !faces.isEmpty, !zoomed {
                        // The boxes are placed from the top left corner, as over the server's pictures.
                        ZStack(alignment: .topLeading) {
                            FaceBoxesView(faces: faces, writer: writer,
                                          picture: FaceBoxesView.fitted(image.size, in: geo.size), onAsk: onAsk)
                        }
                        .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
                    }
                } else if failed {
                    Text("This item could not be read")
                        .font(.subheadline).foregroundStyle(.white)
                        .padding(.horizontal, 12).padding(.vertical, 6)
                        .background(.black.opacity(0.6), in: Capsule())
                } else {
                    ProgressView().tint(.white)
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .task(id: item.id) { await load(size: geo.size) }
        }
        .onChange(of: isCurrent) { if !isCurrent { player?.pause() } }
        .onDisappear { player?.pause() }
    }

    private func load(size: CGSize) async {
        // The grid's copy first, so something shows at once.
        image = PhoneImages.shared.cached(item.asset)
        if item.asset.mediaType == .video {
            if let playerItem = await PhoneImages.shared.playerItem(item.asset) {
                player = AVPlayer(playerItem: playerItem)
                if isCurrent { player?.play() }
            } else {
                failed = image == nil
            }
            return
        }
        let target = CGSize(width: size.width * scale, height: size.height * scale)
        if let large = await PhoneImages.shared.large(item.asset, size: target) {
            image = large
        } else if image == nil {
            failed = true
        }
    }
}
