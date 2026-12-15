import SwiftUI

/// Showing an album to people on the server: who it is shown to, the link, and "Send copies to another app".
struct AlbumShareSheet: View {
    let state: LibraryState
    let client: LibraryClient
    let albumId: String
    let items: [TimelineItem]

    @Environment(\.dismiss) private var dismiss
    @State private var album: Album?
    @State private var problem: String?
    @State private var copying = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    HStack {
                        Text("Share this album").scaledFont(20, weight: .bold).foregroundStyle(Palette.ink)
                        Spacer()
                        Button { dismiss() } label: { Image(systemName: "xmark").scaledFont(14, weight: .semibold) }
                            .buttonStyle(.glass).buttonBorderShape(.circle)
                            .accessibilityLabel("Close")
                    }
                    .padding(.bottom, 10)
                    if let problem { Text(problem).scaledFont(14).foregroundStyle(Palette.danger).padding(.bottom, 8) }
                    NavigationLink {
                        AlbumShownToView(state: state, client: client, albumId: albumId)
                    } label: {
                        HStack(spacing: 8) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Shown to").fontWeight(.semibold).foregroundStyle(Palette.ink)
                                Text(shownTo).scaledFont(13).foregroundStyle(Palette.muted)
                                    .multilineTextAlignment(.leading)
                            }
                            Spacer(minLength: 8)
                            Image(systemName: "chevron.right").scaledFont(13, weight: .semibold).foregroundStyle(Palette.muted)
                        }
                        .padding(.horizontal, 16).padding(.vertical, 12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Palette.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    CollectSection(state: state, client: client, albumId: albumId).padding(.top, 18)
                    Button { copying = true } label: {
                        Label("Send copies to another app", systemImage: "square.and.arrow.up").scaledFont(16, weight: .semibold)
                    }
                    .buttonStyle(.wideSoft).padding(.top, 18)
                }
                .padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 24)
            }
            .background(Palette.surface)
            .toolbar(.hidden, for: .navigationBar)
        }
        .presentationDetents([.large])
        .sheet(isPresented: $copying) {
            ShareOriginalsSheet(client: client, items: items) { copying = false }
        }
        .task(id: state.generation) { await load() }
    }

    /// The names the album is shown to: people, then groups.
    private var shownTo: String {
        guard let album, album.shared else { return "Not shown to anyone" }
        let names = album.people.map(\.name) + album.groups.map(\.name)
        return names.isEmpty ? "Not shown to anyone" : names.joined(separator: ", ")
    }

    private func load() async {
        do {
            album = try await client.album(albumId)
            problem = nil
        } catch is CancellationError {
            return
        } catch {
            problem = LibraryState.message(error)
        }
    }
}
