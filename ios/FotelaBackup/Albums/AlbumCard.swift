import SwiftUI

/// A square cover: the album's thumbnail, or the tile colour when it has none.
struct AlbumCover: View {
    let item: TimelineItem?
    let thumbnails: Thumbnails?
    var corner: CGFloat = 14
    @State private var image: UIImage?

    var body: some View {
        Palette.tile
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                if let image { Image(uiImage: image).resizable().scaledToFill() }
            }
            .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
            .task(id: item?.version) {
                guard let item, let thumbnails else { image = nil; return }
                image = await thumbnails.image(for: item, edge: 256)
            }
    }
}

/// How names read: two joined by "and", more with commas and a last "and".
enum PeopleNames {
    static func sentence(_ names: [String]) -> String {
        switch names.count {
        case 0: ""
        case 1: names[0]
        default: names.dropLast().joined(separator: ", ") + " and " + (names.last ?? "")
        }
    }

    /// Short, for a card: up to three names, else the first two and a count.
    static func short(_ names: [String]) -> String {
        if names.count <= 3 { return names.joined(separator: ", ") }
        return names.prefix(2).joined(separator: ", ") + " and \(names.count - 2) others"
    }
}

/// A cover card: the square cover, the title, and a muted line with the count and who it is shown to.
struct AlbumCard: View {
    let title: String
    let count: UInt64
    let cover: TimelineItem?
    let thumbnails: Thumbnails?
    var people: [String] = []
    var favourites = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            AlbumCover(item: cover, thumbnails: thumbnails)
                .overlay(alignment: .bottomLeading) {
                    if favourites {
                        Image(systemName: "heart.fill").font(.system(size: 16)).foregroundStyle(.white) // fixed: drawn over a cover photo
                            .shadow(color: .black.opacity(0.6), radius: 2, y: 1).padding(10)
                    }
                }
            VStack(alignment: .leading, spacing: 1) {
                Text(title).scaledFont(16, weight: .semibold).foregroundStyle(Palette.ink).lineLimit(1)
                HStack(spacing: 4) {
                    Text(people.isEmpty ? "\(count.formatted())" : "\(count.formatted()) ·")
                    if !people.isEmpty {
                        Image(systemName: "person.2").imageScale(.small)
                        Text(PeopleNames.short(people)).lineLimit(1)
                    }
                }
                .monospacedDigit().scaledFont(13).foregroundStyle(Palette.muted)
            }
        }
        .accessibilityElement(children: .combine)
    }
}
