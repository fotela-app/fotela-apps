import SwiftUI

/// One album, by id: from Albums, "Shown to you", search and a photo's details. Sharing and the
/// editing items are there only when the album belongs to the library viewed and the account may write.
struct AlbumView: View {
    let state: LibraryState
    let albumId: String

    @Environment(\.dismiss) private var dismiss
    @State private var album: Album?
    @State private var items: [TimelineItem] = []
    @State private var belongs = false
    @State private var problem: String?
    @State private var width: CGFloat = 0
    @State private var selection = Selection()
    @State private var opened: Opened?
    @State private var sharing = false
    @State private var renaming = false
    @State private var newTitle = ""
    @State private var deleting = false
    @State private var waiting: WaitingSummary?

    private struct Opened: Identifiable { let id = UUID(); let start: Int }

    private var editable: Bool { belongs && state.canWrite }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: PictureRows.gap) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(album?.title ?? "").scaledFont(28, weight: .bold).foregroundStyle(Palette.ink)
                    if album != nil {
                        Text(summary).monospacedDigit().scaledFont(14).foregroundStyle(Palette.muted)
                    }
                    if let waiting, waiting.count > 0, editable {
                        NavigationLink {
                            WaitingView(state: state, albumId: albumId)
                        } label: {
                            HStack(spacing: 4) {
                                Text(Self.waitingLine(waiting)).scaledFont(14, weight: .semibold).foregroundStyle(Palette.accent)
                                Image(systemName: "chevron.right").scaledFont(12, weight: .semibold).foregroundStyle(Palette.accent)
                            }
                        }
                        .padding(.top, 2)
                    }
                    if let problem { Text(problem).scaledFont(14).foregroundStyle(Palette.danger) }
                }
                .padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 10)
                if let thumbnails = state.thumbnails, width > 0 {
                    PictureRows(items: items, width: width, thumbnails: thumbnails, selection: selection) { item in
                        if let start = items.firstIndex(where: { $0.id == item.id }) { opened = Opened(start: start) }
                    }
                }
            }
            .readScrollWidth($width)
            .padding(.bottom, selection.on ? 90 : 0)
        }
        .background(Palette.bg)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.hidden, for: .tabBar)
        .toolbar {
            if editable && !selection.on {
                ToolbarItem(placement: .topBarTrailing) {
                    // The word with the icon: a bar shows a label's icon alone otherwise.
                    Button { sharing = true } label: {
                        Label("Share", systemImage: "person.badge.plus").labelStyle(.titleAndIcon).fontWeight(.semibold)
                    }
                    .buttonStyle(.glass)
                }
                ToolbarSpacer(.fixed, placement: .topBarTrailing)
            }
            if editable {
                ToolbarItem(placement: .topBarTrailing) {
                    if selection.on {
                        Button("Cancel") { selection.end() }
                    } else {
                        Menu {
                            Button("Select", systemImage: "checkmark.circle") { selection.start() }
                            Button("Rename", systemImage: "pencil") { newTitle = album?.title ?? ""; renaming = true }
                            Button("Delete album", systemImage: "trash", role: .destructive) { deleting = true }
                        } label: { Image(systemName: "ellipsis") }
                            .buttonStyle(.glass).buttonBorderShape(.circle)
                            .accessibilityLabel("More actions")
                    }
                }
            }
        }
        .safeAreaInset(edge: .bottom) {
            if selection.on {
                Button { removeSelected() } label: {
                    Label("Remove from album", systemImage: "minus.circle").scaledFont(17, weight: .semibold)
                        .padding(.horizontal, 20).frame(minHeight: 50)
                }
                .buttonStyle(.glass).disabled(selection.count == 0)
                .padding(.bottom, 8)
            }
        }
        .alert("Rename", isPresented: $renaming) {
            TextField("Title", text: $newTitle)
            Button("Cancel", role: .cancel) {}
            Button("Rename") { rename() }
        }
        .confirmationDialog("Delete this album? The photos stay in the library.", isPresented: $deleting, titleVisibility: .visible) {
            Button("Delete album", role: .destructive) { delete() }
        }
        .sheet(isPresented: $sharing) {
            if let client = state.client {
                AlbumShareSheet(state: state, client: client, albumId: albumId, items: items)
            }
        }
        .fullScreenCover(item: $opened) { o in
            // An album shown to this account by someone else says nothing about who is in its
            // photos: `belongs` is false there.
            if let v = ViewerView(items: items, start: o.start, state: state, album: album,
                                  facesAllowed: belongs) { v }
        }
        .task(id: [state.generation.description, state.slug ?? ""]) { await load() }
        .refreshable { await state.refresh() }
    }

    private static func waitingLine(_ w: WaitingSummary) -> String {
        let who = w.guests.joined(separator: ", ")
        return w.count == 1 ? "1 photo from \(who) is waiting" : "\(w.count) photos from \(who) are waiting"
    }

    private var summary: String {
        var parts = [DayHeading.items(items.count)]
        if let span = Self.span(items) { parts.append(span) }
        if let album, album.shared, !album.people.isEmpty {
            parts.append("shown to " + PeopleNames.sentence(album.people.map(\.name)))
        }
        return parts.joined(separator: " · ")
    }

    /// "October 2026", "September – October 2026" or "2025 – 2026" from the dated items; nil with none.
    /// All pages are loaded before the items are shown, so the span is of the whole album.
    static func span(_ items: [TimelineItem]) -> String? {
        let dated = items.compactMap(\.captured).filter { $0.count >= 7 }
        guard let first = dated.min(), let last = dated.max() else { return nil }
        let a = String(first.prefix(7)), b = String(last.prefix(7))
        if a == b { return Dates.monthTitle(a) }
        if a.prefix(4) == b.prefix(4) {
            guard let from = Dates.wallClock(a + "-01T00:00:00") else { return nil }
            return Dates.format(from, Date.FormatStyle().month(.wide)) + " – " + Dates.monthTitle(b)
        }
        return "\(a.prefix(4)) – \(b.prefix(4))"
    }

    private func load() async {
        // An album shown to this account can be read with no library of its own (no slug); only
        // whether it belongs to the library viewed needs one.
        guard let client = state.client else { return }
        do {
            album = try await client.album(albumId)
            items = try await client.albumItems(albumId)
            if let slug = state.slug {
                belongs = try await client.albums(slug: slug).contains { $0.albumId == albumId }
            } else {
                belongs = false
            }
            problem = nil
            if belongs && state.canWrite {
                waiting = waitingSummary(assets: (try? await client.waiting(albumId)) ?? [])
            } else {
                waiting = nil
            }
        } catch is CancellationError {
            return
        } catch {
            problem = LibraryState.message(error)
        }
    }

    private func removeSelected() {
        let ids = Array(selection.ids)
        Task {
            do {
                try await Changes.apply(.albumRemove(albumId: albumId, assets: ids), state: state)
                selection.end()
            } catch {
                problem = LibraryState.message(error)
            }
        }
    }

    private func rename() {
        let title = newTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty else { return }
        Task {
            do { try await Changes.apply(.albumRename(albumId: albumId, title: title), state: state) } catch { problem = LibraryState.message(error) }
        }
    }

    private func delete() {
        Task {
            do {
                try await Changes.apply(.albumDelete(albumId: albumId), state: state)
                dismiss()
            } catch {
                problem = LibraryState.message(error)
            }
        }
    }
}
