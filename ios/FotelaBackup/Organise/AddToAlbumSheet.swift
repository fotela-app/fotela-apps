import SwiftUI

/// Chooses an album (or makes a new one) and adds `assets` to it.
struct AddToAlbumSheet: View {
    let state: LibraryState
    let assets: [String]
    /// Called after the change went through, or on Cancel.
    let onDone: () -> Void

    @State private var albums: [Album] = []
    @State private var loaded = false
    @State private var sending: String?
    @State private var problem: String?
    @State private var left: Int?
    @State private var asking = false
    @State private var title = ""

    var body: some View {
        NavigationStack {
            List {
                if let left {
                    Section {
                        Text(left == 1 ? "1 item was no longer in the library."
                                       : "\(left) items were no longer in the library.")
                            .foregroundStyle(Palette.warnInk)
                        Button("OK") { onDone() }
                    }
                }
                if let problem {
                    Section { Text(problem).foregroundStyle(Palette.danger) }
                }
                Section {
                    Button { title = ""; asking = true } label: {
                        HStack(spacing: 12) {
                            Image(systemName: "plus").frame(width: 44, height: 44)
                                .background(Palette.tint, in: RoundedRectangle(cornerRadius: 8))
                                .foregroundStyle(Palette.tintInk)
                            Text("New album…").foregroundStyle(Palette.ink)
                            Spacer()
                            if sending == "" { ProgressView() }
                        }
                    }
                    ForEach(albums, id: \.albumId) { album in
                        Button { Task { await add(to: album.albumId) } } label: {
                            HStack(spacing: 12) {
                                Cover(state: state, item: album.cover)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(album.title).foregroundStyle(Palette.ink)
                                    Text("\(album.count)").font(.footnote).foregroundStyle(Palette.muted)
                                }
                                Spacer()
                                if sending == album.albumId { ProgressView() }
                            }
                        }
                    }
                }
                // Only the choices: the OK above stays tappable once the change went through.
                .disabled(sending != nil || left != nil)
            }
            .navigationTitle("Add to album")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { onDone() } }
            }
            .task(id: state.generation) { await load() }
            .alert("New album…", isPresented: $asking) {
                TextField("Title", text: $title)
                Button("Create") { Task { await create() } }
                Button("Cancel", role: .cancel) {}
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func load() async {
        guard let client = state.client, let slug = state.slug else { return }
        do {
            albums = try await client.albums(slug: slug)
            loaded = true
        } catch {
            problem = LibraryState.message(error)
        }
    }

    private func create() async {
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else { return }
        sending = ""
        problem = nil
        do {
            let id = try Changes.newAlbumId()
            _ = try await Changes.apply(.albumCreate(albumId: id, title: name), state: state)
            let out = try await Changes.apply(.albumAdd(albumId: id, assets: assets), state: state)
            finish(out)
        } catch {
            problem = LibraryState.message(error)
            sending = nil
        }
    }

    private func add(to id: String) async {
        sending = id
        problem = nil
        do {
            let out = try await Changes.apply(.albumAdd(albumId: id, assets: assets), state: state)
            finish(out)
        } catch {
            problem = LibraryState.message(error)
            sending = nil
        }
    }

    private func finish(_ out: [String]) {
        sending = nil
        if out.isEmpty { onDone() } else { left = out.count }
    }
}

/// A 44 pt rounded thumbnail of an album's cover.
private struct Cover: View {
    let state: LibraryState
    let item: TimelineItem?
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Palette.tile
            if let image { Image(uiImage: image).resizable().scaledToFill() }
        }
        .frame(width: 44, height: 44)
        .clipShape(RoundedRectangle(cornerRadius: 8))
        .task(id: item?.id) {
            guard let item, let thumbnails = state.thumbnails else { return }
            image = await thumbnails.image(for: item, edge: 256)
        }
        .accessibilityHidden(true)
    }
}
