import Observation
import SwiftUI
import UIKit

/// Which pictures are picked while selecting. One per screen that selects.
@MainActor
@Observable
final class Selection {
    var on = false
    private(set) var ids: Set<String> = []

    var count: Int { ids.count }
    func contains(_ id: String) -> Bool { ids.contains(id) }
    func toggle(_ id: String) { if ids.remove(id) == nil { ids.insert(id) } }
    func add(_ more: [String]) { ids.formUnion(more) }
    func start() { on = true; ids = [] }
    func end() { on = false; ids = [] }
}

/// Pictures in justified rows, as the web page lays them out: every full row exactly `width` wide,
/// each picture at its own width ÷ height. Put it inside a `LazyVStack(spacing: PictureRows.gap)`
/// (rows are lazy there); give it the width to fill (see `readScrollWidth`).
struct PictureRows: View {
    nonisolated static let gap: CGFloat = 3

    let items: [TimelineItem]
    let width: CGFloat
    let thumbnails: Thumbnails
    /// While `selection.on`, a tap picks instead of opening.
    var selection: Selection? = nil
    /// Thumbnails of assets in the trash (`?trash=1`).
    var trash = false
    let open: (TimelineItem) -> Void

    var body: some View {
        let rows = justify(aspects: items.map(\.aspect), width: Double(width),
                           rowHeight: rowHeightFor(width: Double(width)), gap: Double(Self.gap))
        ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
            PictureRow(row: row, items: items, width: width, thumbnails: thumbnails, selection: selection,
                       trash: trash, open: open)
        }
    }
}

/// One justified row: each picture at the place and width the layout gave it.
struct PictureRow: View {
    let row: Row
    /// What the row's cells index into.
    let items: [TimelineItem]
    let width: CGFloat
    let thumbnails: Thumbnails
    var selection: Selection? = nil
    var trash = false
    let open: (TimelineItem) -> Void

    var body: some View {
        ZStack(alignment: .topLeading) {
            ForEach(row.cells, id: \.index) { cell in
                let item = items[Int(cell.index)]
                Tile(item: item, thumbnails: thumbnails, selection: selection, trash: trash)
                    .frame(width: cell.width, height: row.height)
                    .contentShape(Rectangle())
                    .onTapGesture {
                        if let selection, selection.on { selection.toggle(item.id) } else { open(item) }
                    }
                    .offset(x: cell.x)
            }
        }
        .frame(width: width, height: row.height, alignment: .topLeading)
    }
}

/// One picture: its thumbnail cropped to the cell, a video's length, a favourite's heart, and the
/// pick circle while selecting.
struct Tile: View {
    let item: TimelineItem
    let thumbnails: Thumbnails
    var selection: Selection? = nil
    var trash = false
    @State private var image: UIImage?

    private var selecting: Bool { selection?.on ?? false }
    private var picked: Bool { selection?.contains(item.id) ?? false }

    var body: some View {
        // One already in memory is drawn at once, rather than after the load below hops back.
        let image = self.image ?? thumbnails.cached(for: item, edge: 256, trash: trash)
        Palette.tile
            .overlay {
                if let image {
                    Image(uiImage: image).resizable().scaledToFill()
                        .clipShape(RoundedRectangle(cornerRadius: picked ? 6 : 0))
                        .scaleEffect(picked ? 0.86 : 1)
                } else if !item.thumb {
                    Text(item.name ?? "").font(.caption2).foregroundStyle(Palette.muted)
                        .multilineTextAlignment(.center).padding(4)
                }
            }
            .clipped()
            .overlay(alignment: .topLeading) {
                if selecting {
                    ZStack {
                        Circle().fill(picked ? Palette.accent : Color.black.opacity(0.18))
                        Circle().strokeBorder(.white, lineWidth: 2)
                        if picked { Image(systemName: "checkmark").font(.system(size: 11, weight: .bold)).foregroundStyle(Palette.onAccent) }  // fixed: the check mark in the selection circle
                    }
                    .frame(width: 22, height: 22).padding(6)
                } else if item.favorite {
                    Image(systemName: "heart.fill").font(.system(size: 14)).foregroundStyle(.white)  // fixed: drawn over a thumbnail
                        .shadow(color: .black.opacity(0.6), radius: 2, y: 1).padding(6)
                }
            }
            .overlay(alignment: .bottomTrailing) {
                if let ms = item.durationMs {
                    Text(Self.duration(ms)).font(.system(size: 12, weight: .semibold)).monospacedDigit()  // fixed: drawn over a thumbnail
                        .foregroundStyle(.white).shadow(color: .black.opacity(0.6), radius: 3, y: 1)
                        .padding(.trailing, 6).padding(.bottom, 5)
                }
            }
            .overlay(alignment: .topTrailing) {
                if item.liveVideo && !selecting {
                    Image(systemName: "livephoto").font(.caption).foregroundStyle(.white)
                        .shadow(color: .black.opacity(0.6), radius: 2).padding(6)
                }
            }
            .animation(.snappy(duration: 0.18), value: picked)
            .accessibilityElement()
            .accessibilityLabel(item.name ?? "Photo")
            .accessibilityAddTraits(picked ? [.isButton, .isSelected] : .isButton)
            .task(id: "\(item.id)/\(item.version)/\(trash)") {
                let loaded = await thumbnails.image(for: item, edge: 256, trash: trash)
                // A cancelled load must not overwrite what the next one already set.
                if !Task.isCancelled { self.image = loaded }
            }
    }

    static func duration(_ ms: UInt64) -> String {
        let s = Int(ms / 1000)
        return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String(format: "%d:%02d", s / 60, s % 60)
    }
}

extension View {
    /// Keeps `width` equal to this view's width.
    func readWidth(_ width: Binding<CGFloat>) -> some View {
        onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width.wrappedValue = $0 }
    }

    /// Keeps `width` equal to the visible width of the scroll view this view is in (its own width
    /// when in none). Not the content's own width: rows sized to that keep the content as wide, so
    /// once wider than the screen it would never come back and the right-hand pictures stay cut off.
    func readScrollWidth(_ width: Binding<CGFloat>) -> some View {
        onGeometryChange(for: CGFloat.self) { $0.bounds(of: .scrollView)?.width ?? $0.size.width } action: {
            width.wrappedValue = $0
        }
    }
}
