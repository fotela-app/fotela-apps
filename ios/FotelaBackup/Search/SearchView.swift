import SwiftUI

/// Search. Where the server lists the feature `search`, the photos nearest to the words come first
/// (`PhotoResults`, as the web page's search panel); the names of tags, albums and months that match
/// follow, found on the phone as typed: the names are read once for the library viewed, and the
/// core's `search(query:candidates:)` finds what matches. A server without the feature gets the
/// names alone.
struct SearchView: View {
    let state: LibraryState
    /// Kept by the app, so that the words stay while another tab is looked at.
    @Binding var query: String
    /// Leaves Search for the tab chosen before it: the tab bar is hidden here, the field in its place.
    let close: () -> Void

    @FocusState private var typing: Bool
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    @State private var candidates: [Candidate] = []
    @State private var albumCovers: [String: TimelineItem] = [:]
    @State private var found = Found(tags: [], albums: [], months: [], bestTag: nil)
    @State private var problem: String?
    /// Whether the server finds photos by describing them; nil until it has been asked.
    @State private var canSearch: Bool?
    /// The words photos are searched for: what is typed once it has rested, or at once on Search.
    @State private var words = ""
    @State private var filters = SearchFilters(from: nil, to: nil, person: nil, favorite: false)

    /// How long the words rest before photos are searched for, as on the page.
    private static let pause = Duration.milliseconds(500)

    var body: some View {
        NavigationStack {
            List {
                if let problem {
                    Text(problem).foregroundStyle(Palette.danger)
                }
                if canSearch == true {
                    PhotoResults(state: state, words: words, filters: $filters)
                    if !query.trimmingCharacters(in: .whitespaces).isEmpty {
                        results
                    }
                } else if query.trimmingCharacters(in: .whitespaces).isEmpty {
                    Text("Find tags, albums and months by name.").foregroundStyle(Palette.muted)
                } else if found.tags.isEmpty && found.albums.isEmpty && found.months.isEmpty {
                    Text("Nothing is named “\(query)”. Search looks at the names of tags, albums and months.")
                        .foregroundStyle(Palette.muted)
                } else {
                    results
                }
            }
            .scrollContentBackground(.hidden)
            .background(Palette.bg)
            .navigationTitle("Search")
            .toolbarTitleDisplayMode(.inlineLarge)
            // The field and a close button take the tab bar's place, at the bottom.
            .toolbar(.hidden, for: .tabBar)
            .safeAreaInset(edge: .bottom) { field }
        }
        .task(id: "\(state.slug ?? "") \(state.generation)") { await load() }
        // Asked apart from the names, so that names that cannot be read leave photo search alone.
        .task(id: "\(state.slug ?? "") \(state.generation) features") {
            guard let client = state.client else { canSearch = false; return }
            if let can = try? await client.canSearch() { canSearch = can } else if canSearch == nil { canSearch = false }
        }
        .onChange(of: query) { _, new in found = search(query: new, candidates: candidates) }
        .task(id: query) {
            guard query != words else { return }
            // Emptied words clear the photos at once; others wait until typing rests.
            if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                try? await Task.sleep(for: Self.pause)
            }
            if !Task.isCancelled { words = query }
        }
    }

    private var field: some View {
        HStack(spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").foregroundStyle(Palette.muted).accessibilityHidden(true)
                // A field shrinks its words to fit: at the accessibility sizes the hint is one word.
                TextField(dynamicTypeSize.isAccessibilitySize ? "Search" : (canSearch == true ? "Search photos" : "Search tags, albums and dates"),
                          text: $query)
                    .scaledFont(17)
                    .focused($typing)
                    .submitLabel(.search)
                    .onSubmit { words = query }
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)
                if !query.isEmpty {
                    Button { query = "" } label: { Image(systemName: "xmark").scaledFont(13, weight: .semibold) }
                        .foregroundStyle(Palette.muted)
                        .frame(minWidth: 44, minHeight: 44)
                        .accessibilityLabel("Clear")
                }
            }
            .padding(.leading, 16)
            .frame(minHeight: 50)
            .glassEffect(.regular.interactive(), in: Capsule())
            Button(action: close) { Image(systemName: "xmark").scaledFont(17, weight: .semibold) }
                .buttonStyle(.glass).buttonBorderShape(.circle).controlSize(.large)
                .accessibilityLabel("Close search")
        }
        .padding(.horizontal, 16).padding(.bottom, 8)
    }

    @ViewBuilder private var results: some View {
        if !found.tags.isEmpty {
            Section {
                ForEach(found.tags, id: \.self) { match in
                    NavigationLink {
                        CollectionView(state: state, title: match.candidate.label, filter: .tag(name: match.candidate.key))
                    } label: {
                        resultLabel(match) {
                            Image(systemName: "tag").foregroundStyle(Palette.muted).accessibilityHidden(true)
                        }
                    }
                }
            } header: {
                Text("Tags")
            }
        }
        if !found.albums.isEmpty {
            Section {
                ForEach(found.albums, id: \.self) { match in
                    NavigationLink {
                        AlbumView(state: state, albumId: match.candidate.key)
                    } label: {
                        resultLabel(match) {
                            AlbumCover(item: albumCovers[match.candidate.key], thumbnails: state.thumbnails, corner: 8)
                                .frame(width: 44)
                                .accessibilityHidden(true)
                        }
                    }
                }
            } header: {
                Text("Albums")
            }
        }
        if !found.months.isEmpty {
            Section {
                ForEach(found.months, id: \.self) { match in
                    NavigationLink {
                        MonthView(state: state, month: match.candidate.key)
                    } label: {
                        resultLabel(match) {
                            Image(systemName: "calendar").foregroundStyle(Palette.muted).accessibilityHidden(true)
                        }
                    }
                }
            } header: {
                Text("Months")
            }
        }
        if let tag = found.bestTag {
            Section {
                HStack {
                    Text("Tagged “\(tag)”").scaledFont(17, weight: .semibold).foregroundStyle(Palette.ink)
                    Spacer()
                    NavigationLink("See all") {
                        CollectionView(state: state, title: tag, filter: .tag(name: tag))
                    }
                    .foregroundStyle(Palette.accent)
                }
                .listRowSeparator(.hidden)
                TagPreview(state: state, tag: tag)
                    .listRowInsets(EdgeInsets(top: 0, leading: 8, bottom: 8, trailing: 8))
                    .listRowSeparator(.hidden)
            }
        }
    }

    /// One result: its icon, the label with the typed part in bold, and the count muted at the right.
    private func resultLabel<Icon: View>(_ match: Match, @ViewBuilder icon: () -> Icon) -> some View {
        HStack(spacing: 12) {
            icon()
                .frame(width: 44, alignment: .leading)
            Text(highlighted(match))
                .foregroundStyle(Palette.ink)
            Spacer()
            Text(match.candidate.count.formatted())
                .foregroundStyle(Palette.muted)
                .monospacedDigit()
        }
    }

    /// The label with the matched part in bold. The core counts the range in UTF-16 units.
    private func highlighted(_ match: Match) -> AttributedString {
        let label = match.candidate.label
        guard let range = Range(NSRange(location: Int(match.start), length: Int(match.length)), in: label) else {
            return AttributedString(label)
        }
        var bold = AttributedString(String(label[range]))
        bold.font = .body.weight(.semibold)
        var out = AttributedString(String(label[..<range.lowerBound]))
        out += bold
        out += AttributedString(String(label[range.upperBound...]))
        return out
    }

    /// Reads the names of the library viewed: its tags, albums and months.
    private func load() async {
        guard let client = state.client, let slug = state.slug else {
            candidates = []
            found = search(query: query, candidates: candidates)
            return
        }
        do {
            async let tags = client.tags(slug: slug)
            async let albums = client.albums(slug: slug)
            async let months = client.months(slug: slug)
            let (t, a, m) = try await (tags, albums, months)
            let built: [Candidate] = t.map { Candidate(kind: .tag, key: $0.name, label: $0.name, count: $0.count) }
                + a.map { Candidate(kind: .album, key: $0.albumId, label: $0.title, count: $0.count) }
                + m.map { Candidate(kind: .month, key: $0.month, label: Dates.monthTitle($0.month), count: $0.count) }
            candidates = built
            albumCovers = Dictionary(a.compactMap { album in album.cover.map { (album.albumId, $0) } },
                                     uniquingKeysWith: { first, _ in first })
            found = search(query: query, candidates: candidates)
            problem = nil
        } catch {
            guard !Task.isCancelled else { return }
            problem = LibraryState.message(error)
        }
    }
}

