import SwiftUI

/// The photos of the library viewed that are nearest to the words, as the web page's search panel
/// shows them: the filters, how many were found and how many search has not looked at yet, the
/// likely matches as square tiles, "Show more" while more of them are to come, then "Show less
/// likely matches" for the rest. Why search cannot be used, when it cannot.
///
/// Rows of the Search list: it is put inside a `List`. The words are never logged.
struct PhotoResults: View {
    let state: LibraryState
    /// The words searched for: what is typed, once it has rested half a second or Search was pressed.
    let words: String
    @Binding var filters: SearchFilters

    @State private var standing: SearchState?
    @State private var people: [NamedPerson] = []
    @State private var items: [TimelineItem] = []
    @State private var next: String?
    @State private var waiting: UInt64 = 0
    /// How many of the search's photos, the first, are likely matches; `nil` counts every one.
    @State private var likely: Int?
    /// Whether the less likely matches were asked for; a new search starts without them.
    @State private var everything = false
    /// The search shown: its words and filters, set once its first page is in.
    @State private var shown: String?
    @State private var loadingMore = false
    @State private var failed: String?
    /// Bumped to ask the same search again from its start (after search moved to another model).
    @State private var restart = 0
    /// Bumped to read the state again (after a search found search off while it is being checked).
    @State private var rewatch = 0
    /// The library whose state `standing` is.
    @State private var watched: String?
    @State private var opened: Opened?

    private struct Opened: Identifiable { let id = UUID(); let start: Int }

