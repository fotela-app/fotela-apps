import SwiftUI

/// The pictures of one collection of the library viewed: Favourites, a tag, or No date.
/// PLACEHOLDER: brief 08 builds it.
struct CollectionView: View {
    let state: LibraryState
    let title: String
    let filter: Filter

    var body: some View { Text(title) }
}
