import SwiftUI

/// The library's trash: what is in it by the day it was moved, when each day's items may be removed
/// for good, and one action, restoring. Nothing is deleted for good from here.
struct TrashView: View {
    let state: LibraryState

    @State private var items: [TrashItem] = []
    @State private var loaded = false
    @State private var problem: String?
    @State private var selection = Selection()
    @State private var width: CGFloat = 0
    @State private var opened: TrashItem?
    @State private var busy = false
    @State private var alert: String?

    private struct Group: Identifiable {
        let id: Date
        let items: [TrashItem]
    }

    /// By the local calendar day of `trashedAt`, newest first.
    private var groups: [Group] {
        let calendar = Calendar.current
        let byDay = Dictionary(grouping: items) { calendar.startOfDay(for: Dates.utcText($0.trashedAt) ?? .distantPast) }
        return byDay.keys.sorted(by: >).map { Group(id: $0, items: byDay[$0] ?? []) }
    }

    private var intro: String {
        switch items.count {
        case 0: "The trash is empty."
        case 1: "1 item. It stays here for at least 30 days and can be restored until then; after that it is removed for good when the trash is emptied."
        default: "\(items.count.formatted()) items. They stay here for at least 30 days and can be restored until then; after that they are removed for good when the trash is emptied."
        }
    }

    private var restoreCount: Int { selection.on ? selection.count : items.count }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: PictureRows.gap) {
                Text(loaded ? intro : "")
                    .scaledFont(15).foregroundStyle(Palette.muted)
                    .padding(.horizontal, 16).padding(.bottom, 10)
                if let problem {
                    Text(problem).scaledFont(15).foregroundStyle(Palette.danger).padding(.horizontal, 16)
                }
                if let thumbnails = state.thumbnails {
                    ForEach(groups) { group in
                        DayHeading(title: Self.title(group.id), count: group.items.count, note: Self.note(group.items))
                            .padding(.top, 10).padding(.bottom, 7)
                        PictureRows(items: group.items.map(\.item), width: width, thumbnails: thumbnails,
                                    selection: selection, trash: true) { picked in
                            opened = items.first { $0.item.id == picked.id }
                        }
                    }
                }
            }
            .readScrollWidth($width)
            .padding(.bottom, 20)
        }
        .background(Palette.bg)
        .navigationTitle("Trash")
        // Large below the bar, whatever the screen that opened it uses.
        .navigationBarTitleDisplayMode(.large)
        // The restore button takes the tab bar's place.
        .toolbar(.hidden, for: .tabBar)
        .toolbar {
            if state.canWrite && !items.isEmpty {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(selection.on ? "Done" : "Select") { selection.on ? selection.end() : selection.start() }
                        .buttonStyle(.glass)
                }
            }
        }
        // An inset, not an overlay: the last photos scroll clear of the button however tall the
        // text size makes it.
        .safeAreaInset(edge: .bottom) {
            if state.canWrite && !items.isEmpty {
                Button { Task { await restore(selection.on ? Array(selection.ids) : items.map(\.item.id)) } } label: {
                    Label(restoreCount == 1 ? "Restore 1 photo" : "Restore \(restoreCount.formatted()) photos",
                          systemImage: "arrow.counterclockwise")
                        .scaledFont(17, weight: .semibold)
                        .frame(maxWidth: .infinity, minHeight: 50)
                }
                .buttonStyle(.glass)
                .disabled(busy || (selection.on && selection.count == 0))
                .padding(.horizontal, 16).padding(.bottom, 8)
            }
        }
        .task(id: [state.slug ?? "", String(state.generation)]) { await load() }
        .fullScreenCover(isPresented: Binding(get: { opened != nil }, set: { if !$0 { opened = nil } })) {
            if let entry = opened, let thumbnails = state.thumbnails {
                TrashItemView(entry: entry, thumbnails: thumbnails, canWrite: state.canWrite) { await restore([entry.item.id]) }
            }
        }
        .alert("Could not restore", isPresented: Binding(get: { alert != nil }, set: { if !$0 { alert = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(alert ?? "") }
    }

    private func load() async {
        guard let client = state.client, let slug = state.slug else { return }
        do {
            var all: [TrashItem] = []
            var after: String?
            while true {
                let page = try await client.trash(slug: slug, after: after)
                all += page.items
                guard page.more, let next = page.next else { break }
                after = next
            }
            items = all
            problem = nil
        } catch is CancellationError {
            return
        } catch {
            problem = LibraryState.message(error)
        }
        loaded = true
    }

    /// Restores these, then selecting ends and a full-screen view closes. Errors are shown.
    @discardableResult
    private func restore(_ ids: [String]) async -> Bool {
        guard !ids.isEmpty, !busy else { return false }
        busy = true
        defer { busy = false }
        do {
            _ = try await Changes.apply(.restore(assets: ids), state: state)
            selection.end()
            opened = nil
            return true
        } catch {
            alert = LibraryState.message(error)
            return false
        }
    }

    static func title(_ day: Date, now: Date = .now) -> String {
        let calendar = Calendar.current
        if calendar.isDate(day, inSameDayAs: now) { return "Moved today" }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(day, inSameDayAs: yesterday) {
            return "Moved yesterday"
        }
        return "Moved " + localDay(day, now: now)
    }

    /// "kept until 2 January" for the earliest `keptUntil` of the group.
    static func note(_ group: [TrashItem], now: Date = .now) -> String? {
        let until = group.compactMap { Dates.utcText($0.keptUntil) }.min()
        return until.map { "kept until " + localDay($0, now: now) }
    }

    /// "12 November", with the year only when the day is more than half a year away (a day kept until
    /// early January, seen in December, needs none), in the local calendar.
    static func localDay(_ date: Date, now: Date = .now) -> String {
        var style = Date.FormatStyle().day().month(.wide)
        if abs(date.timeIntervalSince(now)) > 183 * 86_400 { style = style.year() }
        return date.formatted(style)
    }
}
