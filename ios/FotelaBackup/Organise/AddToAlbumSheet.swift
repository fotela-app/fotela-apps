import SwiftUI

/// Chooses an album (or makes a new one) and adds `assets` to it. PLACEHOLDER: brief 13 builds it.
struct AddToAlbumSheet: View {
    let state: LibraryState
    let assets: [String]
    /// Called after the change went through, or on Cancel.
    let onDone: () -> Void

    var body: some View { Button("Cancel") { onDone() } }
}