    private var trimmed: String { words.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var backwards: Bool { searchDatesBackwards(filters: filters) }
    private var key: String { "\(trimmed)\u{0}\(filters)" }

    var body: some View {
        Section {
            SearchFiltersView(filters: $filters, people: people)
            content
        } header: {
            Text("Photos")
        }
        // The state is read for the library viewed, and again while search is being checked.
        .task(id: "\(state.slug ?? "") \(state.generation)") { await readPeople() }
        .task(id: "\(state.slug ?? "") \(state.generation) \(rewatch)") { await watchState() }
        .task(id: "\(state.slug ?? "") \(state.generation) \(key) \(standing?.ready ?? false) \(restart)") { await search() }
        .fullScreenCover(item: $opened) { o in
            if let viewer = ViewerView(items: shownItems, start: o.start, state: state) { viewer }
        }
    }

    @ViewBuilder private var content: some View {
        if backwards {
            Text("“From” must be before “To”.").foregroundStyle(Palette.danger)
        } else if let standing, !standing.ready {
            VStack(alignment: .leading, spacing: 4) {
                if let reason = standing.reason {
                    Text("Search cannot be used now: \(reason)")
                } else {
                    Text("Search cannot be used now.")
                }
                if state.administrator {
                    Text("An administrator’s settings on fotela’s web page say more, under Search.")
                        .scaledFont(14).foregroundStyle(Palette.muted)
                }
            }
        } else if trimmed.isEmpty {
            Text("Describe what is in the photo: “a birthday cake”, “snow in the mountains”, “海边日落”.")
                .scaledFont(15).foregroundStyle(Palette.muted)
        } else if let failed {
            VStack(alignment: .leading, spacing: 4) {
                Text("The search failed.")
                Text(failed).scaledFont(14).foregroundStyle(Palette.danger)
            }
        } else if shown != key || standing == nil {
            HStack(spacing: 8) {
                ProgressView()
                Text("Searching…").foregroundStyle(Palette.muted)
            }
            .accessibilityElement(children: .combine)
        } else {
            found
        }
    }

    /// How many of the photos are likely matches; every one when the server does not say.
    private var likelyCount: Int { likely ?? Int.max }
    /// The photos shown: the likely ones, and the rest once asked for.
    private var shownItems: [TimelineItem] { everything ? items : Array(items.prefix(likelyCount)) }
    /// More likely matches are still to come.
    private var moreLikely: Bool { !everything && items.count < likelyCount && next != nil }
    /// Photos that are less likely matches are there, or still to come.
    private var lessLikely: Bool { !everything && !moreLikely && (items.count > likelyCount || next != nil) }

    @ViewBuilder private var found: some View {
        let shown = shownItems
        VStack(alignment: .leading, spacing: 4) {
            Text(!shown.isEmpty ? Self.count(shown.count) : lessLikely ? "No close matches." : "No photos match.")
                .monospacedDigit().scaledFont(14).foregroundStyle(Palette.muted)
            if waiting > 0 {
                Text(Self.notSearched(waiting)).monospacedDigit().scaledFont(14).foregroundStyle(Palette.muted)
            }
        }
        if let thumbnails = state.thumbnails {
            let best = Array(shown.prefix(likelyCount))
            if !best.isEmpty { grid(best, from: 0, thumbnails: thumbnails) }
            if shown.count > best.count {
                Text("Less likely matches").scaledFont(15, weight: .semibold)
                    .accessibilityAddTraits(.isHeader)
                grid(Array(shown.dropFirst(best.count)), from: best.count, thumbnails: thumbnails)
            }
        }
        if lessLikely {
            Button {
                everything = true
                if items.count <= likelyCount, next != nil { Task { await showMore() } }
            } label: {
                HStack(spacing: 8) {
                    Text("Show less likely matches")
                    if loadingMore { ProgressView() }
                }
            }
            .disabled(loadingMore)
            .foregroundStyle(Palette.accent)
        } else if next != nil {
            Button {
                Task { await showMore() }
            } label: {
                HStack(spacing: 8) {
                    Text("Show more")
                    if loadingMore { ProgressView() }
                }
            }
            .disabled(loadingMore)
            .foregroundStyle(Palette.accent)
        }
    }

    /// Square tiles; each opens the viewer at its place among the photos shown.
    private func grid(_ list: [TimelineItem], from first: Int, thumbnails: Thumbnails) -> some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 88), spacing: 4)], spacing: 4) {
            ForEach(Array(list.enumerated()), id: \.element.id) { index, item in
                Tile(item: item, thumbnails: thumbnails)
                    .aspectRatio(1, contentMode: .fill)
                    .clipShape(RoundedRectangle(cornerRadius: 4))
                    .contentShape(Rectangle())
                    .onTapGesture { opened = Opened(start: first + index) }
                    .accessibilityAction { opened = Opened(start: first + index) }
            }
        }
        .listRowInsets(EdgeInsets(top: 4, leading: 8, bottom: 4, trailing: 8))
    }

    /// The library's named people, for the Person filter, when it finds faces.
    private func readPeople() async {
        guard let client = state.client, let slug = state.slug else { return }
        people = []
        if let faces = try? await client.facesState(slug: slug), faces.enabled {
            people = (try? await client.namedPeople(slug: slug)) ?? []
        }
    }

    /// Reads whether search can be used. While the model is being checked and search cannot be used
    /// yet, reads it again every five seconds, as the page does: the answer changes without anyone
    /// asking.
    private func watchState() async {
        guard let client = state.client, let slug = state.slug else { return }
        if watched != slug { standing = nil }
        watched = slug
        while !Task.isCancelled {
            do {
                let read = try await client.searchState(slug: slug)
                standing = read
                guard !read.ready, read.checking else { return }
            } catch {
                guard !Task.isCancelled else { return }
                // Not knowing is not "cannot be used": a search is still tried, and says what failed.
                if standing == nil {
                    standing = SearchState(ready: true, reason: nil, checking: false, model: "", speed: "",
                                           progress: SearchProgress(done: 0, total: 0, passedOver: 0, running: false, secondsLeft: nil),
                                           moving: nil)
                }
                return
            }
            try? await Task.sleep(for: .seconds(5))
        }
    }

    /// The first page of the search, once search can be used and there are words.
    private func search() async {
        guard let client = state.client, let slug = state.slug, let standing, standing.ready,
              !trimmed.isEmpty, !backwards else { return }
        let asked = key
        failed = nil
        do {
            let page = try await client.searchPhotos(slug: slug, words: trimmed, filters: filters, after: nil)
            guard !Task.isCancelled else { return }
            items = page.items
            next = page.more ? page.next : nil
            waiting = page.waiting
            likely = page.likely.map { Int(clamping: $0) }
            everything = false
            shown = asked
        } catch {
            guard !Task.isCancelled else { return }
            await failedWith(error, client: client, slug: slug, asked: asked)
        }
    }

    /// The next page, added to the photos shown.
    private func showMore() async {
        guard let client = state.client, let slug = state.slug, let after = next, !loadingMore else { return }
        let asked = key
        loadingMore = true
        defer { loadingMore = false }
        do {
            let page = try await client.searchPhotos(slug: slug, words: trimmed, filters: filters, after: after)
            guard key == asked else { return }
            let have = Set(items.map(\.id))
            items += page.items.filter { !have.contains($0.id) }
            next = page.more ? page.next : nil
        } catch {
            guard key == asked else { return }
            await failedWith(error, client: client, slug: slug, asked: asked)
        }
    }

    /// What a failed search does, by its status and code: search moved to another model, so it is
    /// asked again from its start; search cannot be used now, so the state says why; else the
    /// failure is shown.
    private func failedWith(_ error: Error, client: LibraryClient, slug: String, asked: String) async {
        let server = error as? ServerError
        switch searchFailure(status: UInt16(clamping: server?.status ?? 0), code: server?.code) {
        case .startOver:
            shown = nil
            restart += 1
        case .off:
            // The state says why. If it cannot be read, or still says search can be used (it changed
            // in between), the failure is shown as it is rather than asked again at once.
            if let read = try? await client.searchState(slug: slug), !read.ready {
                standing = read
                if read.checking { rewatch += 1 }
            } else {
                failed = LibraryState.message(error)
                shown = asked
                items = []
                next = nil
            }
        case .notFound, .refused, .other:
            failed = LibraryState.message(error)
            shown = asked
            items = []
            next = nil
        }
    }

    static func count(_ n: Int) -> String { n == 1 ? "1 photo" : "\(n.formatted()) photos" }

    static func notSearched(_ n: UInt64) -> String {
        n == 1
            ? "1 photo is not searched: search has not looked at it yet, or could not read it."
            : "\(n.formatted()) photos are not searched: search has not looked at them yet, or could not read them."
    }
}

