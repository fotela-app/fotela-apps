import Observation
import SwiftUI

/// What the timeline has read: the months, and the pages of each month loaded so far.
@MainActor
@Observable
final class TimelineModel {
    let slug: String
    let client: LibraryClient
    var months: [MonthCount] = []
    var undatedCount: UInt64 = 0
    var loaded: [String: [TimelineItem]] = [:]
    var problem: String?
    private var loading: Set<String> = []
    /// Bumped by every reload, so the sections on screen load again after a refresh.
    private(set) var generation = 0
    static let undatedKey = "undated"

    init(slug: String, client: LibraryClient) {
        self.slug = slug
        self.client = client
    }

    /// Every item loaded so far, in timeline order.
    var items: [TimelineItem] {
        months.flatMap { loaded[$0.month] ?? [] } + (loaded[Self.undatedKey] ?? [])
    }

    func reload() async {
        generation += 1
        loaded = [:]
        loading = []
        let mine = generation
        do {
            let found = try await client.months(slug: slug)
            let info = try await client.libraries().first { $0.slug == slug }
            guard mine == generation else { return }
            months = found
            undatedCount = info?.undated ?? 0
            problem = nil
        } catch {
            guard mine == generation else { return }
            problem = Self.message(error)
        }
    }

    /// Page after page while the server says there is more. Starts at most once per key.
    func load(_ key: String) {
        guard loaded[key] == nil, loading.insert(key).inserted else { return }
        let mine = generation
        Task {
            var all: [TimelineItem] = []
            var after: String?
            do {
                while true {
                    let page = key == Self.undatedKey
                        ? try await client.undated(slug: slug, after: after)
                        : try await client.page(slug: slug, month: key, after: after)
                    all += page.items
                    guard page.more, let next = page.next else { break }
                    after = next
                }
                guard mine == generation else { return }
                loaded[key] = all
            } catch {
                guard mine == generation else { return }
                loading.remove(key)
                problem = Self.message(error)
            }
        }
    }

    static func message(_ error: Error) -> String {
        if let e = error as? ServerError, e.status == 401 { return "The server asks to log in again. Use the Backup tab." }
        return error.localizedDescription
    }
}

struct TimelineView: View {
    let slug: String
    let client: LibraryClient
    let thumbnails: Thumbnails

    @State private var model: TimelineModel
    @State private var opened: Opened?

    private struct Opened: Identifiable { let id = UUID(); let items: [TimelineItem]; let start: Int }

    init(slug: String, client: LibraryClient, thumbnails: Thumbnails) {
        self.slug = slug
        self.client = client
        self.thumbnails = thumbnails
        _model = State(initialValue: TimelineModel(slug: slug, client: client))
    }

    private let columns = [GridItem(.adaptive(minimum: 88), spacing: 2)]

    var body: some View {
        ScrollView {
            if let problem = model.problem {
                Text(problem).foregroundStyle(.red).multilineTextAlignment(.center).padding()
            }
            LazyVStack(spacing: 8, pinnedViews: [.sectionHeaders]) {
                ForEach(model.months, id: \.month) { m in
                    section(key: m.month, title: Self.title(m.month), count: Int(m.count))
                }
                if model.undatedCount > 0 {
                    section(key: TimelineModel.undatedKey, title: "No date", count: Int(model.undatedCount))
                }
            }
        }
        .task { await model.reload() }
        .refreshable { await model.reload() }
        .fullScreenCover(item: $opened) { o in
            ViewerView(items: o.items, start: o.start, client: client, thumbnails: thumbnails)
        }
    }

    private func section(key: String, title: String, count: Int) -> some View {
        Section {
            let items = model.loaded[key]
            LazyVGrid(columns: columns, spacing: 2) {
                if let items {
                    ForEach(items, id: \.id) { item in
                        Button { open(item) } label: { GridCell(item: item, thumbnails: thumbnails) }
                            .buttonStyle(.plain)
                    }
                } else {
                    ForEach(0..<count, id: \.self) { _ in
                        Color(.systemGray5).aspectRatio(1, contentMode: .fit)
                    }
                }
            }
            .task(id: model.generation) { model.load(key) }
        } header: {
            Text(title).font(.headline)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal).padding(.vertical, 6)
                .background(.bar)
        }
    }

    private func open(_ item: TimelineItem) {
        let all = model.items
        guard let start = all.firstIndex(where: { $0.id == item.id }) else { return }
        opened = Opened(items: all, start: start)
    }

    /// "2026-12" as "December 2026".
    static func title(_ month: String) -> String {
        let parts = month.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 2 else { return month }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC") ?? .current
        guard let date = calendar.date(from: DateComponents(year: parts[0], month: parts[1], day: 1)) else { return month }
        return date.formatted(Date.FormatStyle(timeZone: calendar.timeZone).month(.wide).year())
    }
}

private struct GridCell: View {
    let item: TimelineItem
    let thumbnails: Thumbnails
    @State private var image: UIImage?

    var body: some View {
        Color(.systemGray5)
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                if let image {
                    Image(uiImage: image).resizable().scaledToFill()
                } else if !item.thumb {
                    Text(item.name ?? "").font(.caption2).foregroundStyle(.secondary)
                        .multilineTextAlignment(.center).padding(4)
                }
            }
            .clipped()
            .overlay(alignment: .topLeading) {
                if item.liveVideo { Image(systemName: "livephoto").font(.caption).foregroundStyle(.white).shadow(radius: 2).padding(4) }
            }
            .overlay(alignment: .bottomTrailing) {
                if let ms = item.durationMs {
                    Text(Self.duration(ms)).font(.caption2).foregroundStyle(.white).shadow(radius: 2).padding(4)
                }
            }
            .task { image = await thumbnails.image(for: item, edge: 256) }
    }

    static func duration(_ ms: UInt64) -> String {
        let s = Int(ms / 1000)
        return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String(format: "%d:%02d", s / 60, s % 60)
    }
}
