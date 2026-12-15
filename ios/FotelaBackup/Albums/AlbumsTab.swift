import SwiftUI

/// The Albums tab: the People strip when the library finds faces, Favourites and the library's
/// albums as cover cards, then the lists that lead to what is shown to this account, tags,
/// pictures without a date, and the trash.
struct AlbumsTab: View {
    let state: LibraryState

    @State private var favourites: (count: UInt64, cover: TimelineItem?)?
    @State private var albums: [Album] = []
    @State private var sharedCount = 0
    @State private var tagCount = 0
    @State private var problem: String?
    @State private var creating = false
    @State private var newTitle = ""
    /// Whether the library finds faces, and its people: read here, so that nothing of the strip is
    /// laid out when it does not.
    @State private var faces = PeopleFeed()

    private let columns = [GridItem(.flexible(), spacing: 14, alignment: .top), GridItem(.flexible(), spacing: 14, alignment: .top)]

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    if let problem { Text(problem).foregroundStyle(Palette.danger).frame(maxWidth: .infinity, alignment: .leading) }
                    if faces.enabled { PeopleStrip(state: state, feed: faces) }
                    LazyVGrid(columns: columns, spacing: 16) {
                        if let favourites, favourites.count > 0 {
                            NavigationLink { CollectionView(state: state, title: "Favourites", filter: .favorite) } label: {
                                AlbumCard(title: "Favourites", count: favourites.count, cover: favourites.cover,
                                          thumbnails: state.thumbnails, favourites: true)
                            }
                            .buttonStyle(.plain)
                        }
                        ForEach(albums, id: \.albumId) { album in
                            NavigationLink { AlbumView(state: state, albumId: album.albumId) } label: {
                                AlbumCard(title: album.title, count: album.count, cover: album.cover, thumbnails: state.thumbnails,
                                          people: album.shared ? album.people.map(\.name) : [])
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    lists
                }
                .padding(.horizontal, 16).padding(.bottom, 24)
            }
            .background(Palette.bg)
            .navigationTitle("Albums")
            .toolbarTitleDisplayMode(.inlineLarge)
            .toolbar {
                if state.canWrite {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button { newTitle = ""; creating = true } label: { Image(systemName: "plus") }
                            .buttonStyle(.glass).buttonBorderShape(.circle)
                            .accessibilityLabel("New album")
                    }
                }
            }
            .alert("New album", isPresented: $creating) {
                TextField("Title", text: $newTitle)
                Button("Cancel", role: .cancel) {}
                Button("Create") { create() }
            }
            .task(id: [state.generation.description, state.slug ?? ""]) { await load() }
            .task(id: [state.generation.description, state.slug ?? ""]) {
                guard let client = state.client, let slug = state.slug else { return }
                await faces.watch(client: client, slug: slug)
            }
            .refreshable { await state.refresh() }
        }
    }

    private var lists: some View {
        VStack(spacing: 0) {
            if sharedCount > 0 {
                NavigationLink { SharedWithYouView(state: state) } label: { row("person.2", "Shared with you", sharedCount) }
                divider
            }
            NavigationLink { TagsView(state: state) } label: { row("tag", "Tags", tagCount) }
            divider
            NavigationLink { CollectionView(state: state, title: "No date", filter: .undated) } label: {
                row("calendar.badge.exclamationmark", "No date", Int(state.current?.undated ?? 0))
            }
            divider
            NavigationLink { TrashView(state: state) } label: { row("trash", "Trash", Int(state.current?.trashed ?? 0)) }
        }
        .buttonStyle(.plain)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private var divider: some View { Divider().padding(.leading, 52) }

    private func row(_ icon: String, _ title: String, _ count: Int) -> some View {
        HStack(spacing: 12) {
            Image(systemName: icon).scaledFont(18).foregroundStyle(Palette.accent).frame(minWidth: 28)
            Text(title).foregroundStyle(Palette.ink)
            Spacer()
            Text("\(count.formatted())").foregroundStyle(Palette.muted).monospacedDigit()
            Image(systemName: "chevron.right").font(.footnote).foregroundStyle(Palette.muted)
        }
        .padding(.horizontal, 16).padding(.vertical, 13)
        .contentShape(Rectangle())
    }

    private func load() async {
        guard let client = state.client else { return }
        do {
            // Albums shown to this account are there even without a library of its own.
            let shared = try await client.sharedLists()
            sharedCount = shared.libraries.count + shared.albums.count
            guard let slug = state.slug else {
                albums = []
                problem = nil
                return
            }
            albums = try await client.albums(slug: slug)
            tagCount = try await client.tags(slug: slug).count
            let ids = try readIds(json: String(decoding: try await client.get(try collectionIdsPath(slug: slug, filter: .favorite)), as: UTF8.self))
            let first = try readPage(json: String(decoding: try await client.get(
                try collectionPath(slug: slug, filter: .favorite, after: nil, limit: 1)), as: UTF8.self))
            favourites = (UInt64(ids.count), first.items.first)
            problem = nil
        } catch {
            problem = LibraryState.message(error)
        }
    }

    private func create() {
        let title = newTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty else { return }
        Task {
            do {
                try await Changes.apply(.albumCreate(albumId: try Changes.newAlbumId(), title: title), state: state)
                problem = nil
            } catch {
                problem = LibraryState.message(error)
            }
        }
    }
}
