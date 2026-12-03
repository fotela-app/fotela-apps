import SwiftUI

/// The library on the server, newest first, read online.
struct PhotosTab: View {
    let model: AppModel
    let state: LibraryState
    @State private var accountOpen = false

    @State private var libraries: [LibraryInfo] = []
    @State private var problem: String?
    @State private var loadedOnce = false
    @State private var thumbnails: Thumbnails?
    @AppStorage("photos.slug") private var chosen = ""

    private var client: LibraryClient? {
        guard let s = model.settings, let token = Token.load() else { return nil }
        return LibraryClient(base: s.server, token: token)
    }

    private var slug: String? {
        if libraries.contains(where: { $0.slug == chosen }) { return chosen }
        if let backup = model.settings?.slug, libraries.contains(where: { $0.slug == backup }) { return backup }
        return libraries.first?.slug
    }

    var body: some View {
        NavigationStack {
            content
                .navigationTitle("Photos")
                .toolbar {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button { accountOpen = true } label: { Avatar(name: state.accountName ?? model.settings?.login ?? "?") }
                            .accessibilityLabel("Account and backup")
                    }
                    if libraries.count >= 2, let slug, let current = libraries.first(where: { $0.slug == slug }) {
                        ToolbarItem(placement: .topBarTrailing) {
                            Menu(current.name) {
                                ForEach(libraries, id: \.slug) { l in
                                    Button { chosen = l.slug } label: {
                                        if l.slug == slug { Label(l.name, systemImage: "checkmark") } else { Text(l.name) }
                                    }
                                }
                            }
                        }
                    }
                }
        }
        .task(id: model.settings) { await loadLibraries() }
        .sheet(isPresented: $accountOpen) { AccountSheet(model: model, state: state) }
    }

    @ViewBuilder private var content: some View {
        if let client, let slug, let thumbnails {
            // A new device id (after logging in again) means a new token: the timeline starts again with it.
            TimelineView(slug: slug, client: client, thumbnails: thumbnails).id([slug, model.settings?.deviceID ?? ""])
        } else if client == nil {
            note("Log in on the Backup tab.", red: false)
        } else if let problem {
            note(problem, red: true)
        } else if loadedOnce {
            note("This account has no library to show.", red: false)
        } else {
            ProgressView()
        }
    }

    private func note(_ text: String, red: Bool) -> some View {
        Text(text).foregroundStyle(red ? Color.red : Color.secondary).multilineTextAlignment(.center).padding()
    }

    private func loadLibraries() async {
        guard let client else {
            libraries = []
            thumbnails = nil
            return
        }
        do {
            libraries = try await client.libraries().filter { ["reader", "writer", "owner"].contains($0.level) }
            thumbnails = Thumbnails(client: client)
            problem = nil
        } catch {
            problem = TimelineModel.message(error)
        }
        loadedOnce = true
    }
}
