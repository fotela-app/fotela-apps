/// The glass action bar while selecting, and what each action does with the pictures picked.
import SwiftUI

struct SelectionBar: View {
    let state: LibraryState
    let selection: Selection
    /// Every picture loaded, to find the ones picked.
    let items: [TimelineItem]

    private enum Sheet: String, Identifiable {
        case share, album, tag
        var id: String { rawValue }
    }

    @State private var sheet: Sheet?
    @State private var confirmTrash = false
    @State private var failure: String?

    private var picked: [TimelineItem] { items.filter { selection.contains($0.id) } }
    private var ids: [String] { picked.map(\.id) }
    private var none: Bool { selection.count == 0 }

    var body: some View {
        HStack {
            button("square.and.arrow.up", "Share") { sheet = .share }
            if state.canWrite {
                Spacer(minLength: 0)
                button("rectangle.stack.badge.plus", "Add to album") { sheet = .album }
                Spacer(minLength: 0)
                button("heart", "Favourite") { favourite() }
                Spacer(minLength: 0)
                button("tag", "Add a tag") { sheet = .tag }
                Spacer(minLength: 0)
                button("trash", "Move to trash", tint: Palette.danger) { confirmTrash = true }
            }
        }
        .padding(.horizontal, 9)
        .frame(minHeight: 62)
        // A bar of icons grows with the text size only up to the largest standard size, as the
        // system's toolbars do: five icons stay apart at the accessibility sizes.
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
        .glassEffect(.regular, in: Capsule())
        .padding(.horizontal, 16)
        .padding(.bottom, 26)
        .sheet(item: $sheet) { which in
            switch which {
            case .share:
                if let client = state.client {
                    ShareOriginalsSheet(client: client, items: picked) { sheet = nil }
                }
            case .album:
                AddToAlbumSheet(state: state, assets: ids) { sheet = nil; selection.end() }
            case .tag:
                TagSheet(state: state, assets: ids) { sheet = nil; selection.end() }
            }
        }
        .confirmationDialog("Move \(DayHeading.items(selection.count)) to the trash?",
                            isPresented: $confirmTrash, titleVisibility: .visible) {
            Button("Move to trash", role: .destructive) { trash() }
        } message: {
            Text("They stay in the trash for at least 30 days and can be restored until then.")
        }
        .alert("Something went wrong", isPresented: Binding(get: { failure != nil }, set: { if !$0 { failure = nil } })) {
            Button("OK") {}
        } message: {
            Text(failure ?? "")
        }
    }

    private func button(_ icon: String, _ label: String, tint: Color = Palette.ink, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).scaledFont(19).foregroundStyle(tint)
                .frame(minWidth: 44, minHeight: 44).contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(none)
        .opacity(none ? 0.4 : 1)
        .accessibilityLabel(label)
    }

    private func favourite() {
        let value = !(picked.allSatisfy(\.favorite))
        run(.favoriteSet(assets: ids, value: value))
    }

    private func trash() { run(.trash(assets: ids)) }

    private func run(_ change: Change) {
        Task {
            do {
                _ = try await Changes.apply(change, state: state)
                selection.end()
            } catch {
                failure = LibraryState.message(error)
            }
        }
    }
}
