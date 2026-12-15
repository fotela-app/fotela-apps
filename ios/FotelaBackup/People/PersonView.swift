import SwiftUI

/// One person of the library viewed: their face, name and count, their photos in justified rows,
/// and for who may change the library Select, Rename, Merge into… and Remove person.
struct PersonView: View {
    let state: LibraryState
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    let personId: String

    @Environment(\.dismiss) private var dismiss
    /// The person shown: the one opened, or the one kept after a merge.
    @State private var shownId: String?
    @State private var people: [NamedPerson] = []
    @State private var items: [TimelineItem] = []
    @State private var loaded = false
    @State private var problem: String?
    @State private var width: CGFloat = 0
    @State private var selection = Selection()
    @State private var opened: Opened?
    @State private var merging = false
    @State private var renaming = false
    @State private var newName = ""
    @State private var removing = false
    @State private var linking = false
    /// Removal asked for: the photos are not read again, and the screen is left when it is done.
    @State private var leaving = false

    private struct Opened: Identifiable { let id = UUID(); let start: Int }

    private var id: String { shownId ?? personId }
    private var person: NamedPerson? { people.first { $0.personId == id } }
    private var writer: Bool { state.canWrite }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: PictureRows.gap) {
                header
                if let thumbnails = state.thumbnails, width > 0, !leaving {
                    PictureRows(items: items, width: width, thumbnails: thumbnails, selection: selection) { item in
                        if let start = items.firstIndex(where: { $0.id == item.id }) { opened = Opened(start: start) }
                    }
                }
                if loaded, items.isEmpty, !leaving {
                    Text("No photos of this person.")
                        .scaledFont(15).foregroundStyle(Palette.muted)
                        .padding(.horizontal, 16).padding(.top, 8)
                }
            }
            .readScrollWidth($width)
            .padding(.bottom, selection.on ? 90 : 0)
        }
        .background(Palette.bg)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { toolbar }
        // While picking, the selection bar takes the bottom, as it does in the timeline.
        .toolbar(selection.on ? .hidden : .automatic, for: .tabBar)
        .overlay(alignment: .bottom) {
            if selection.on { SelectionBar(state: state, selection: selection, items: items) }
        }
        .alert("Rename person", isPresented: $renaming) {
            TextField("Name", text: $newName)
            Button("Cancel", role: .cancel) {}
            Button("Rename") { rename() }
        }
        .confirmationDialog(person.map { "Remove \($0.name)?" } ?? "Remove person",
                            isPresented: $removing, titleVisibility: .visible) {
            Button("Remove", role: .destructive) { remove() }
        } message: {
            Text("Their photos stay in the library; their faces are no longer named.")
        }
        .sheet(isPresented: $merging) {
            if let person {
                MergePersonSheet(state: state, person: person, people: people) { kept in
                    merging = false
                    shownId = kept
                    selection.end()
                }
            }
        }
        .sheet(isPresented: $linking, onDismiss: { state.changed() }) {
            if let person { PersonLinkView(state: state, person: person).presentationDetents([.large]) }
        }
        .fullScreenCover(item: $opened) { o in
            if let v = ViewerView(items: items, start: o.start, state: state) { v }
        }
        .task(id: "\(state.generation)/\(state.slug ?? "")/\(id)") { await load() }
        .refreshable { await state.refresh() }
    }

    @ToolbarContentBuilder private var toolbar: some ToolbarContent {
        if !leaving, !selection.on, !writer {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button("Who is this?", systemImage: "person.crop.circle.badge.questionmark") { linking = true }
                } label: {
                    Image(systemName: "ellipsis")
                }
                .buttonStyle(.glass).buttonBorderShape(.circle)
                .accessibilityLabel("More actions")
            }
        }
        if writer, !leaving {
            if selection.on {
                ToolbarItem(placement: .topBarTrailing) { Button("Cancel") { selection.end() } }
            } else {
                ToolbarItem(placement: .topBarTrailing) { Button("Select") { selection.start() } }
                ToolbarSpacer(.fixed, placement: .topBarTrailing)
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button("Who is this?", systemImage: "person.crop.circle.badge.questionmark") { linking = true }
                        Button("Rename", systemImage: "pencil") { newName = person?.name ?? ""; renaming = true }
                        if people.count >= 2 {
                            Button("Merge into…", systemImage: "arrow.trianglehead.merge") { merging = true }
                        }
                        Button("Remove person", systemImage: "trash", role: .destructive) { removing = true }
                    } label: {
                        Image(systemName: "ellipsis")
                    }
                    .buttonStyle(.glass).buttonBorderShape(.circle)
                    .accessibilityLabel("More actions")
                }
            }
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 8) {
            // At the accessibility text sizes the face goes above, so the name has the row's width.
            let layout = dynamicTypeSize.isAccessibilitySize
                ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10)) : AnyLayout(HStackLayout(spacing: 14))
            layout {
                FaceCrop(face: person?.cover, thumbnails: state.thumbnails, size: 72)
                VStack(alignment: .leading, spacing: 2) {
                    Text(person?.name ?? "").scaledFont(28, weight: .bold).foregroundStyle(Palette.ink)
                        .lineLimit(dynamicTypeSize.isAccessibilitySize ? 4 : 2)
                    if let person {
                        Text(FaceWords.photos(person.faces))
                            .monospacedDigit().scaledFont(14).foregroundStyle(Palette.muted)
                        if let line = memberLine(person) {
                            Text(line).scaledFont(14).foregroundStyle(Palette.muted)
                        }
                    }
                }
            }
            if let problem {
                Text(problem).scaledFont(14).foregroundStyle(Palette.danger)
            }
        }
        .padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 10)
    }

    /// Who the person is: the member's name, what they are to the viewer, and that they have no account.
    private func memberLine(_ person: NamedPerson) -> String? {
        guard let member = person.member else { return nil }
        var parts = [member.name]
        if let word = relationWord(relation: member.relation, gender: member.gender) { parts.append("Your \(word.lowercased())") }
        if !member.hasAccount { parts.append("No account") }
        return parts.joined(separator: " · ")
    }

    private func load() async {
        guard !leaving, let client = state.client, let slug = state.slug else { return }
        do {
            people = try await client.namedPeople(slug: slug)
            items = try await client.collection(slug: slug, filter: .person(personId: id))
            problem = nil
        } catch is CancellationError {
            return
        } catch {
            problem = LibraryState.message(error)
        }
        loaded = true
    }

    private func rename() {
        guard let name = checkPersonName(name: newName) else {
            problem = newName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? "Type a name." : "A name can be at most 200 characters."
            return
        }
        Task {
            do {
                try await Changes.apply(.personRename(personId: id, name: name), state: state)
                problem = nil
            } catch let error as ServerError where error.status == 403 {
                problem = person?.member.map { "Only \($0.name) can rename this person." }
                    ?? LibraryState.message(error)
            } catch {
                problem = LibraryState.message(error)
            }
        }
    }

    private func remove() {
        leaving = true
        Task {
            do {
                try await Changes.apply(.personDelete(personId: id), state: state)
                dismiss()
            } catch {
                leaving = false
                problem = LibraryState.message(error)
            }
        }
    }
}

