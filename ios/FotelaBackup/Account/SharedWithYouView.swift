import SwiftUI

/// The libraries and albums others share with this account: what is new, and Leave.
struct SharedWithYouView: View {
    let state: LibraryState

    @Environment(\.dismiss) private var dismiss
    @State private var lists: SharedLists?
    @State private var problem: String?
    @State private var leaving: Leaving?
    @State private var refused: String?

    /// What a person asked to leave, until they confirm.
    private struct Leaving: Identifiable {
        var id: String
        var name: String
        var library: Bool
    }

    var body: some View {
        List {
            if let problem { Section { Text(problem).foregroundStyle(Palette.danger) } }
            if let lists {
                if lists.libraries.isEmpty && lists.albums.isEmpty {
                    Section {
                        Text(state.administrator ? "An administrator sees every library already." : "Nothing is shared with you yet.")
                            .foregroundStyle(Palette.muted)
                    }
                }
                if !lists.libraries.isEmpty {
                    Section("Libraries") {
                        ForEach(lists.libraries, id: \.slug) { library in
                            Button { state.choose(library.slug); dismiss() } label: { libraryRow(library) }
                                .swipeActions { leaveButton(library.slug, library.name, library: true) }
                                .contextMenu { leaveButton(library.slug, library.name, library: true) }
                        }
                    }
                }
                if !lists.albums.isEmpty {
                    Section("Albums") {
                        ForEach(lists.albums, id: \.albumId) { album in
                            NavigationLink { AlbumView(state: state, albumId: album.albumId) } label: { SharedAlbumLine(state: state, album: album) }
                                .swipeActions { leaveButton(album.albumId, album.title, library: false) }
                                .contextMenu { leaveButton(album.albumId, album.title, library: false) }
                        }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle("Shared with you")
        .navigationBarTitleDisplayMode(.inline)
        .confirmationDialog(leaving.map { "Leave \($0.name)?" } ?? "",
                            isPresented: Binding(get: { leaving != nil }, set: { if !$0 { leaving = nil } }),
                            titleVisibility: .visible) {
            if let leaving {
                Button("Leave", role: .destructive) { leave(leaving) }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("It is no longer shown to you. The person who shared it can share it again.")
        }
        .alert(refused ?? "", isPresented: Binding(get: { refused != nil }, set: { if !$0 { refused = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text("Choose another library for sync first, then leave this one.")
        }
        .task(id: state.generation) { await load(markSeen: true) }
        .refreshable { await state.refresh() }
    }

    private func libraryRow(_ library: SharedLibrary) -> some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 1) {
                Text(library.name).font(.system(size: 17, weight: .semibold)).foregroundStyle(Palette.ink)
                Text(library.level == "writer" ? "Can add" : "Can view").font(.system(size: 14)).foregroundStyle(Palette.muted)
            }
            Spacer(minLength: 0)
            if library.new { NewDot() }
        }
        .contentShape(Rectangle())
    }

    private func leaveButton(_ id: String, _ name: String, library: Bool) -> some View {
        Button(role: .destructive) {
            if library, !mayLeaveLibrary(slug: id, syncSlug: Settings.load()?.slug) {
                refused = "This phone syncs to \(name)"
            } else {
                leaving = Leaving(id: id, name: name, library: library)
            }
        } label: {
            Label("Leave", systemImage: "rectangle.portrait.and.arrow.right")
        }
        // The app's tint would otherwise colour the swipe action green.
        .tint(Palette.danger)
    }

    private func leave(_ what: Leaving) {
        guard let client = state.client else { return }
        Task {
            do {
                if what.library { try await client.leaveLibrary(what.id) } else { try await client.leaveAlbum(what.id) }
                problem = nil
                await load(markSeen: false)
                state.changed()
            } catch {
                problem = LibraryState.message(error)
                await load(markSeen: false)
            }
        }
    }

    private func load(markSeen: Bool) async {
        guard let client = state.client else { return }
        do {
            let read = try await client.sharedLists()
            lists = read
            problem = nil
            // The dots stay for this visit: the server is told once, after the list is shown.
            if markSeen, anyNew(lists: read) { try? await client.sharedSeen() }
        } catch {
            problem = LibraryState.message(error)
        }
    }
}

/// The small mark on what is new.
private struct NewDot: View {
    var body: some View {
        Circle().fill(Palette.accent).frame(width: 8, height: 8).accessibilityLabel("New")
    }
}

/// One album shared with this account: a rounded cover, the title and the count.
private struct SharedAlbumLine: View {
    let state: LibraryState
    let album: SharedAlbum
    @State private var image: UIImage?

    var body: some View {
        HStack(spacing: 12) {
            ZStack {
                Palette.tile
                if let image { Image(uiImage: image).resizable().scaledToFill() }
            }
            .frame(width: 44, height: 44)
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(album.title).font(.system(size: 17, weight: .semibold)).foregroundStyle(Palette.ink)
                Text(DayHeading.items(Int(album.count))).font(.system(size: 14)).foregroundStyle(Palette.muted)
            }
            Spacer(minLength: 0)
            if album.new { NewDot() }
        }
        .task(id: album.cover?.id) {
            guard let cover = album.cover, let thumbnails = state.thumbnails else { return }
            image = await thumbnails.image(for: cover, edge: 256)
        }
    }
}
