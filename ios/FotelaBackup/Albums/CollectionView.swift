import SwiftUI

/// The pictures of one collection of the library viewed: Favourites, a tag, or No date.
struct CollectionView: View {
    let state: LibraryState
    let title: String
    let filter: Filter

    @State private var items: [TimelineItem] = []
    @State private var loaded = false
    @State private var problem: String?
    @State private var width: CGFloat = 0
    @State private var opened: Opened?

    private struct Opened: Identifiable { let id = UUID(); let start: Int }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: PictureRows.gap) {
                VStack(alignment: .leading, spacing: 4) {
                    if loaded { Text(DayHeading.items(items.count)).monospacedDigit().scaledFont(14).foregroundStyle(Palette.muted) }
                    if let problem { Text(problem).scaledFont(14).foregroundStyle(Palette.danger) }
                }
                .padding(.horizontal, 16).padding(.bottom, 10)
                if let thumbnails = state.thumbnails, width > 0 {
                    PictureRows(items: items, width: width, thumbnails: thumbnails) { item in
                        if let start = items.firstIndex(where: { $0.id == item.id }) { opened = Opened(start: start) }
                    }
                }
            }
            .readScrollWidth($width)
        }
        .background(Palette.bg)
        .navigationTitle(title)
        // Large below the bar, whatever the screen that opened it uses.
        .navigationBarTitleDisplayMode(.large)
        .fullScreenCover(item: $opened) { o in
            if let v = ViewerView(items: items, start: o.start, state: state) { v }
        }
        .task(id: [state.generation.description, state.slug ?? ""]) {
            guard let client = state.client, let slug = state.slug else { return }
            do {
                items = try await client.collection(slug: slug, filter: filter)
                loaded = true
                problem = nil
            } catch {
                problem = LibraryState.message(error)
            }
        }
        .refreshable { await state.refresh() }
    }
}