/// Which person this one is the same as: pick them, then say yes. The screen then shows the person
/// kept.
private struct MergePersonSheet: View {
    let state: LibraryState
    let person: NamedPerson
    let people: [NamedPerson]
    let onMerged: (String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var into: NamedPerson?
    @State private var text = ""
    @State private var busy = false
    @State private var problem: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if let into {
                        HStack(spacing: 12) {
                            FaceCrop(face: person.cover, thumbnails: state.thumbnails, size: 48)
                            Image(systemName: "arrow.right").foregroundStyle(Palette.muted)
                            FaceCrop(face: into.cover, thumbnails: state.thumbnails, size: 48)
                        }
                        Text("Merge \(person.name) into \(into.name)? Every face of \(person.name) becomes \(into.name)'s.")
                            .scaledFont(16).foregroundStyle(Palette.ink)
                        Button(busy ? "Merging…" : "Merge") { merge(into) }
                            .buttonStyle(.wideFill).disabled(busy)
                    } else {
                        PersonPickerField(people: people.filter { $0.personId != person.personId },
                                          thumbnails: state.thumbnails, text: $text,
                                          label: "Merge into", allowNew: false) { pick in
                            if case .person(let one) = pick { into = one }
                        }
                    }
                    if let problem {
                        Text(problem).scaledFont(14).foregroundStyle(Palette.danger)
                    }
                }
                .padding(16)
            }
            .background(Palette.bg)
            .navigationTitle("Merge \(person.name)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            }
        }
    }

    private func merge(_ target: NamedPerson) {
        busy = true
        Task {
            do {
                try await Changes.apply(.personMerge(personId: person.personId, into: target.personId), state: state)
                onMerged(target.personId)
            } catch {
                busy = false
                problem = LibraryState.message(error)
            }
        }
    }
}
