import SwiftUI

/// The photos guests added to an album and that wait for a writer: let in, leave out, or add all.
struct WaitingView: View {
    let state: LibraryState
    let albumId: String

    @Environment(\.dismiss) private var dismiss
    @State private var assets: [WaitingAsset] = []
    @State private var problem: String?
    @State private var width: CGFloat = 0
    @State private var selection = Selection()
    @State private var leaving = false
    @State private var loaded = false

    private struct Group: Identifiable { let id: String; let guest: String; let items: [TimelineItem] }

    private var groups: [Group] {
        var order: [String] = []
        var by: [String: [WaitingAsset]] = [:]
        for a in assets {
            if by[a.guestName] == nil { order.append(a.guestName) }
            by[a.guestName, default: []].append(a)
        }
        return order.map { Group(id: $0, guest: $0, items: waitingItems(assets: by[$0] ?? [])) }
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: PictureRows.gap) {
                if let problem { Text(problem).scaledFont(14).foregroundStyle(Palette.danger).padding(.horizontal, 16).padding(.bottom, 6) }
                if loaded && assets.isEmpty {
                    Text("Nothing is waiting.").foregroundStyle(Palette.muted).padding(16)
                }
                if let thumbnails = state.thumbnails, width > 0 {
                    let all = groups
                    ForEach(all) { group in
                        if all.count > 1 {
                            Text("From \(group.guest)").scaledFont(15, weight: .semibold).foregroundStyle(Palette.ink)
                                .padding(.horizontal, 16).padding(.top, 10).padding(.bottom, 4)
                        }
                        PictureRows(items: group.items, width: width, thumbnails: thumbnails, selection: selection) { item in
                            selection.toggle(item.id)
                        }
                    }
                }
            }
            .readScrollWidth($width)
            .padding(.bottom, 90)
        }
        .background(Palette.bg)
        .navigationTitle("Waiting")
        .navigationBarTitleDisplayMode(.inline)
        .safeAreaInset(edge: .bottom) {
            if !assets.isEmpty {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 10) { actions }
                    VStack(spacing: 10) { actions }
                }
                .buttonStyle(.glass).padding(.bottom, 8)
            }
        }
        .confirmationDialog(selection.count == 1 ? "Leave out this photo?" : "Leave out \(selection.count) photos?",
                            isPresented: $leaving, titleVisibility: .visible) {
            Button("Leave out", role: .destructive) { run(ids: Array(selection.ids), letIn: false) }
        } message: {
            Text(selection.count == 1 ? "It is in the Trash for 30 days." : "They are in the Trash for 30 days.")
        }
        .task(id: state.generation) {
            if !selection.on { selection.start() }
            await load()
        }
    }

    @ViewBuilder private var actions: some View {
        Button { run(ids: assets.map(\.id), letIn: true) } label: { glassLabel("Add all") }
        Button { run(ids: Array(selection.ids), letIn: true) } label: { glassLabel("Let in") }
            .disabled(selection.count == 0)
        Button { leaving = true } label: { glassLabel("Leave out") }
            .disabled(selection.count == 0)
    }

    private func glassLabel(_ text: String) -> some View {
        Text(text).scaledFont(16, weight: .semibold).padding(.horizontal, 8).frame(minHeight: 50)
    }

    private func load() async {
        guard let client = state.client else { return }
        do {
            assets = try await client.waiting(albumId)
            loaded = true
            if assets.isEmpty { dismiss() }
        } catch is CancellationError {
            return
        } catch {
            refuse(error)
        }
    }

    private func refuse(_ error: Error) {
        guard let error = error as? ServerError else { problem = LibraryState.message(error); return }
        switch error.status {
        case 400: problem = "The server did not accept this change."
        case 403:
            problem = "You can no longer add to this album."
            dismiss()
        case 404:
            problem = "The link is no longer there."
            dismiss()
        default: problem = LibraryState.message(error)
        }
    }

    private func run(ids: [String], letIn: Bool) {
        guard let client = state.client, !ids.isEmpty else { return }
        problem = nil
        Task {
            do {
                for start in stride(from: 0, to: ids.count, by: 1000) {
                    let part = Array(ids[start..<min(start + 1000, ids.count)])
                    if letIn { _ = try await client.letIn(albumId, ids: part) }
                    else { _ = try await client.leaveOut(albumId, ids: part) }
                }
                selection.start()
                // A photo let in joins the library's counts: read them again, as a change does.
                await state.refresh()
                await load()
            } catch {
                refuse(error)
                await load()
            }
        }
    }
}
