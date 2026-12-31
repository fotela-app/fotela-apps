import AVKit
import SwiftUI

/// The header option that lets AVFoundation send the bearer token to the server.
func authorisedAsset(_ url: URL, token: String) -> AVURLAsset {
    AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": ["Authorization": "Bearer \(token)"]])
}

/// A video from the server's original, with controls. The preview shows until the player is ready;
/// playback pauses when the page is not the current one.
struct VideoView: View {
    let item: TimelineItem
    let client: LibraryClient
    let thumbnails: Thumbnails
    let isCurrent: Bool

    @State private var player: AVPlayer?
    @State private var ready = false
    @State private var failed = false
    @State private var preview: UIImage?

    var body: some View {
        ZStack {
            if let player {
                VideoPlayer(player: player)
            }
            if !ready {
                if let preview {
                    Image(uiImage: preview).resizable().scaledToFit().frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                if failed {
                    Text("This video could not be played")
                        .font(.subheadline).foregroundStyle(.white)
                        .padding(.horizontal, 12).padding(.vertical, 6)
                        .background(.black.opacity(0.6), in: Capsule())
                } else {
                    ProgressView().tint(.white)
                }
            }
        }
        .task {
            preview = await thumbnails.image(for: item, edge: 1440)
            guard player == nil,
                  let url = URL(string: originalPath(assetId: item.id, liveVideo: false), relativeTo: client.base)?.absoluteURL else { return }
            let playerItem = AVPlayerItem(asset: authorisedAsset(url, token: client.token))
            player = AVPlayer(playerItem: playerItem)
            for await status in playerItem.publisher(for: \.status).values where status != .unknown {
                if status == .readyToPlay { ready = true } else { failed = true }
                break
            }
        }
        .onChange(of: isCurrent) { _, current in
            if !current { player?.pause() }
        }
        .onDisappear { player?.pause() }
    }
}

/// A Live Photo's video, muted, laid over the picture. `onEnd` is called when it finishes.
struct LiveVideoView: View {
    let url: URL
    let token: String
    let onEnd: () -> Void

    @State private var player: AVPlayer?

    var body: some View {
        ZStack {
            if let player {
                VideoPlayer(player: player)
                    .onReceive(NotificationCenter.default.publisher(for: .AVPlayerItemDidPlayToEndTime, object: player.currentItem)) { _ in
                        onEnd()
                    }
            }
        }
        .background(Color.black)
        .allowsHitTesting(false)
        .onAppear {
            let made = AVPlayer(playerItem: AVPlayerItem(asset: authorisedAsset(url, token: token)))
            made.isMuted = true
            made.play()
            player = made
        }
        .onDisappear { player?.pause() }
    }
}

/// Says that a photo is a Live Photo, under the viewer's top bar.
struct LiveLabel: View {
    var body: some View {
        Label("LIVE", systemImage: "livephoto")
            .font(.caption.bold())
            .foregroundStyle(.white)
            .padding(.horizontal, 8).padding(.vertical, 4)
            .background(.black.opacity(0.5), in: Capsule())
            .padding(.leading, 12).padding(.top, 112)
            .allowsHitTesting(false)
    }
}
