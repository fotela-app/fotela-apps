import SwiftUI

/// What the viewer pages through: an item of the server's library, or one of the phone's photos.
enum ViewerEntry: Identifiable {
    case server(TimelineItem)
    case phone(PhoneItem)

    var id: String {
        switch self {
        case .server(let item): item.id
        case .phone(let photo): photo.id
        }
    }
}

/// Full-screen viewer: swipe between items, zoom, play videos and Live Photos; a glass bar to share,
/// favourite, see the details, add to an album or move to the trash. A photo of the phone shows
/// from the phone and gets the same bar once its copy on the server is known, without the trash:
/// that would take it off the server only.
struct ViewerView: View {
    let start: Int
    /// Nil for the phone's photos while sync is not set up.
    let client: LibraryClient?
    let thumbnails: Thumbnails?
    /// Nil only if the viewer is built without a library; the bar then offers Share only.
    let state: LibraryState?
    let album: Album?
    /// Whether this viewer may show and ask about faces: not for a photo reached through an album
    /// shown to this account, which says nothing about who is in it.
    let facesAllowed: Bool
    /// The server's asset id of the phone's files, by their key in the event log.
    let links: [String: String]
    /// Which of the phone's photos sync has not sent yet: those are not looked up on the server.
    let marks: SyncMarks?

    @Environment(\.dismiss) private var dismiss
    @State private var list: [ViewerEntry]
    /// The server's copy of each phone photo looked at, once read.
    @State private var linked: [String: TimelineItem] = [:]
    /// What the server said about each phone photo looked at that it has no usable copy of; a photo
    /// missing here is still being looked up, or was found.
    @State private var lookups: [String: Lookup] = [:]
    @State private var phoneFiles: [URL] = []
    @State private var phoneSharing = false
    @State private var preparing = false
    @State private var selection: Int
    /// The item the pager rests on: the pager writes it as it moves, and `selection` follows.
    @State private var position: String?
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

    private enum Lookup { case absent, trashed, unknown }

    private enum ViewerSheet: String, Identifiable {
        case share, details, album
        /// The details of a phone photo fotela has no copy of, as the phone knows them.
        case phoneDetails
        var id: String { rawValue }
    }

    private init(entries items: [ViewerEntry], start: Int, client: LibraryClient?, thumbnails: Thumbnails?,
                 state: LibraryState?, album: Album?, facesAllowed: Bool, links: [String: String] = [:],
                 marks: SyncMarks? = nil) {
        self.start = start
        self.client = client
        self.thumbnails = thumbnails
        self.state = state
        self.album = album
        self.facesAllowed = facesAllowed
        self.links = links
        self.marks = marks
        _list = State(initialValue: items)
        let first = items.indices.contains(start) ? start : 0
        _selection = State(initialValue: first)
        _position = State(initialValue: items.indices.contains(first) ? items[first].id : nil)
    }

    private var canWrite: Bool { state?.canWrite ?? false }

    /// The server's item shown now: the item itself, or the copy of the phone's photo once known.
    private var current: TimelineItem? {
        guard list.indices.contains(selection) else { return nil }
        switch list[selection] {
        case .server(let item): return item
        case .phone(let photo): return linked[photo.id]
        }
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            pager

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
            ActivitySheet(files: phoneFiles, isPresented: $phoneSharing) { phoneFiles = [] }
                .frame(width: 0, height: 0)
        }
        .preferredColorScheme(.dark)
        .statusBarHidden(!barShown)
        .sheet(item: $sheet) { which in
            if which == .phoneDetails {
                if list.indices.contains(selection), case .phone(let photo) = list[selection] {
                    PhoneDetailsSheet(item: photo, reason: notInFotela(photo)) { sheet = nil }
                        .presentationDetents([.medium, .large])
                }
            } else if let current {
                sheetContent(which, item: current)
            }
        }
        .sheet(item: $asking) { face in
            if let current, let thumbnails {
                FaceQuestionSheet(asset: current.id, face: face, people: people,
                                  thumbnails: thumbnails) { given in
                    answer(face, given)
                }
            }
        }
        .onChange(of: position) {
            if let position, let index = list.firstIndex(where: { $0.id == position }), index != selection {
                selection = index
            }
        }
        .task(id: list.indices.contains(selection) ? list[selection].id : "") { await link() }
        .task(id: facesKey) { await loadFaces() }
        .confirmationDialog("Move this item to the trash?", isPresented: $confirmTrash, titleVisibility: .visible) {
            Button("Move to trash", role: .destructive) {
                if list.indices.contains(selection), case .server(let item) = list[selection] { trash(item) }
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
            if let client { ShareOriginalsSheet(client: client, items: [item]) { sheet = nil } }
        case .details:
            if let state {
                DetailsSheet(state: state, item: item, onClose: { sheet = nil }, faces: facesHere)
                    .presentationDetents([.medium, .large])
            }
        case .album:
            if let state {
                AddToAlbumSheet(state: state, assets: [item.id]) { sheet = nil }
            }
        case .phoneDetails:
            EmptyView()
        }
    }

    // MARK: Chrome

