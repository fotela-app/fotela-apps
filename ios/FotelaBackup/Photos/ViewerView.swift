import SwiftUI

/// Full-screen viewer: swipe between items, zoom, play videos and Live Photos; a glass bar to share,
/// favourite, see the details, add to an album or move to the trash.
struct ViewerView: View {
    let start: Int
    let client: LibraryClient
    let thumbnails: Thumbnails
    /// Nil when opened by the old init; the bar then offers Share only.
    let state: LibraryState?
    let album: Album?

    @Environment(\.dismiss) private var dismiss
    @State private var list: [TimelineItem]
    @State private var selection: Int
    @State private var barShown = true
    @State private var sheet: ViewerSheet?
    @State private var favourites: [String: Bool] = [:]
    @State private var confirmTrash = false
    @State private var problem: String?

    private enum ViewerSheet: String, Identifiable {
        case share, details, album
        var id: String { rawValue }
    }

    init(items: [TimelineItem], start: Int, client: LibraryClient, thumbnails: Thumbnails) {
        self.init(items: items, start: start, client: client, thumbnails: thumbnails, state: nil, album: nil)
    }

    private init(items: [TimelineItem], start: Int, client: LibraryClient, thumbnails: Thumbnails,
                 state: LibraryState?, album: Album?) {
        self.start = start
        self.client = client
        self.thumbnails = thumbnails
        self.state = state
        self.album = album
        _list = State(initialValue: items)
        _selection = State(initialValue: items.indices.contains(start) ? start : 0)
    }

    private var canWrite: Bool { state?.canWrite ?? false }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            TabView(selection: $selection) {
                ForEach(list.indices, id: \.self) { index in
                    Group {
                        // Only pages next to the selection are built; the rest stay empty.
                        if abs(index - selection) <= 1 {
                            ViewerPage(
                                item: list[index], client: client, thumbnails: thumbnails,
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

            if barShown, list.indices.contains(selection) {
                VStack {
                    topBar(list[selection])
                    Spacer()
                    bottomBar(list[selection])
                }
                .transition(.opacity)
            }
        }
        .preferredColorScheme(.dark)
        .statusBarHidden(!barShown)
        .sheet(item: $sheet) { which in
            if list.indices.contains(selection) {
                sheetContent(which, item: list[selection])
            }
        }
        .confirmationDialog("Move this item to the trash?", isPresented: $confirmTrash, titleVisibility: .visible) {
            Button("Move to trash", role: .destructive) {
                if list.indices.contains(selection) { trash(list[selection]) }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("It stays in the trash for at least 30 days and can be restored until then.")
        }
        .alert("Something went wrong", isPresented: Binding(get: { problem != nil }, set: { if !$0 { problem = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(problem ?? "")
        }
    }

    @ViewBuilder
    private func sheetContent(_ which: ViewerSheet, item: TimelineItem) -> some View {
        switch which {
        case .share:
            ShareOriginalsSheet(client: client, items: [item]) { sheet = nil }
        case .details:
            if let state {
                DetailsSheet(state: state, item: item) { sheet = nil }
                    .presentationDetents([.medium, .large])
            }
        case .album:
            if let state {
                AddToAlbumSheet(state: state, assets: [item.id]) { sheet = nil }
            }
        }
    }

    // MARK: Chrome

    private func topBar(_ item: TimelineItem) -> some View {
        HStack(spacing: 10) {
            Button { dismiss() } label: {
                Image(systemName: "chevron.left").font(.system(size: 18, weight: .semibold))
                    .frame(width: 44, height: 44)
            }
            .glassEffect(.regular.interactive(), in: Circle())
            .accessibilityLabel("Back to photos")

            VStack(spacing: 1) {
                if let captured = item.captured, let date = Dates.wallClock(captured) {
                    Text(Dates.format(date, Date.FormatStyle().weekday(.wide).day().month(.wide)))
                        .font(.system(size: 15, weight: .semibold))
                    Text("\(captured.prefix(4)) · \(captured.dropFirst(11).prefix(5))")
                        .font(.system(size: 13).monospacedDigit())
                        .foregroundStyle(.white.opacity(0.65))
                } else {
                    Text("No date").font(.system(size: 15, weight: .semibold))
                }
            }
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity)

            if album != nil && canWrite {
                Menu {
                    Button("Remove from album", role: .destructive) { removeFromAlbum(item) }
                } label: {
                    Image(systemName: "ellipsis").font(.system(size: 18, weight: .semibold))
                        .frame(width: 44, height: 44)
                }
                .glassEffect(.regular.interactive(), in: Circle())
                .accessibilityLabel("More actions")
            } else {
                Color.clear.frame(width: 44, height: 44)
            }
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 16)
        .padding(.top, 4)
    }

    private func bottomBar(_ item: TimelineItem) -> some View {
        let fav = favourites[item.id] ?? item.favorite
        return HStack {
            barButton("square.and.arrow.up", "Share") { sheet = .share }
            if state != nil {
                if canWrite {
                    barButton(fav ? "heart.fill" : "heart", "Favourite", pressed: fav) { setFavourite(item, !fav) }
                }
                barButton("info.circle", "Details") { sheet = .details }
                if canWrite {
                    barButton("rectangle.stack.badge.plus", "Add to album") { sheet = .album }
                    barButton("trash", "Move to trash") { confirmTrash = true }
                }
            }
        }
        .padding(.horizontal, 8)
        .frame(height: 62)
        .frame(maxWidth: .infinity)
        .glassEffect(.regular, in: Capsule())
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
    }

    private func barButton(_ symbol: String, _ label: String, pressed: Bool? = nil, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: 20))
                .frame(width: 44, height: 44)
        }
        .frame(maxWidth: .infinity)
        .foregroundStyle(.white)
        .accessibilityLabel(label)
        .accessibilityAddTraits(pressed == true ? [.isSelected] : [])
    }

    // MARK: Changes

    private func setFavourite(_ item: TimelineItem, _ value: Bool) {
        guard let state else { return }
        favourites[item.id] = value
        Task {
            do {
                try await Changes.apply(.favoriteSet(assets: [item.id], value: value), state: state)
            } catch {
                favourites[item.id] = nil
                problem = LibraryState.message(error)
            }
        }
    }

    private func trash(_ item: TimelineItem) {
        guard let state else { return }
        Task {
            do {
                try await Changes.apply(.trash(assets: [item.id]), state: state)
                leave(item.id)
            } catch {
                problem = LibraryState.message(error)
            }
        }
    }

    private func removeFromAlbum(_ item: TimelineItem) {
        guard let state, let album else { return }
        Task {
            do {
                try await Changes.apply(.albumRemove(albumId: album.albumId, assets: [item.id]), state: state)
                leave(item.id)
            } catch {
                problem = LibraryState.message(error)
            }
        }
    }

    /// The item is gone from this list: show the next one, or dismiss when none is left.
    private func leave(_ id: String) {
        guard let index = list.firstIndex(where: { $0.id == id }) else { return }
        list.remove(at: index)
        if list.isEmpty {
            dismiss()
        } else if selection >= list.count {
            selection = list.count - 1
        }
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
                    .padding(.leading, 12).padding(.top, 112)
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
    /// album (the viewer then offers "Remove from album").
    @MainActor
    init?(items: [TimelineItem], start: Int, state: LibraryState, album: Album? = nil) {
        guard let client = state.client, let thumbnails = state.thumbnails else { return nil }
        self.init(items: items, start: start, client: client, thumbnails: thumbnails, state: state, album: album)
    }
}
