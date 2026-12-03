import SwiftUI

/// One month of the library viewed, opened from Search: its pictures in justified rows, every page
/// read, titled with the month's name. Tapping a picture opens the viewer over the month.
struct MonthView: View {
    let state: LibraryState
    /// "YYYY-MM".
    let month: String

    @State private var items: [TimelineItem]?
    @State private var problem: String?
    @State private var width: CGFloat = 0
    @State private var opened: Opened?

    private struct Opened: Identifiable { let id = UUID(); let items: [TimelineItem]; let start: Int }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: PictureRows.gap) {
                if let problem {
                    Text(problem).foregroundStyle(Palette.danger).padding()
                } else if let items, let thumbnails = state.thumbnails, width > 0 {
                    PictureRows(items: items, width: width, thumbnails: thumbnails) { item in
                        if let index = items.firstIndex(where: { $0.id == item.id }) {
                            opened = Opened(items: items, start: index)
                        }
                    }
                } else {
                    ProgressView().frame(maxWidth: .infinity).padding()
                }
            }
            .readScrollWidth($width)
            .padding(.horizontal, 8)
        }
        .background(Palette.bg)
        .navigationTitle(Dates.monthTitle(month))
        .navigationBarTitleDisplayMode(.inline)
        .task(id: "\(state.slug ?? "") \(state.generation) \(month)") { await load() }
        .fullScreenCover(item: $opened) { o in
            if let viewer = ViewerView(items: o.items, start: o.start, state: state) { viewer }
        }
    }

    /// Every page of the month, one after another, while the server says there is more.
    private func load() async {
        guard let client = state.client, let slug = state.slug else { return }
        items = nil
        problem = nil
        do {
            var all: [TimelineItem] = []
            var after: String?
            while true {
                let page = try await client.page(slug: slug, month: month, after: after)
                all += page.items
                guard page.more, let next = page.next else { break }
                after = next
            }
            items = all
        } catch {
            guard !Task.isCancelled else { return }
            problem = LibraryState.message(error)
        }
    }
}