    private func topBar(_ entry: ViewerEntry) -> some View {
        HStack(spacing: 10) {
            Button { dismiss() } label: {
                Image(systemName: "chevron.left").font(.system(size: 18, weight: .semibold))  // fixed: an icon inside a fixed 44-pt circle
                    .frame(width: 44, height: 44)
            }
            .glassEffect(.regular.interactive(), in: Circle())
            .accessibilityLabel("Back to photos")

            VStack(spacing: 1) {
                if case .phone(let photo) = entry, let date = photo.asset.creationDate {
                    Text(date.formatted(Date.FormatStyle().weekday(.wide).day().month(.wide)))
                        .scaledFont(15, weight: .semibold)
                    Text(date.formatted(Date.FormatStyle().year()) + " · " + date.formatted(date: .omitted, time: .shortened))
                        .monospacedDigit().scaledFont(13)
                        .foregroundStyle(.white.opacity(0.65))
                } else if case .server(let item) = entry, let captured = item.captured, let date = Dates.wallClock(captured) {
                    Text(Dates.format(date, Date.FormatStyle().weekday(.wide).day().month(.wide)))
                        .scaledFont(15, weight: .semibold)
                    Text("\(captured.prefix(4)) · \(captured.dropFirst(11).prefix(5))")
                        .monospacedDigit().scaledFont(13)
                        .foregroundStyle(.white.opacity(0.65))
                } else {
                    Text("No date").scaledFont(15, weight: .semibold)
                }
            }
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity)

            if !facesHere.isEmpty {
                Button {
                    boxesShown.toggle()
                    ViewerFaces.shown = boxesShown
                } label: {
                    Image(systemName: "person.fill.viewfinder").font(.system(size: 18, weight: .semibold))  // fixed: an icon inside a fixed 44-pt circle
                        .frame(width: 44, height: 44)
                }
                .glassEffect(.regular.interactive(), in: Circle())
                .foregroundStyle(boxesShown ? Palette.accent : .white)
                .accessibilityLabel(boxesShown ? "Hide faces" : "Show faces")
                .accessibilityAddTraits(boxesShown ? [.isSelected] : [])
            }

            if album != nil && canWrite, case .server(let item) = entry {
                Menu {
                    Button("Remove from album", role: .destructive) { removeFromAlbum(item) }
                } label: {
                    Image(systemName: "ellipsis").font(.system(size: 18, weight: .semibold))  // fixed: an icon inside a fixed 44-pt circle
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

    private func bottomBar(_ entry: ViewerEntry) -> some View {
        HStack {
            if case .phone(let photo) = entry {
                barButton(preparing ? "hourglass" : "square.and.arrow.up", "Share") { sharePhone(photo) }
                    .disabled(preparing)
            } else {
                barButton("square.and.arrow.up", "Share") { sheet = .share }
            }
            if state != nil, let item = current {
                let fav = favourites[item.id] ?? item.favorite
                if canWrite {
                    barButton(fav ? "heart.fill" : "heart", "Favourite", pressed: fav) { setFavourite(item, !fav) }
                }
                barButton("info.circle", "Details") { sheet = .details }
                if canWrite {
                    barButton("rectangle.stack.badge.plus", "Add to album") { sheet = .album }
                    if case .server = entry {
                        barButton("trash", "Move to trash") { confirmTrash = true }
                    }
                }
            } else if case .phone(let photo) = entry, state == nil || lookups[photo.id] != nil {
                // Offered once the server has been asked, so a photo it has does not show the
                // phone's details first and then fotela's.
                barButton("info.circle", "Details") { sheet = .phoneDetails }
            }
        }
        .padding(.horizontal, 8)
        .frame(minHeight: 62)
        // A bar of icons grows with the text size only up to the largest standard size, as the
        // system's toolbars do: five icons stay apart at the accessibility sizes.
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
        .frame(maxWidth: .infinity)
        .glassEffect(.regular, in: Capsule())
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
    }

    private func barButton(_ symbol: String, _ label: String, pressed: Bool? = nil, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol).scaledFont(20)
                .frame(minWidth: 44, minHeight: 44)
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
        guard let current, facesOf == current.id else { return [] }
        return faces
    }

    /// The item shown and the library's state: read the faces again for either, and again once an
    /// answer has reached the server.
    private var facesKey: String {
        "\(current?.id ?? "")/\(state?.generation ?? 0)"
    }

    private func loadFaces() async {
        guard facesAllowed, let state, let slug = state.slug, let client, let item = current else {
            faces = []
            return
        }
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
            guard mark == answers, current?.id == item.id else { return }
            // Nothing is asked about a photo in the trash: only the faces already named show.
            faces = shownFaces(faces: detail.faces ?? [], writer: canWrite && detail.trashedAt == nil)
        } catch {
            // A read cancelled by a swipe says nothing about the photo shown now.
            if error is CancellationError || (error as? URLError)?.code == .cancelled { return }
            guard current?.id == item.id else { return }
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

    // MARK: Pages

    /// The gap between two pictures while one slides in.
    private static let gap: CGFloat = 20

    /// One page per item, side by side, moved a whole page at a time. Each page is as wide as the
    /// screen plus the gap, the gap on its trailing side and off screen while it rests. Only the
    /// pages next to the one shown hold a picture; the others keep their size but are empty, so
    /// what a page holds never moves the pages while a finger is on them.
    private var pager: some View {
        GeometryReader { proxy in
            let width = proxy.size.width
            ScrollView(.horizontal) {
                LazyHStack(spacing: 0) {
                    ForEach(Array(list.enumerated()), id: \.element.id) { index, _ in
                        HStack(spacing: 0) {
                            Group {
                                if abs(index - selection) <= 1 {
                                    page(index)
                                } else {
                                    Color.black
                                }
                            }
                            .frame(width: width)
                            Color.black.frame(width: Self.gap)
                        }
                        .frame(width: width + Self.gap)
                    }
                }
                .scrollTargetLayout()
            }
            .scrollTargetBehavior(.paging)
            .scrollPosition(id: $position)
            .scrollIndicators(.hidden)
            .frame(width: width + Self.gap)
            .frame(width: width, alignment: .leading)
        }
        .ignoresSafeArea()
    }

    @ViewBuilder private func page(_ index: Int) -> some View {
        let isCurrent = index == selection
        let shownFaces = isCurrent && boxesShown ? facesHere : []
        switch list[index] {
        case .server(let item):
            if let client, let thumbnails {
                ViewerPage(item: item, client: client, thumbnails: thumbnails, isCurrent: isCurrent,
                           faces: shownFaces, writer: canWrite, onAsk: { asking = $0 },
                           onTap: { withAnimation { barShown.toggle() } }, onDismiss: { dismiss() })
            }
        case .phone(let photo):
            PhonePage(item: photo, isCurrent: isCurrent, faces: shownFaces, writer: canWrite,
                      onAsk: { asking = $0 }, onTap: { withAnimation { barShown.toggle() } },
                      onDismiss: { dismiss() })
        }
    }

    /// Reads the server's copy of the phone's photo shown: the asset the event log names, or, for a
    /// file the log names no asset for (found already there, or older than sync), the one `has`
    /// names now. A copy that is gone, in the trash,
    /// or on another server leaves the bar with Share only.
    private func link() async {
        guard list.indices.contains(selection), case .phone(let photo) = list[selection], linked[photo.id] == nil
        else { return }
        guard let client else {
            if state != nil { lookups[photo.id] = .unknown }
            return
        }
        let outcome: PhoneLink.Outcome
        if let id = links[photo.syncKey] {
            outcome = .found(id)
        } else if marks?.unsynced(photo) ?? false {
            outcome = .absent
        } else {
            outcome = await PhoneLink.lookUp(photo)
        }
        guard !Task.isCancelled else { return }
        switch outcome {
        case .found(let id):
            do {
                let detail = try await client.asset(id)
                if detail.trashedAt == nil {
                    linked[photo.id] = detail.item
                } else {
                    lookups[photo.id] = .trashed
                }
            } catch {
                if Task.isCancelled { return }
                lookups[photo.id] = FamilyWords.status(error) == 404 ? .absent : .unknown
            }
        case .absent: lookups[photo.id] = .absent
        case .unknown: lookups[photo.id] = .unknown
        }
    }

    /// Why fotela has no copy of a phone photo shown.
    private func notInFotela(_ photo: PhoneItem) -> PhoneDetailsSheet.Reason {
        guard let marks else { return .syncOff }
        if marks.unsynced(photo) { return .waiting }
        // Sync is set up but its library could not be read, as when the server is not reached.
        guard state != nil else { return .unknown }
        switch lookups[photo.id] {
        case .trashed: return .trashed
        case .absent:
            if let cutoff = marks.cutoff, (photo.asset.creationDate ?? .distantPast) <= cutoff { return .before(cutoff) }
            return .gone
        case .unknown, nil: return .unknown
        }
    }

    /// The phone's file as the phone shows it, to the system share sheet.
    private func sharePhone(_ photo: PhoneItem) {
        preparing = true
        Task {
            defer { preparing = false }
            do {
                phoneFiles = [try await PhoneImages.exportFile(photo.asset)]
                phoneSharing = true
            } catch {
                problem = "The file could not be read: \(error.localizedDescription)"
            }
        }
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
        } else {
            if selection >= list.count { selection = list.count - 1 }
            position = list[selection].id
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
        self.init(entries: items.map(ViewerEntry.server), start: start, client: client, thumbnails: thumbnails,
                  state: state, album: album, facesAllowed: facesAllowed)
    }

    /// The viewer over the phone's photos, starting at `start`. `state`: the library sync sends to,
    /// nil while sync is not set up; `links`: the server's asset id of the phone's files, by their
    /// key in the event log; `marks`: which photos sync has not sent yet.
    @MainActor
    init(phone items: [PhoneItem], start: Int, state: LibraryState?, links: [String: String], marks: SyncMarks?) {
        self.init(entries: items.map(ViewerEntry.phone), start: start, client: state?.client,
                  thumbnails: state?.thumbnails, state: state, album: nil, facesAllowed: true, links: links,
                  marks: marks)
    }
}
