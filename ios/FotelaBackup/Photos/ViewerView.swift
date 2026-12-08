import SwiftUI

/// Full-screen viewer: swipe between items, zoom, play videos and Live Photos; a glass bar to share,
/// favourite, see the details, add to an album or move to the trash.
struct ViewerView: View {
    let start: Int
    let client: LibraryClient
    let thumbnails: Thumbnails
    /// Nil only if the viewer is built without a library; the bar then offers Share only.
    let state: LibraryState?
    let album: Album?
    /// Whether this viewer may show and ask about faces: not for a photo reached through an album
    /// shown to this account, which says nothing about who is in it.
    let facesAllowed: Bool

    @Environment(\.dismiss) private var dismiss
    @State private var list: [TimelineItem]
    @State private var selection: Int
    @State private var barShown = true
    @State private var sheet: ViewerSheet?
    @State private var favourites: [String: Bool] = [:]
    @State private var confirmTrash = false
    @State private var problem: String?
    /// The faces of the item shown, as this account may see them; empty when the library finds none
    /// or faces are not allowed here.
    @State private var faces: [AssetFace] = []
    /// Which photo `faces` belong to.
    @State private var facesOf: String?
    @State private var people: [NamedPerson] = []
    /// The library's state when the people were last read.
    @State private var peopleAt = -1
    @State private var facesChecked = false
    @State private var facesEnabled = false
    @State private var boxesShown = ViewerFaces.shown
    @State private var asking: AssetFace?
    /// How many answers were given here: a reading of the faces that started before the newest one
    /// is dropped, so an answer is not undone by it on screen.
    @State private var answers = 0

    private enum ViewerSheet: String, Identifiable {
        case share, details, album
        var id: String { rawValue }
    }

