import SwiftUI

/// The library's tags with their counts; a tag opens its pictures.
struct TagsView: View {
    let state: LibraryState
    @State private var tags: [TagCount] = []
    @State private var problem: String?

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                if let problem { Text(problem).foregroundStyle(Palette.danger).padding() }
                ForEach(tags, id: \.name) { tag in
                    NavigationLink { CollectionView(state: state, title: tag.name, filter: .tag(name: tag.name)) } label: {
                        HStack {
                            Image(systemName: "tag").foregroundStyle(Palette.accent).frame(width: 28)
                            Text(tag.name).foregroundStyle(Palette.ink).lineLimit(1)
                            Spacer()
                            Text("\(tag.count.formatted())").foregroundStyle(Palette.muted).monospacedDigit()
                            Image(systemName: "chevron.right").font(.footnote).foregroundStyle(Palette.muted)
                        }
                        .padding(.horizontal, 16).padding(.vertical, 11)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    Divider().padding(.leading, 60)
                }
            }
        }
        .background(Palette.bg)
        .navigationTitle("Tags")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: [state.generation.description, state.slug ?? ""]) {
            guard let client = state.client, let slug = state.slug else { return }
            do { tags = try await client.tags(slug: slug); problem = nil } catch { problem = LibraryState.message(error) }
        }
        .refreshable { await state.refresh() }
    }
}
