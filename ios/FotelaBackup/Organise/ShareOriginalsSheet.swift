import SwiftUI

/// Downloads the originals of `items` and hands them to the system share sheet ("Send copies to
/// another app"). PLACEHOLDER: brief 13 builds it.
struct ShareOriginalsSheet: View {
    let client: LibraryClient
    let items: [TimelineItem]
    let onDone: () -> Void

    var body: some View { Button("Cancel") { onDone() } }
}
