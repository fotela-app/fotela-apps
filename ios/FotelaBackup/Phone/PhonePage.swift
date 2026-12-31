import AVKit
import Photos
import PhotosUI
import SwiftUI

/// One of the phone's photos in the viewer: a picture that zooms, with the faces the server found on
/// it and, for a Live Photo, its video while pressed; or a video that plays while its page is the
/// current one.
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
    @State private var livePhoto: PHLivePhoto?
    @State private var playingLive = false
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
                    ZoomableImage(image: image, onTap: onTap, onZoomChange: { zoomed = $0 }, onDismiss: onDismiss,
                                  onHold: item.live ? { playingLive = $0 } : nil)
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
                if playingLive, let livePhoto {
                    LivePhotoPlayer(photo: livePhoto) { playingLive = false }
                        .background(.black)
                        .allowsHitTesting(false)
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .task(id: item.id) { await load(size: geo.size) }
            // Only for the page shown: it may have to come from iCloud.
            .task(id: isCurrent) {
                guard isCurrent, item.live, livePhoto == nil else { return }
                livePhoto = await PhoneImages.shared.livePhoto(item.asset, size: pixels(geo.size))
            }
        }
        .overlay(alignment: .topLeading) { if item.live { LiveLabel() } }
        .onChange(of: isCurrent) {
            if !isCurrent {
                player?.pause()
                playingLive = false
            }
        }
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
        if let large = await PhoneImages.shared.large(item.asset, size: pixels(size)) {
            image = large
        } else if image == nil {
            failed = true
        }
    }

    private func pixels(_ size: CGSize) -> CGSize {
        CGSize(width: size.width * scale, height: size.height * scale)
    }
}

/// Plays one of the phone's Live Photos once, muted. `onEnd` is called when it finishes.
private struct LivePhotoPlayer: UIViewRepresentable {
    let photo: PHLivePhoto
    let onEnd: () -> Void

    func makeUIView(context: Context) -> Player {
        let view = Player()
        view.livePhoto = photo
        view.isMuted = true
        view.contentMode = .scaleAspectFit
        view.onEnd = onEnd
        view.delegate = view
        return view
    }

    func updateUIView(_ view: Player, context: Context) {}

    final class Player: PHLivePhotoView, PHLivePhotoViewDelegate {
        var onEnd: () -> Void = {}

        /// Not from `makeUIView`: the view is in no window yet there.
        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window != nil { startPlayback(with: .full) }
        }

        func livePhotoView(_ view: PHLivePhotoView, didEndPlaybackWith style: PHLivePhotoViewPlaybackStyle) {
            onEnd()
        }
    }
}
