import SwiftUI

/// What is known about one photo, and what can be changed: who is in it, title, time, camera, file,
/// place, albums, tags.
struct DetailsSheet: View {
    let state: LibraryState
    let item: TimelineItem
    let onClose: () -> Void
    /// The faces of the photo as the viewer has them; only those assigned to a person are listed.
    var faces: [AssetFace] = []

    @State private var detail: AssetDetail?
    @State private var albumTitles: [String: String] = [:]
    @State private var title = ""
    @State private var loaded = false
    @State private var showTime = false
    @State private var showTag = false
    @State private var problem: String?

    private var editable: Bool { state.canWrite && detail?.trashedAt == nil }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    DetailsHeader(onClose: onClose)
                    if let detail {
                        content(detail)
                    } else if loaded {
                        Text("Could not load the details").foregroundStyle(Palette.danger)
                    } else {
                        ProgressView().padding()
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 24)
            }
            .background(Palette.surface)
            .toolbar(.hidden, for: .navigationBar)
            .navigationDestination(for: String.self) { albumId in
                AlbumView(state: state, albumId: albumId)
            }
            .navigationDestination(for: PersonLink.self) { person in
                PersonView(state: state, personId: person.personId)
            }
        }
        .task(id: state.generation) { await load() }
        .sheet(isPresented: $showTime) {
            if let detail {
                ChangeTimeSheet(state: state, asset: item.id, captured: detail.item.captured,
                                offsetMin: detail.capturedOffsetMin) { showTime = false }
                    .presentationDetents([.large])
            }
        }
        .sheet(isPresented: $showTag) {
            TagSheet(state: state, assets: [item.id]) { showTag = false }
        }
        .alert("Something went wrong", isPresented: Binding(get: { problem != nil }, set: { if !$0 { problem = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(problem ?? "")
        }
    }

    @ViewBuilder
    private func content(_ d: AssetDetail) -> some View {
        if let since = d.trashedAt {
            Text("In the trash since \(Self.trashedText(since))")
                .font(.subheadline).foregroundStyle(Palette.muted)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        let named = ViewerPeopleGroup.named(faces)
        if !named.isEmpty {
            ViewerPeopleGroup(asset: item.id, faces: named, thumbnails: state.thumbnails)
        }
        titleField(d)
        let rows = infoRows(d)
        if !rows.isEmpty {
            VStack(spacing: 0) { ForEach(rows.indices, id: \.self) { rows[$0] } }
                .background(Palette.field, in: RoundedRectangle(cornerRadius: 14))
        }
        chips(d)
    }

    private func titleField(_ d: AssetDetail) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("Title").scaledFont(12).foregroundStyle(Palette.muted)
            if editable {
                TextField("Add a title", text: $title)
                    .scaledFont(16)
                    .foregroundStyle(Palette.ink)
                    .submitLabel(.done)
                    .onSubmit { saveTitle(d) }
            } else if let t = d.title, !t.isEmpty {
                Text(t).scaledFont(16).foregroundStyle(Palette.ink)
            } else if d.trashedAt == nil {
                Text("Add a title").scaledFont(16).foregroundStyle(Palette.muted)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 14).padding(.vertical, 10)
        .background(Palette.field, in: RoundedRectangle(cornerRadius: 14))
    }

    // MARK: Rows

    private func infoRows(_ d: AssetDetail) -> [AnyView] {
        var rows: [AnyView] = []
        if let captured = d.item.captured, let date = Dates.wallClock(captured) {
            rows.append(AnyView(cell("calendar") {
                VStack(alignment: .leading, spacing: 1) {
                    Text(Self.timeText(date)).monospacedDigit()
                    Text(Self.offsetText(d.capturedOffsetMin))
                        .monospacedDigit().scaledFont(13).foregroundStyle(Palette.muted)
                }
            } trailing: {
                if editable { Button("Change") { showTime = true }.fontWeight(.semibold) }
            }))
        }
        let camera = Self.cameraText(d.cameraMake, d.cameraModel)
        if !camera.isEmpty {
            rows.append(AnyView(cell("camera") { Text(camera) } trailing: {}))
        }
        let file = d.files.first { $0.role == "original" } ?? d.files.first
        if let name = file?.name ?? d.item.name {
            rows.append(AnyView(cell("doc") {
                VStack(alignment: .leading, spacing: 1) {
                    Text(name)
                    if let sub = Self.fileText(d, file) {
                        Text(sub).monospacedDigit().scaledFont(13).foregroundStyle(Palette.muted)
                    }
                }
            } trailing: {}))
        }
        if let gps = d.gps {
            rows.append(AnyView(DetailsPlaceRow(lat: gps.lat, lon: gps.lon)))
        }
        return rows
    }

    private func cell<C: View, T: View>(_ symbol: String, @ViewBuilder _ main: () -> C,
                                        @ViewBuilder trailing: () -> T) -> some View {
        DetailsRow(symbol: symbol, main: main, trailing: trailing)
    }

    // MARK: Chips

    @ViewBuilder
    private func chips(_ d: AssetDetail) -> some View {
        if !d.albums.isEmpty || !d.tags.isEmpty || editable {
            FlowLayout(spacing: 8) {
                ForEach(d.albums, id: \.self) { id in
                    if let name = albumTitles[id] {
                        NavigationLink(value: id) {
                            Label(name, systemImage: "rectangle.stack")
                                .labelStyle(.titleAndIcon)
                                .chip(background: Palette.tint, foreground: Palette.tintInk)
                        }
                    }
                }
                ForEach(d.tags, id: \.self) { tag in
                    Text(tag)
                        .chip(background: Palette.field, foreground: Palette.ink)
                        .contextMenu {
                            if editable {
                                Button("Remove tag", role: .destructive) { removeTag(tag) }
                            }
                        }
                }
                if editable {
                    Button { showTag = true } label: {
                        Text("Add a tag")
                            .chip(background: .clear, foreground: Palette.muted)
                            .overlay(Capsule().strokeBorder(Palette.line, style: StrokeStyle(lineWidth: 1, dash: [3, 3])))
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    // MARK: Loading and changes

    private func load() async {
        guard let client = state.client else { return }
        do {
            let d = try await client.asset(item.id)
            detail = d
            title = d.title ?? ""
            if !d.albums.isEmpty, let slug = state.slug {
                let albums = try await client.albums(slug: slug)
                albumTitles = Dictionary(albums.map { ($0.albumId, $0.title) }, uniquingKeysWith: { a, _ in a })
            }
        } catch {
            if detail == nil { problem = LibraryState.message(error) }
        }
        loaded = true
    }

    private func saveTitle(_ d: AssetDetail) {
        let text = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard text != (d.title ?? "") else { return }
        Task {
            do {
                try await Changes.apply(text.isEmpty ? .clearTitle(asset: item.id) : .setTitle(asset: item.id, title: text), state: state)
            } catch {
                problem = LibraryState.message(error)
            }
        }
    }

    private func removeTag(_ tag: String) {
        Task {
            do {
                try await Changes.apply(.tagRemove(assets: [item.id], tag: tag), state: state)
            } catch {
                problem = LibraryState.message(error)
            }
        }
    }

    // MARK: Text

    /// The wall-clock time of a date the server wrote as UTC ("7 Jun 2024, 14:03:09").
    static func timeText(_ date: Date) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "d MMM yyyy, HH:mm:ss"
        return f.string(from: date)
    }

    /// "UTC+1, where it was taken", "UTC−3:30, where it was taken", "UTC, where it was taken".
    static func offsetText(_ minutes: Int32?) -> String {
        guard let minutes else { return "Time zone not known" }
        if minutes == 0 { return "UTC, where it was taken" }
        let m = abs(minutes)
        let sign = minutes < 0 ? "\u{2212}" : "+"
        let clock = m % 60 == 0 ? "\(m / 60)" : String(format: "%d:%02d", m / 60, m % 60)
        return "UTC\(sign)\(clock), where it was taken"
    }

    static func cameraText(_ make: String?, _ model: String?) -> String {
        let make = make?.trimmingCharacters(in: .whitespaces) ?? ""
        let model = model?.trimmingCharacters(in: .whitespaces) ?? ""
        if model.isEmpty { return make }
        if make.isEmpty || model.lowercased().hasPrefix(make.lowercased()) { return model }
        return make + " " + model
    }

    private static func fileText(_ d: AssetDetail, _ file: AssetFile?) -> String? {
        var parts: [String] = []
        if let w = d.width, let h = d.height { parts.append("\(w) × \(h)") }
        if let size = file?.size {
            parts.append(ByteCountFormatter.string(fromByteCount: Int64(clamping: size), countStyle: .file))
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    static func placeText(lat: Double, lon: Double) -> String {
        let north = String(format: "%.4f° %@", abs(lat), lat < 0 ? "S" : "N")
        let east = String(format: "%.4f° %@", abs(lon), lon < 0 ? "W" : "E")
        return "\(north), \(east)"
    }

    private static func trashedText(_ text: String) -> String {
        guard let date = Dates.utcText(text) else { return text }
        return date.formatted(Date.FormatStyle(date: .abbreviated, time: .omitted))
    }
}

/// The head of a details sheet: its title and a close button.
struct DetailsHeader: View {
    let onClose: () -> Void

    var body: some View {
        HStack {
            Text("Details").scaledFont(20, weight: .bold).foregroundStyle(Palette.ink)
            Spacer()
            Button(action: onClose) {
                Image(systemName: "xmark").font(.system(size: 14, weight: .semibold))  // fixed: an icon inside a fixed 36-pt circle
                    .frame(width: 36, height: 36)
                    .background(Palette.field, in: Circle())
            }
            .foregroundStyle(Palette.ink)
            .accessibilityLabel("Close details")
        }
        .padding(.top, 16)
        .padding(.leading, 4)
    }
}

/// One line of a details card: an icon, what it says, and an action at the end.
struct DetailsRow<Main: View, Trailing: View>: View {
    let symbol: String
    let main: Main
    let trailing: Trailing

    init(symbol: String, @ViewBuilder main: () -> Main, @ViewBuilder trailing: () -> Trailing) {
        self.symbol = symbol
        self.main = main()
        self.trailing = trailing()
    }

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: symbol).foregroundStyle(Palette.muted).frame(width: 22)
            main.foregroundStyle(Palette.ink).frame(maxWidth: .infinity, alignment: .leading)
            trailing.foregroundStyle(Palette.accent).frame(minHeight: 44)
        }
        .padding(.horizontal, 14).padding(.vertical, 4)
        .frame(minHeight: 48)
    }
}

/// Where a picture was taken, and a way to open it in Maps.
struct DetailsPlaceRow: View {
    let lat: Double
    let lon: Double
    @Environment(\.openURL) private var openURL

    var body: some View {
        DetailsRow(symbol: "mappin.and.ellipse") {
            Text(DetailsSheet.placeText(lat: lat, lon: lon)).monospacedDigit()
        } trailing: {
            Button("Open in Maps") {
                if let url = URL(string: "maps://?ll=\(lat),\(lon)&q=\(lat),\(lon)") { openURL(url) }
            }
            .fontWeight(.semibold)
        }
    }
}

private extension View {
    func chip(background: Color, foreground: Color) -> some View {
        self.scaledFont(14)
            .foregroundStyle(foreground)
            .padding(.horizontal, 12).padding(.vertical, 7)
            .background(background, in: Capsule())
    }
}

/// Children laid out left to right, wrapping onto the next line.
private struct FlowLayout: Layout {
    var spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        arrange(width: proposal.width ?? .infinity, subviews: subviews).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let result = arrange(width: bounds.width, subviews: subviews)
        for (index, origin) in result.origins.enumerated() {
            subviews[index].place(at: CGPoint(x: bounds.minX + origin.x, y: bounds.minY + origin.y), proposal: .unspecified)
        }
    }

    private func arrange(width: CGFloat, subviews: Subviews) -> (size: CGSize, origins: [CGPoint]) {
        var origins: [CGPoint] = []
        var x: CGFloat = 0, y: CGFloat = 0, rowHeight: CGFloat = 0, widest: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > 0, x + size.width > width {
                x = 0; y += rowHeight + spacing; rowHeight = 0
            }
            origins.append(CGPoint(x: x, y: y))
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
            widest = max(widest, x - spacing)
        }
        return (CGSize(width: widest, height: y + rowHeight), origins)
    }
}