/// The first pictures of the best tag, as rows. Tapping one opens the viewer over them.
private struct TagPreview: View {
    let state: LibraryState
    let tag: String

    @State private var items: [TimelineItem]?
    @State private var problem: String?
    @State private var width: CGFloat = 0
    @State private var opened: Opened?

    private struct Opened: Identifiable { let id = UUID(); let items: [TimelineItem]; let start: Int }

    var body: some View {
        VStack(spacing: 0) {
            if let problem {
                Text(problem).foregroundStyle(Palette.danger)
            } else if let items, let thumbnails = state.thumbnails, width > 0 {
                LazyVStack(spacing: PictureRows.gap) {
                    PictureRows(items: items, width: width, thumbnails: thumbnails) { item in
                        if let index = items.firstIndex(where: { $0.id == item.id }) {
                            opened = Opened(items: items, start: index)
                        }
                    }
                }
            } else {
                ProgressView().frame(maxWidth: .infinity)
            }
        }
        .frame(maxWidth: .infinity)
        .readWidth($width)
        .task(id: "\(state.slug ?? "") \(state.generation) \(tag)") { await load() }
        .fullScreenCover(item: $opened) { o in
            if let viewer = ViewerView(items: o.items, start: o.start, state: state) { viewer }
        }
    }

    /// The first twelve pictures of the tag. `.task(id:)` cancels a load for a tag that is no longer shown.
    private func load() async {
        guard let client = state.client, let slug = state.slug else { return }
        items = nil
        problem = nil
        do {
            let all = try await client.collection(slug: slug, filter: .tag(name: tag))
            items = Array(all.prefix(12))
        } catch {
            guard !Task.isCancelled else { return }
            problem = LibraryState.message(error)
        }
    }
}
