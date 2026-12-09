import AVKit
import Photos
import SwiftUI

/// Full-screen viewer for the phone's own photos: swipe between them, zoom, play videos, share the
/// file. What the server keeps about a photo (favourite, tags, albums, faces) is on its library's
/// timeline, not here.
struct PhoneViewer: View {
    let items: [PhoneItem]

    @Environment(\.dismiss) private var dismiss
    @State private var selection: Int
    @State private var barShown = true
    @State private var sharing = false
    @State private var files: [URL] = []
    @State private var preparing = false
    @State private var problem: String?

    init(items: [PhoneItem], start: Int) {
        self.items = items
        _selection = State(initialValue: items.indices.contains(start) ? start : 0)
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            TabView(selection: $selection) {
                ForEach(items.indices, id: \.self) { index in
                    Group {
                        // Only pages next to the selection are built; the rest stay empty.
                        if abs(index - selection) <= 1 {
                            PhonePage(item: items[index], isCurrent: index == selection,
                                      onTap: { withAnimation { barShown.toggle() } },
                                      onDismiss: { dismiss() })
                        } else {
                            Color.black
                        }
                    }
                    .tag(index)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .ignoresSafeArea()

            if barShown, items.indices.contains(selection) {
                VStack {
                    topBar(items[selection])
                    Spacer()
                    bottomBar(items[selection])
                }
                .transition(.opacity)
            }
            ActivitySheet(files: files, isPresented: $sharing) { files = [] }
                .frame(width: 0, height: 0)
        }
        .preferredColorScheme(.dark)
        .statusBarHidden(!barShown)
        .alert("Something went wrong", isPresented: Binding(get: { problem != nil }, set: { if !$0 { problem = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(problem ?? "")
        }
    }

    private func topBar(_ item: PhoneItem) -> some View {
        HStack(spacing: 10) {
            Button { dismiss() } label: {
                Image(systemName: "chevron.left").font(.system(size: 18, weight: .semibold))
                    .frame(width: 44, height: 44)
            }
            .glassEffect(.regular.interactive(), in: Circle())
            .accessibilityLabel("Back to photos")

            VStack(spacing: 1) {
                if let date = item.asset.creationDate {
                    Text(date.formatted(Date.FormatStyle().weekday(.wide).day().month(.wide)))
                        .font(.system(size: 15, weight: .semibold))
                    Text(date.formatted(Date.FormatStyle().year()) + " · " + date.formatted(date: .omitted, time: .shortened))
                        .font(.system(size: 13).monospacedDigit())
                        .foregroundStyle(.white.opacity(0.65))
                } else {
                    Text("No date").font(.system(size: 15, weight: .semibold))
                }
            }
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity)

            // Keeps the date in the middle.
            Color.clear.frame(width: 44, height: 44)
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 16)
        .padding(.top, 4)
    }

    private func bottomBar(_ item: PhoneItem) -> some View {
        HStack {
            Button { share(item) } label: {
                Group {
                    if preparing { ProgressView().tint(.white) } else { Image(systemName: "square.and.arrow.up").font(.system(size: 20)) }
                }
                .frame(width: 44, height: 44)
            }
            .disabled(preparing)
            .frame(maxWidth: .infinity)
            .foregroundStyle(.white)
            .accessibilityLabel("Share")
        }
        .padding(.horizontal, 8)
        .frame(height: 62)
        .frame(maxWidth: .infinity)
        .glassEffect(.regular, in: Capsule())
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
    }

    private func share(_ item: PhoneItem) {
        preparing = true
        Task {
            defer { preparing = false }
            do {
                files = [try await PhoneImages.exportFile(item.asset)]
                sharing = true
            } catch {
                problem = "The file could not be read: \(error.localizedDescription)"
            }
        }
    }
}

/// One page: a photo that zooms, or a video that plays while its page is the current one.
private struct PhonePage: View {
    let item: PhoneItem
    let isCurrent: Bool
    let onTap: () -> Void
    let onDismiss: () -> Void

    @State private var image: UIImage?
    @State private var player: AVPlayer?
    @State private var failed = false
    @Environment(\.displayScale) private var scale

    var body: some View {
        GeometryReader { geo in
            ZStack {
                if let player {
                    VideoPlayer(player: player)
                } else if let image {
                    ZoomableImage(image: image, onTap: onTap, onDismiss: onDismiss)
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
