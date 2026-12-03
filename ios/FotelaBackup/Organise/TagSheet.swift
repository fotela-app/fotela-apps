import SwiftUI

/// Adds a tag (typed, or one of the library's) to `assets`. PLACEHOLDER: brief 13 builds it.
struct TagSheet: View {
    let state: LibraryState
    let assets: [String]
    /// Called after the change went through, or on Cancel.
    let onDone: () -> Void

    var body: some View { Button("Cancel") { onDone() } }
}
