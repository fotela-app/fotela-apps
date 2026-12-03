import SwiftUI

/// Full-screen viewer: swipe between items, zoom, play videos and Live Photos, see the details.
struct ViewerView: View {
    let items: [TimelineItem]
    let start: Int
    let client: LibraryClient
    let thumbnails: Thumbnails

    @Environment(\.dismiss) private var dismiss
    @State private var selection: Int
    @State private var barShown = true
    @State private var showInfo = false

    init(items: [TimelineItem], start: Int, client: LibraryClient, thumbnails: Thumbnails) {
        self.items = items
        self.start = start
        self.client = client
        self.thumbnails = thumbnails
        _selection = State(initialValue: items.indices.contains(start) ? start : 0)
    }

    var body: some View {
        ZStack(alignment: .top) {
            Color.black.ignoresSafeArea()
            TabView(selection: $selection) {
                ForEach(items.indices, id: \.self) { index in
                    Group {
                        // Only pages next to the selection are built; the rest stay empty.
                        if abs(index - selection) <= 1 {
                            ViewerPage(
                                item: items[index], client: client, thumbnails: thumbnails,
                                isCurrent: index == selection,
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
                topBar(items[selection])
            }
        }
        .statusBarHidden(!barShown)
        .sheet(isPresented: $showInfo) {
            if items.indices.contains(selection) {
                AssetInfoView(item: items[selection], client: client)
                    .presentationDetents([.medium, .large])
            }
        }
    }

    private func topBar(_ item: TimelineItem) -> some View {
        HStack {
            Button { dismiss() } label: {
                Image(systemName: "xmark.circle.fill").font(.title)
            }
            .accessibilityLabel("Close")
            Spacer()
            if let captured = item.captured {
                Text(capturedText(captured)).font(.subheadline)
            }
            Spacer()
            Button { showInfo = true } label: {
                Image(systemName: "info.circle").font(.title)
            }
            .accessibilityLabel("Details")
        }
        .foregroundStyle(.white.opacity(0.9))
        .padding(.horizontal)
        .padding(.vertical, 8)
        .background(LinearGradient(colors: [.black.opacity(0.6), .clear], startPoint: .top, endPoint: .bottom))
    }
}

/// One page: a picture, a video, or a grey card when nothing can be shown.
private struct ViewerPage: View {
    let item: TimelineItem
    let client: LibraryClient
    let thumbnails: Thumbnails
    let isCurrent: Bool
    let onTap: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        if item.mime.hasPrefix("video/") {
            VideoView(item: item, client: client, thumbnails: thumbnails, isCurrent: isCurrent)
                .contentShape(Rectangle())
                .onTapGesture(perform: onTap)
        } else if !item.thumb {
            ZStack {
                Color(white: 0.2)
                VStack(spacing: 8) {
                    Image(systemName: "doc").font(.largeTitle)
                    if let name = item.name { Text(name).font(.headline) }
                    Text("No preview for this kind of file").font(.subheadline)
                }
                .foregroundStyle(.white.opacity(0.8))
                .multilineTextAlignment(.center)
                .padding()
            }
            .contentShape(Rectangle())
            .onTapGesture(perform: onTap)
        } else {
            PhotoPage(item: item, client: client, thumbnails: thumbnails, onTap: onTap, onDismiss: onDismiss)
        }
    }
}

private struct PhotoPage: View {
    let item: TimelineItem
    let client: LibraryClient
    let thumbnails: Thumbnails
    let onTap: () -> Void
    let onDismiss: () -> Void

    @State private var image: UIImage?
    @State private var playingLive = false

    var body: some View {
        ZStack(alignment: .topLeading) {
            if let image {
                ZoomableImage(image: image, onTap: onTap, onDismiss: onDismiss)
            } else {
                ProgressView().tint(.white).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            if item.liveVideo {
                if playingLive, let url = URL(string: originalPath(assetId: item.id, liveVideo: true), relativeTo: client.base)?.absoluteURL {
                    LiveVideoView(url: url, token: client.token) { playingLive = false }
                }
                Label("LIVE", systemImage: "livephoto")
                    .font(.caption.bold())
                    .foregroundStyle(.white)
                    .padding(.horizontal, 8).padding(.vertical, 4)
                    .background(.black.opacity(0.5), in: Capsule())
                    .padding(.leading, 12).padding(.top, 60)
                    .allowsHitTesting(false)
            }
        }
        .simultaneousGesture(item.liveVideo ? livePress : nil)
        .task {
            // The 256 is in the cache from the grid; the 1440 replaces it when loaded.
            if let small = await thumbnails.image(for: item, edge: 256) { image = small }
            if let large = await thumbnails.image(for: item, edge: 1440) { image = large }
        }
    }

    /// Plays while pressed: a long press, then the finger stays down until it lifts.
    private var livePress: some Gesture {
        LongPressGesture(minimumDuration: 0.4)
            .sequenced(before: DragGesture(minimumDistance: 0))
            .onChanged { value in
                if case .second(true, _) = value { playingLive = true }
            }
            .onEnded { _ in playingLive = false }
    }
}

extension ViewerView {
    /// The viewer over `items` of the library viewed, starting at `start`. `album`: opened from that
    /// album (the viewer then offers "Remove from album"). Brief 07 makes this the only init.
    @MainActor
    init?(items: [TimelineItem], start: Int, state: LibraryState, album: Album? = nil) {
        guard let client = state.client, let thumbnails = state.thumbnails else { return nil }
        self.init(items: items, start: start, client: client, thumbnails: thumbnails)
    }
}
