import SwiftUI

/// The albums other people shown to this account: covers, titles and counts.
struct SharedAlbumsView: View {
    let state: LibraryState
    @State private var albums: [Album] = []
    @State private var problem: String?

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                if let problem { Text(problem).foregroundStyle(Palette.danger).padding() }
                ForEach(albums, id: \.albumId) { album in
                    NavigationLink { AlbumView(state: state, albumId: album.albumId) } label: {
                        HStack(spacing: 12) {
                            AlbumCover(item: album.cover, thumbnails: state.thumbnails, corner: 10).frame(width: 56)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(album.title).font(.system(size: 16, weight: .semibold)).foregroundStyle(Palette.ink).lineLimit(1)
                                Text("\(album.count.formatted())").font(.system(size: 13)).foregroundStyle(Palette.muted).monospacedDigit()
                            }
                            Spacer()
                            Image(systemName: "chevron.right").font(.footnote).foregroundStyle(Palette.muted)
                        }
                        .padding(.horizontal, 16).padding(.vertical, 8)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .background(Palette.bg)
        .navigationTitle("Shown to you")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: state.generation) {
            guard let client = state.client else { return }
            do { albums = try await client.shared(); problem = nil } catch { problem = LibraryState.message(error) }
        }
        .refreshable { await state.refresh() }
    }
}
