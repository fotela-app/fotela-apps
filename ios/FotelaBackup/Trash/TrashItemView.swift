// A trashed picture, full screen: its thumbnail, when it was moved and kept until, and restoring.
import SwiftUI

struct TrashItemView: View {
    let entry: TrashItem
    let thumbnails: Thumbnails
    let canWrite: Bool
    /// Restores this picture; the screen closes when it works.
    let restore: () async -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var image: UIImage?

    private var captured: String? {
        entry.item.captured.flatMap { Dates.wallClock($0) }.map {
            Dates.format($0, Date.FormatStyle().day().month(.wide).year().hour().minute())
        }
    }

    private var moved: String {
        let moved = Dates.utcText(entry.trashedAt).map { TrashView.localDay($0) } ?? entry.trashedAt
        let until = Dates.utcText(entry.keptUntil).map { TrashView.localDay($0) } ?? entry.keptUntil
        return "Moved \(moved) · kept until \(until)"
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if let image {
                Image(uiImage: image).resizable().scaledToFit().ignoresSafeArea(edges: .horizontal)
            } else {
                ProgressView().tint(.white)
            }
        }
        .overlay(alignment: .topLeading) {
            Button { dismiss() } label: {
                Image(systemName: "chevron.left").font(.system(size: 17, weight: .semibold)) // fixed: drawn inside the 44-pt button
                    .frame(width: 44, height: 44)
            }
            .buttonStyle(.glass).buttonBorderShape(.circle)
            .accessibilityLabel("Back to trash")
            .padding(.leading, 16).padding(.top, 8)
        }
        .overlay(alignment: .bottom) {
            VStack(spacing: 6) {
                if let captured { Text(captured).scaledFont(15, weight: .semibold) }
                Text(moved).scaledFont(13).opacity(0.8)
                if canWrite {
                    Button { Task { await restore() } } label: {
                        Label("Restore", systemImage: "arrow.uturn.backward")
                            .scaledFont(17, weight: .semibold).padding(.horizontal, 22).frame(minHeight: 50)
                    }
                    .buttonStyle(.glass).padding(.top, 8)
                }
            }
            .foregroundStyle(.white).padding(.bottom, 26)
        }
        .preferredColorScheme(.dark)
        .task { image = await thumbnails.image(for: entry.item, edge: 1440, trash: true) }
    }
}
