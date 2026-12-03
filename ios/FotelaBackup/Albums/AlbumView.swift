import SwiftUI

/// One album, by id: from Albums, "Shown to you", search and a photo's details.
/// PLACEHOLDER: brief 08 builds it.
struct AlbumView: View {
    let state: LibraryState
    let albumId: String

    var body: some View { Text(albumId) }
}
