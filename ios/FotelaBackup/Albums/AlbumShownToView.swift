import SwiftUI

/// Who an album is shown to: the switch, the people and the groups. Filled by brief 15.
struct AlbumShownToView: View {
    let state: LibraryState
    let client: LibraryClient
    let albumId: String

    var body: some View {
        Text("Shown to")
    }
}
