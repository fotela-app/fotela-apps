import Observation
import SwiftUI

/// One block of the timeline as the list draws it: a day read from the server, with its heading
/// and its justified rows; or a month not read yet, under the month's name, as a block of about
/// the height it will have.
struct TimelineSection: Identifiable {
    let id: String
    /// "YYYY-MM", or `TimelineModel.undatedKey`.
    let month: String
    let title: String
    let count: Int
    /// Empty while the month is not read.
    let items: [TimelineItem]
    /// Each row's cells index into `items`. Empty while the month is not read.
    let rows: [Row]
    /// The block's height while the month is not read.
    let estimate: CGFloat

    var read: Bool { !rows.isEmpty }
}

/// One month as the list draws it: its days once read, or the one block standing for it. The list
/// is a list of months, each a list of days, so that finding a place walks the months and then the
/// days of one month, not every day read.
struct TimelineMonth: Identifiable {
    /// "YYYY-MM", or `TimelineModel.undatedKey`.
    let id: String
    let sections: [TimelineSection]
}

/// A place in the timeline: a section's heading, one of its rows, or the block standing for a month
/// not read. What the scroll view keeps in place, reports at the top and scrolls to.
struct TimelineSpot: Hashable {
    let section: String
    /// The row's index, or `heading` or `waiting`.
    let row: Int

    static let heading = -1
    /// Not the id of the first row it turns into: the list would keep drawing the block in its place.
    static let waiting = -2
}

/// What the timeline has read: the months, and the days of each month read so far, laid out for
/// the width of the screen once when they arrive rather than every time they are drawn.
@MainActor
@Observable
final class TimelineModel {
    let slug: String
    let client: LibraryClient
    private(set) var months: [MonthCount] = []
    private(set) var undatedCount: UInt64 = 0
    /// What the list draws, in order: every month, as its days once read.
    private(set) var blocks: [TimelineMonth] = []
    /// Bumped whenever `blocks` is made again, as when a month is read.
    private(set) var revision = 0
    var problem: String?
    /// Bumped by every reload, so a month that arrives for an older one is dropped.
    @ObservationIgnored private var generation = 0
    @ObservationIgnored private var loaded: [String: [TimelineItem]] = [:]
    @ObservationIgnored private var laidOut: [String: [TimelineSection]] = [:]
    /// What stands for each month until it is read, made once for the months and the width.
    @ObservationIgnored private var waiting: [String: TimelineSection] = [:]
    @ObservationIgnored private var loading: Set<String> = []
    @ObservationIgnored private var width: CGFloat = 0
    nonisolated static let undatedKey = "undated"

    init(slug: String, client: LibraryClient) {
        self.slug = slug
        self.client = client
    }

    /// Every month key with its count, in timeline order, the undated last.
    private var keys: [(key: String, count: Int)] {
        months.map { ($0.month, Int($0.count)) } + (undatedCount > 0 ? [(Self.undatedKey, Int(undatedCount))] : [])
    }

    /// Every item read so far, in timeline order.
    var items: [TimelineItem] { keys.flatMap { loaded[$0.key] ?? [] } }

    func reload() async {
        generation += 1
        loaded = [:]
        laidOut = [:]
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
        makeWaiting()
        rebuild()
    }

    /// The width to lay the rows out for. A new width lays out again every month read.
    func setWidth(_ new: CGFloat) {
        guard new != width else { return }
        width = new
        for (key, items) in loaded { laidOut[key] = Self.layout(key: key, items: items, width: new) }
        makeWaiting()
        rebuild()
    }

    /// Reads a month and the months on either side of it, each at most once.
    func load(around key: String) {
        let all = keys
        guard let at = all.firstIndex(where: { $0.key == key }) else { return }
        for i in max(at - 1, 0)...min(at + 1, all.count - 1) { load(all[i].key) }
    }

    /// Page after page while the server says there is more, laid out off the main thread.
    private func load(_ key: String) {
        guard width > 0, loaded[key] == nil, loading.insert(key).inserted else { return }
        let mine = generation
        let (client, slug, width) = (client, slug, width)
        Task {
            do {
                let (items, sections) = try await Self.fetch(client: client, slug: slug, key: key, width: width)
                guard mine == generation else { return }
                loaded[key] = items
                laidOut[key] = width == self.width ? sections : Self.layout(key: key, items: items, width: self.width)
                rebuild()
            } catch {
                guard mine == generation else { return }
                loading.remove(key)
                problem = LibraryState.message(error)
            }
        }
    }

    private nonisolated static func fetch(client: LibraryClient, slug: String, key: String,
                                          width: CGFloat) async throws -> ([TimelineItem], [TimelineSection]) {
        var all: [TimelineItem] = []
        var after: String?
        while true {
            let page = key == undatedKey
                ? try await client.undated(slug: slug, after: after)
                : try await client.page(slug: slug, month: key, after: after)
            all += page.items
            guard page.more, let next = page.next else { break }
            after = next
        }
        return (all, layout(key: key, items: all, width: width))
    }

