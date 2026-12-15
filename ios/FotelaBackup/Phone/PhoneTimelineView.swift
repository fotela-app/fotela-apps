import Photos
import SwiftUI

/// The phone's photos by day, newest first, in one list, as the server's timeline draws its own:
/// justified rows, the day at the top named in a heading that stays, the month label on the right.
struct PhoneTimelineView<Header: View>: View {
    let library: PhoneLibrary
    /// Nil while sync is not set up: nothing is marked.
    let marks: SyncMarks?
    /// What the viewer needs to find a photo's copy on the server: the library sync sends to (nil
    /// while sync is not set up), and the server's asset id of the phone's files.
    let synced: LibraryState?
    let links: [String: String]
    let header: Header

    @State private var opened: Opened?
    @State private var width: CGFloat = 0
    @State private var topInset: CGFloat = 0
    @State private var position = ScrollPosition(idType: TimelineSpot.self)
    @State private var topMonth: String?
    @State private var scrolling = false
    @State private var hide: Task<Void, Never>?

    private struct Opened: Identifiable { let id = UUID(); let start: Int }

    init(library: PhoneLibrary, marks: SyncMarks?, synced: LibraryState?, links: [String: String],
         @ViewBuilder header: () -> Header) {
        self.library = library
        self.marks = marks
        self.synced = synced
        self.links = links
        self.header = header()
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0, pinnedViews: [.sectionHeaders]) {
                header.padding(.bottom, 2)
                ForEach(library.months) { month in
                    ForEach(month.days) { day in
                        Section {
                            ForEach(day.rows.indices, id: \.self) { index in
                                PhoneRow(row: day.rows[index], items: day.items, width: width, marks: marks) { open($0) }
                                    .padding(.bottom, PictureRows.gap)
                                    .id(TimelineSpot(section: day.id, row: index))
                            }
                        } header: {
                            DayHeading(title: day.title, count: day.items.count)
                                .padding(.top, 10).padding(.bottom, 8)
                                .background(Palette.bg)
                                .id(TimelineSpot(section: day.id, row: TimelineSpot.heading))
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
            let keys = library.months.map(\.id).filter { $0 != PhoneLibrary.undatedKey }
            if keys.count >= 2 {
                MonthScrubber(months: keys, current: topMonth, visible: scrolling) { key in
                    guard let first = library.months.first(where: { $0.id == key })?.days.first else { return }
                    position.scrollTo(id: TimelineSpot(section: first.id, row: TimelineSpot.heading), anchor: .top)
                }
                .padding(.top, topInset + 8)
                .padding(.bottom, 60)
            }
        }
        .onChange(of: width, initial: true) { library.setWidth(width) }
        .onChange(of: position.viewID(type: TimelineSpot.self)) { noteTop() }
        .onChange(of: library.revision) { noteTop() }
        .refreshable { library.reload() }
        #if DEBUG
        .onChange(of: library.revision) {
            if ProcessInfo.processInfo.environment["FOTELA_DEBUG_VIEWER"] != nil, opened == nil, !library.items.isEmpty {
                opened = Opened(start: 0)
            }
        }
        #endif
        .fullScreenCover(item: $opened) { o in
            ViewerView(phone: library.items, start: o.start, state: synced, links: links,
                       marks: marks)
        }
    }

    private func noteTop() {
        let day: PhoneDay?
        if let top = position.viewID(type: TimelineSpot.self) {
            guard let found = library.day(top.section) else { return }
            day = found
        } else {
            day = library.months.first?.days.first
        }
        let month = day.map(\.month).flatMap { $0 == PhoneLibrary.undatedKey ? nil : $0 }
        if topMonth != month { topMonth = month }
    }

    private func open(_ item: PhoneItem) {
        guard let start = library.items.firstIndex(of: item) else { return }
        opened = Opened(start: start)
    }
}

/// One justified row of the phone's photos.
private struct PhoneRow: View {
    let row: Row
    let items: [PhoneItem]
    let width: CGFloat
    let marks: SyncMarks?
    let open: (PhoneItem) -> Void

    var body: some View {
        ZStack(alignment: .topLeading) {
            ForEach(row.cells, id: \.index) { cell in
                let item = items[Int(cell.index)]
                PhoneTile(item: item, unsynced: marks?.unsynced(item) ?? false)
                    .frame(width: cell.width, height: row.height)
                    .contentShape(Rectangle())
                    .onTapGesture { open(item) }
                    .offset(x: cell.x)
            }
        }
        .frame(width: width, height: row.height, alignment: .topLeading)
    }
}

/// One of the phone's pictures: its thumbnail, a video's length, a favourite's heart, and a crossed
/// cloud while the server does not have it yet.
private struct PhoneTile: View {
    let item: PhoneItem
    let unsynced: Bool
    @State private var image: UIImage?

    var body: some View {
        let image = self.image ?? PhoneImages.shared.cached(item.asset)
        Palette.tile
            .overlay {
                if let image { Image(uiImage: image).resizable().scaledToFill() }
            }
            .clipped()
            .overlay(alignment: .topLeading) {
                if item.favorite {
                    Image(systemName: "heart.fill").font(.system(size: 14)).foregroundStyle(.white)  // fixed: drawn over a thumbnail
                        .shadow(color: .black.opacity(0.6), radius: 2, y: 1).padding(6)
                }
            }
            .overlay(alignment: .bottomTrailing) {
                if let ms = item.durationMs {
                    Text(Tile.duration(ms)).font(.system(size: 12, weight: .semibold)).monospacedDigit()  // fixed: drawn over a thumbnail
                        .foregroundStyle(.white).shadow(color: .black.opacity(0.6), radius: 3, y: 1)
                        .padding(.trailing, 6).padding(.bottom, 5)
                }
            }
            .overlay(alignment: .topTrailing) {
                HStack(spacing: 6) {
                    if item.live { Image(systemName: "livephoto") }
                    if unsynced { Image(systemName: "icloud.slash") }
                }
                .font(.caption).foregroundStyle(.white)
                .shadow(color: .black.opacity(0.6), radius: 2).padding(6)
            }
            .accessibilityElement()
            .accessibilityLabel((item.durationMs == nil ? "Photo" : "Video") + (unsynced ? ", not synced yet" : ""))
            .accessibilityAddTraits(.isButton)
            .task(id: item.id) {
                let loaded = await PhoneImages.shared.thumbnail(item.asset)
                if !Task.isCancelled { self.image = loaded }
            }
    }
}