/// What a search keeps to besides its words, folded away under "Filters" as on the page: From and To
/// days, a person of the library's faces (when it has named people), and favourites only.
struct SearchFiltersView: View {
    @Binding var filters: SearchFilters
    let people: [NamedPerson]

    @State private var open = false

    var body: some View {
        DisclosureGroup(isExpanded: $open) {
            day("From", \.from)
            day("To", \.to)
            if !people.isEmpty {
                Picker("Person", selection: Binding(get: { filters.person ?? "" },
                                                    set: { filters.person = $0.isEmpty ? nil : $0 })) {
                    Text("Anyone").tag("")
                    ForEach(people, id: \.personId) { person in
                        Text(person.name).tag(person.personId)
                    }
                }
            }
            Toggle("Favourites only", isOn: $filters.favorite)
                .tint(Palette.accent)
        } label: {
            HStack {
                Text("Filters").foregroundStyle(Palette.accent)
                if let set = setCount, set > 0 {
                    Spacer()
                    Text("\(set) on").monospacedDigit().foregroundStyle(Palette.muted)
                }
            }
        }
    }

    private var setCount: Int? {
        [filters.from != nil, filters.to != nil, filters.person != nil, filters.favorite].filter { $0 }.count
    }

    /// A day filter: off, or a day picked. Turning it on starts at today.
    @ViewBuilder private func day(_ title: String, _ path: WritableKeyPath<SearchFilters, String?>) -> some View {
        Toggle(title, isOn: Binding(get: { filters[keyPath: path] != nil },
                                    set: { filters[keyPath: path] = $0 ? Days.text(Date()) : nil }))
            .tint(Palette.accent)
        if let text = filters[keyPath: path], let date = Days.date(text) {
            DatePicker(title, selection: Binding(get: { date }, set: { filters[keyPath: path] = Days.text($0) }),
                       displayedComponents: .date)
                .labelsHidden()
                .accessibilityLabel(title)
        }
    }
}

/// Days written `YYYY-MM-DD`, as the server takes them, in the phone's own calendar day.
private enum Days {
    private static let format: DateFormatter = {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = .current
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    static func text(_ date: Date) -> String { format.string(from: date) }
    static func date(_ text: String) -> Date? { format.date(from: text) }
}
