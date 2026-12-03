import SwiftUI

/// A cover picture, rounded, for an album shown to this account.
struct SharedAlbumCover: View {
    let state: LibraryState
    let album: Album
    var size: CGFloat = 44
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Palette.tile
            if let image { Image(uiImage: image).resizable().scaledToFill() }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        .accessibilityHidden(true)
        .task(id: album.cover?.id) {
            guard let cover = album.cover, let thumbnails = state.thumbnails else { return }
            image = await thumbnails.image(for: cover, edge: 256)
        }
    }
}

/// One row: cover, title, how many items.
struct SharedAlbumRow: View {
    let state: LibraryState
    let album: Album

    var body: some View {
        HStack(spacing: 12) {
            SharedAlbumCover(state: state, album: album)
            VStack(alignment: .leading, spacing: 1) {
                Text(album.title).font(.system(size: 17, weight: .semibold)).foregroundStyle(Palette.ink)
                Text(DayHeading.items(Int(album.count))).font(.system(size: 14)).foregroundStyle(Palette.muted)
            }
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
    }
}

/// Every album shown to this account.
struct ShownToYouView: View {
    let state: LibraryState
    let albums: [Album]

    var body: some View {
        List {
            ForEach(albums, id: \.albumId) { album in
                NavigationLink {
                    AlbumView(state: state, albumId: album.albumId)
                } label: {
                    SharedAlbumRow(state: state, album: album)
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle("Shown to you")
        .navigationBarTitleDisplayMode(.inline)
    }
}
