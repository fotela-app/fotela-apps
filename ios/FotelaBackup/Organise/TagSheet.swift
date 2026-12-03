import SwiftUI

/// Adds a tag (typed, or one of the library's) to `assets`.
struct TagSheet: View {
    let state: LibraryState
    let assets: [String]
    /// Called after the change went through, or on Cancel.
    let onDone: () -> Void

    @State private var tags: [TagCount] = []
    @State private var text = ""
    @State private var sending = false
    @State private var problem: String?
    @FocusState private var focused: Bool

    private var trimmed: String { text.trimmingCharacters(in: .whitespacesAndNewlines) }

    private var shown: [TagCount] {
        if trimmed.isEmpty {
            return Array(tags.sorted { $0.count > $1.count }.prefix(20))
        }
        let candidates = tags.map { Candidate(kind: .tag, key: $0.name, label: $0.name, count: $0.count) }
        let found = search(query: trimmed, candidates: candidates)
        return found.tags.map { TagCount(name: $0.candidate.key, count: $0.candidate.count) }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack {
                        TextField("Tag", text: $text)
                            .focused($focused)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .submitLabel(.done)
                            .onSubmit { Task { await add(trimmed) } }
                        if sending { ProgressView() }
                        Button("Add") { Task { await add(trimmed) } }
                            .disabled(trimmed.isEmpty || sending)
                    }
                    if let problem { Text(problem).foregroundStyle(Palette.danger) }
                }
                if !shown.isEmpty {
                    Section {
                        ForEach(shown, id: \.name) { tag in
                            Button { Task { await add(tag.name) } } label: {
                                HStack {
                                    Text(tag.name).foregroundStyle(Palette.ink)
                                    Spacer()
                                    Text("\(tag.count)").font(.footnote).foregroundStyle(Palette.muted)
                                }
                            }
                            .disabled(sending)
                        }
                    }
                }
            }
            .navigationTitle("Add a tag")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { onDone() } }
            }
            .task(id: state.generation) { await load() }
            .onAppear { focused = true }
        }
        .presentationDetents([.medium])
    }

    private func load() async {
        guard let client = state.client, let slug = state.slug else { return }
        do {
            tags = try await client.tags(slug: slug)
        } catch {
            problem = LibraryState.message(error)
        }
    }

    private func add(_ tag: String) async {
        guard !tag.isEmpty, !sending else { return }
        sending = true
        problem = nil
        do {
            _ = try await Changes.apply(.tagAdd(assets: assets, tag: tag), state: state)
            onDone()
        } catch {
            problem = LibraryState.message(error)
            sending = false
        }
    }
}