    private init(items: [TimelineItem], start: Int, client: LibraryClient, thumbnails: Thumbnails,
                 state: LibraryState?, album: Album?, facesAllowed: Bool) {
        self.start = start
        self.client = client
        self.thumbnails = thumbnails
        self.state = state
        self.album = album
        self.facesAllowed = facesAllowed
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
                                faces: index == selection && boxesShown ? facesHere : [],
                                writer: canWrite,
                                onAsk: { asking = $0 },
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
                    // An answer given here that could not be saved says so, with a way to send it again.
                    if let state { UnsavedBanner(outbox: state.outbox).padding(.horizontal, 12) }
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
        .sheet(item: $asking) { face in
            if list.indices.contains(selection) {
                FaceQuestionSheet(asset: list[selection].id, face: face, people: people,
                                  thumbnails: thumbnails) { given in
                    answer(face, given)
                }
            }
        }
        .task(id: facesKey) { await loadFaces() }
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
                DetailsSheet(state: state, item: item, onClose: { sheet = nil },
                             faces: facesHere, people: people, answer: answer)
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

            if !facesHere.isEmpty {
                Button {
                    boxesShown.toggle()
                    ViewerFaces.shown = boxesShown
                } label: {
                    Image(systemName: "person.crop.square").font(.system(size: 18, weight: .semibold))
                        .frame(width: 44, height: 44)
                }
                .glassEffect(.regular.interactive(), in: Circle())
                .foregroundStyle(boxesShown ? Palette.accent : .white)
                .accessibilityLabel(boxesShown ? "Hide faces" : "Show faces")
                .accessibilityAddTraits(boxesShown ? [.isSelected] : [])
            }

            if album != nil && canWrite {
                Menu {
                    Button("Remove from album", role: .destructive) { removeFromAlbum(item) }
                } label: {
                    Image(systemName: "ellipsis").font(.system(size: 18, weight: .semibold))
                        .frame(width: 44, height: 44)
                }
                .glassEffect(.regular.interactive(), in: Circle())
                .accessibilityLabel("More actions")
            } else if facesHere.isEmpty {
                // Nothing on the right at all: a placeholder keeps the date in the middle.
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

    // MARK: Faces

    /// The faces of the photo shown, once they have been read for it: after a swipe the last
    /// photo's are not drawn over this one.
    private var facesHere: [AssetFace] {
        guard list.indices.contains(selection), facesOf == list[selection].id else { return [] }
        return faces
    }

    /// The item shown and the library's state: read the faces again for either, and again once an
    /// answer has reached the server.
    private var facesKey: String {
        "\(list.indices.contains(selection) ? list[selection].id : "")/\(state?.generation ?? 0)"
    }

    private func loadFaces() async {
        guard facesAllowed, let state, let slug = state.slug, list.indices.contains(selection) else {
            faces = []
            return
        }
        let item = list[selection]
        // Another photo: its faces are not this one's, so nothing is drawn or asked until they come.
        if facesOf != item.id {
            faces = []
            facesOf = item.id
            asking = nil
        }
        let mark = answers
        do {
            if !facesChecked {
                facesEnabled = try await client.facesState(slug: slug).enabled
                facesChecked = true
            }
            guard facesEnabled else { faces = []; return }
            // The people again after every change: a person named a moment ago is offered, not made
            // a second time.
            if peopleAt != state.generation {
                people = try await client.namedPeople(slug: slug)
                peopleAt = state.generation
            }
            let detail = try await client.asset(item.id)
            // An answer given while this was on its way has already changed what is on screen.
            guard mark == answers, list.indices.contains(selection), list[selection].id == item.id else { return }
            // Nothing is asked about a photo in the trash: only the faces already named show.
            faces = shownFaces(faces: detail.faces ?? [], writer: canWrite && detail.trashedAt == nil)
        } catch {
            // A read cancelled by a swipe says nothing about the photo shown now.
            if error is CancellationError || (error as? URLError)?.code == .cancelled { return }
            guard list.indices.contains(selection), list[selection].id == item.id else { return }
            // Faces are an extra here: a photo that cannot say who is in it simply shows none.
            if let server = error as? ServerError, server.status == 404 {
                facesChecked = true
                facesEnabled = false
            }
            faces = []
        }
    }

    /// An answer given about one face: the faces on screen change at once, and the answer goes into
    /// the outbox, which sends it and sends it again if it has to.
    private func answer(_ face: AssetFace, _ given: Answer) {
        guard let state, let client = state.client, let slug = state.slug else { return }
        answers += 1
        faces = facesAfter(given, face: face, in: faces)
        state.outbox.send(answerChanges(answer: given), slug: slug, client: client)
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
    /// The faces to draw over the picture; empty when they are hidden or this is not the page shown.
    let faces: [AssetFace]
    let writer: Bool
    let onAsk: (AssetFace) -> Void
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
            PhotoPage(item: item, client: client, thumbnails: thumbnails, faces: faces, writer: writer,
                      onAsk: onAsk, onTap: onTap, onDismiss: onDismiss)
        }
    }
}

private struct PhotoPage: View {
    let item: TimelineItem
    let client: LibraryClient
    let thumbnails: Thumbnails
    let faces: [AssetFace]
    let writer: Bool
    let onAsk: (AssetFace) -> Void
    let onTap: () -> Void
    let onDismiss: () -> Void

    @State private var image: UIImage?
    @State private var playingLive = false
    /// The picture is zoomed or moved: the boxes no longer sit where the faces are, so they go.
    @State private var zoomed = false
    @State private var area = CGSize.zero

    var body: some View {
        ZStack(alignment: .topLeading) {
            if let image {
                ZoomableImage(image: image, onTap: onTap, onZoomChange: { zoomed = $0 },
                              onDismiss: onDismiss)
                if !faces.isEmpty, !zoomed {
                    FaceBoxesView(faces: faces, writer: writer,
                                  picture: FaceBoxesView.fitted(image.size, in: area), onAsk: onAsk)
                }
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
        .onGeometryChange(for: CGSize.self) { $0.size } action: { area = $0 }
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
    /// album (the viewer then offers "Remove from album"). `facesAllowed`: false for an album shown
    /// to this account, which says nothing about who is in its photos.
    @MainActor
    init?(items: [TimelineItem], start: Int, state: LibraryState, album: Album? = nil,
          facesAllowed: Bool = true) {
        guard let client = state.client, let thumbnails = state.thumbnails else { return nil }
        self.init(items: items, start: start, client: client, thumbnails: thumbnails, state: state,
                  album: album, facesAllowed: facesAllowed)
    }
}