    /// A month's items as days, each with its heading and justified rows. The first day keeps the
    /// month's id, the one the block standing for it had, so a place held there (where the scrubber
    /// lands) stays on screen when the month is read.
    private nonisolated static func layout(key: String, items: [TimelineItem], width: CGFloat) -> [TimelineSection] {
        let rowHeight = rowHeightFor(width: Double(width))
        return groupByDay(items: items).enumerated().map { index, group in
            TimelineSection(
                id: index == 0 ? key : "\(key)/\(index)", month: key,
                title: group.day.map { Dates.dayTitle($0) } ?? "No date", count: group.items.count,
                items: group.items,
                rows: justify(aspects: group.items.map(\.aspect), width: Double(width), rowHeight: rowHeight,
                              gap: Double(PictureRows.gap)),
                estimate: 0)
        }
    }

    /// The section with this id, found in its month.
    func section(_ id: String) -> TimelineSection? {
        let month = id.split(separator: "/", maxSplits: 1).first.map(String.init) ?? id
        return blocks.first { $0.id == month }?.sections.first { $0.id == id }
    }

    private func makeWaiting() {
        let rowHeight = rowHeightFor(width: Double(width))
        waiting = Dictionary(uniqueKeysWithValues: keys.map { key, count in
            (key, TimelineSection(
                id: key, month: key,
                title: key == Self.undatedKey ? "No date" : Dates.monthTitle(key), count: count,
                items: [], rows: [],
                // About three pictures to a row.
                estimate: ceil(Double(count) / 3) * (rowHeight + Double(PictureRows.gap))))
        })
    }

    private func rebuild() {
        blocks = width > 0
            ? keys.map { key, _ in TimelineMonth(id: key, sections: laidOut[key] ?? waiting[key].map { [$0] } ?? []) }
            : []
        revision += 1
    }
}

/// The library's pictures by day, newest first, in one list: each month read when it comes near
/// the screen, the day at the top named in a heading that stays while its rows go by.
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
    /// Where the list is: the place at the top of the screen, which the scroll view keeps in place
    /// when a month above it is read and changes height.
    @State private var position = ScrollPosition(idType: TimelineSpot.self)
    @State private var topMonth: String?
    @State private var scrolling = false
    @State private var hide: Task<Void, Never>?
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
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0, pinnedViews: [.sectionHeaders]) {
                header.padding(.bottom, 2)
                if let problem = model.problem {
                    VStack(spacing: 8) {
                        Text(problem).font(.system(size: 15)).foregroundStyle(Palette.danger).multilineTextAlignment(.center)
                        Button("Try again") { Task { await model.reload() } }.buttonStyle(.wideSoft)
                    }
                    .padding(16)
                }
                ForEach(model.blocks) { block in
                    ForEach(block.sections) { section in
                        Section {
                            if section.read {
                                ForEach(section.rows.indices, id: \.self) { index in
                                    PictureRow(row: section.rows[index], items: section.items, width: width,
                                               thumbnails: thumbnails, selection: selection) { open($0) }
                                        .padding(.bottom, PictureRows.gap)
                                        .id(TimelineSpot(section: section.id, row: index))
                                }
                            } else {
                                Palette.tile.opacity(0.4)
                                    .frame(height: section.estimate)
                                    .id(TimelineSpot(section: section.id, row: TimelineSpot.waiting))
                                    .onAppear { model.load(around: section.month) }
                            }
                        } header: {
                            DayHeading(title: section.title, count: section.count)
                                .padding(.top, 10).padding(.bottom, 8)
                                .background(Palette.bg)
                                .id(TimelineSpot(section: section.id, row: TimelineSpot.heading))
                        }
                    }
                }
            }
            .scrollTargetLayout()
            .frame(maxWidth: .infinity, alignment: .leading)
            .readScrollWidth($width)
        }
        .scrollPosition($position, anchor: .top)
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
            } else if !scrolling {
                scrolling = true
            }
        }
        .overlay(alignment: .trailing) {
            if model.months.count >= 2 {
                MonthScrubber(months: model.months.map(\.month), current: topMonth, visible: scrolling) { key in
                    guard let first = model.blocks.first(where: { $0.id == key })?.sections.first else { return }
                    position.scrollTo(id: TimelineSpot(section: first.id, row: TimelineSpot.heading), anchor: .top)
                }
                .padding(.top, topInset + 8)
                .padding(.bottom, 60)
            }
        }
        .overlay(alignment: .bottom) {
            if selection.on { SelectionBar(state: state, selection: selection, items: model.items) }
        }
        .onChange(of: width, initial: true) { model.setWidth(width) }
        .onChange(of: position.viewID(type: TimelineSpot.self)) { noteTop() }
        .onChange(of: model.revision) { noteTop() }
        .task(id: "\(state.generation)/\(slug)") { await model.reload() }
        .refreshable { await state.refresh() }
        .fullScreenCover(item: $opened) { o in
            if let viewer = ViewerView(items: o.items, start: o.start, state: state) { viewer }
        }
    }

    /// The month and the day at the top, written only when they change.
    private func noteTop() {
        let section: TimelineSection?
        if let top = position.viewID(type: TimelineSpot.self) {
            // A place no longer in the list leaves what was noted until the next one.
            guard let found = model.section(top.section) else { return }
            section = found
        } else {
            section = model.blocks.first?.sections.first
        }
        let month = section.map(\.month).flatMap { $0 == TimelineModel.undatedKey ? nil : $0 }
        if topMonth != month { topMonth = month }
        let ids = section?.items.map(\.id) ?? []
        if topDay != ids { topDay = ids }
    }

    private func open(_ item: TimelineItem) {
        let all = model.items
        guard let start = all.firstIndex(where: { $0.id == item.id }) else { return }
        opened = Opened(items: all, start: start)
    }
}
