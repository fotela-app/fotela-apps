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
    var days: [String: [DayGroup]] = [:]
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
        days = [:]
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
            problem = LibraryState.message(error)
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
                days[key] = groupByDay(items: all)
            } catch {
                guard mine == generation else { return }
                loading.remove(key)
                problem = LibraryState.message(error)
            }
        }
    }
}

/// Where the days on screen are, to tell the topmost one. Not observed: it changes with every scroll frame.
private final class DayFrames {
    struct Entry { var minY: CGFloat; var maxY: CGFloat; var month: String?; var ids: [String] }
    var entries: [String: Entry] = [:]

    func top(below inset: CGFloat) -> Entry? {
        entries.values.filter { $0.maxY > inset }.min { $0.minY < $1.minY }
    }
}

/// The library's pictures by month, each month read when it comes on screen and drawn by day.
struct TimelineView<Header: View>: View {
    let client: LibraryClient
    let thumbnails: Thumbnails
    let state: LibraryState
    let selection: Selection
    /// The ids of the day at the top of the screen, for "Select day".
    @Binding var topDay: [String]
    let header: Header

    @State private var model: TimelineModel
    @State private var opened: Opened?
    @State private var width: CGFloat = 0
    @State private var topInset: CGFloat = 0
    @State private var topMonth: String?
    @State private var scrolling = false
    @State private var hide: Task<Void, Never>?
    @State private var frames = DayFrames()
    private let slug: String

    private struct Opened: Identifiable { let id = UUID(); let items: [TimelineItem]; let start: Int }

    init(slug: String, client: LibraryClient, thumbnails: Thumbnails, state: LibraryState, selection: Selection,
         topDay: Binding<[String]>, @ViewBuilder header: () -> Header) {
        self.slug = slug
        self.client = client
        self.thumbnails = thumbnails
        self.state = state
        self.selection = selection
        _topDay = topDay
        self.header = header()
        _model = State(initialValue: TimelineModel(slug: slug, client: client))
    }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 10) {
                    header
                    if let problem = model.problem {
                        VStack(spacing: 8) {
                            Text(problem).font(.system(size: 15)).foregroundStyle(Palette.danger).multilineTextAlignment(.center)
                            Button("Try again") { Task { await model.reload() } }.buttonStyle(.wideSoft)
                        }
                        .padding(.horizontal, 16)
                    }
                    if width > 0 {
                        ForEach(model.months, id: \.month) { m in
                            section(key: m.month, month: m.month, count: Int(m.count))
                        }
                        if model.undatedCount > 0 {
                            section(key: TimelineModel.undatedKey, month: nil, count: Int(model.undatedCount))
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .readScrollWidth($width)
            }
            .coordinateSpace(.named("timeline"))
            .background(Palette.bg)
            .contentMargins(.bottom, selection.on ? 100 : 0, for: .scrollContent)
            .onGeometryChange(for: CGFloat.self) { $0.safeAreaInsets.top } action: { topInset = $0 }
            .onScrollPhaseChange { _, phase in
                hide?.cancel()
                if phase == .idle {
                    hide = Task {
                        try? await Task.sleep(for: .seconds(1.5))
                        if !Task.isCancelled { scrolling = false }
                    }
                } else {
                    scrolling = true
                }
            }
            .overlay(alignment: .trailing) {
                if model.months.count >= 2 {
                    MonthScrubber(months: model.months.map(\.month), current: topMonth, visible: scrolling) { key in
                        proxy.scrollTo(key, anchor: .top)
                    }
                    .padding(.top, topInset + 8)
                    .padding(.bottom, 60)
                }
            }
            .overlay(alignment: .bottom) {
                if selection.on { SelectionBar(state: state, selection: selection, items: model.items) }
            }
        }
        .task(id: "\(state.generation)/\(slug)") { await model.reload() }
        .refreshable { await state.refresh() }
        .fullScreenCover(item: $opened) { o in
            if let viewer = ViewerView(items: o.items, start: o.start, state: state) { viewer }
        }
    }

    private func section(key: String, month: String?, count: Int) -> some View {
        LazyVStack(alignment: .leading, spacing: 10) {
            if let groups = model.days[key] {
                ForEach(Array(groups.enumerated()), id: \.offset) { _, group in
                    day(group, key: key, month: month)
                }
            } else {
                let rows = ceil(Double(count) / 3)
                Palette.tile.opacity(0.4)
                    .frame(height: rows * (rowHeightFor(width: Double(width)) + Double(PictureRows.gap)))
            }
        }
        .id(key)
        .task(id: model.generation) { model.load(key) }
    }

    private func day(_ group: DayGroup, key: String, month: String?) -> some View {
        let name = "\(key)/\(group.day ?? "")"
        return VStack(alignment: .leading, spacing: 8) {
            DayHeading(title: group.day.map { Dates.dayTitle($0) } ?? "No date", count: group.items.count)
            LazyVStack(spacing: PictureRows.gap) {
                PictureRows(items: group.items, width: width, thumbnails: thumbnails, selection: selection) { open($0) }
            }
        }
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("timeline")) } action: { frame in
            frames.entries[name] = DayFrames.Entry(minY: frame.minY, maxY: frame.maxY, month: month, ids: group.items.map(\.id))
            updateTop()
        }
        .onDisappear {
            frames.entries[name] = nil
            updateTop()
        }
    }

    private func updateTop() {
        let top = frames.top(below: topInset)
        if topMonth != top?.month { topMonth = top?.month }
        let ids = top?.ids ?? []
        if topDay != ids { topDay = ids }
    }

    private func open(_ item: TimelineItem) {
        let all = model.items
        guard let start = all.firstIndex(where: { $0.id == item.id }) else { return }
        opened = Opened(items: all, start: start)
    }
}
