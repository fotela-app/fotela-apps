import SwiftUI

/// "Is one of these you?": faces of people nobody has linked yet. The chosen one is linked to the
/// account's own member, whose picture becomes that face.
struct IsThisYouView: View {
    let state: LibraryState
    let onDone: () -> Void

    private struct Candidate: Identifiable {
        let library: LibraryInfo
        let person: NamedPerson
        var id: String { "\(library.slug)/\(person.personId)" }
    }

    @State private var candidates: [Candidate] = []
    @State private var names: [String] = []
    @State private var loaded = false
    @State private var chosen: String?
    @State private var busy = false
    @State private var problem: String?

    private var writable: [LibraryInfo] { state.libraries.filter { ["writer", "owner"].contains($0.level) } }

    var body: some View {
        VStack(spacing: 18) {
            if candidates.isEmpty {
                Spacer()
                if loaded {
                    Text("No faces to choose from yet.").font(.system(size: 17)).foregroundStyle(Palette.muted)
                    Button("Close") { onDone() }.buttonStyle(.wideFill)
                }
                Spacer()
            } else {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Is one of these you?").font(.system(size: 28, weight: .bold)).foregroundStyle(Palette.ink)
                    Text("fotela found these people in \(names.joined(separator: ", ")). Pick yourself and your photos carry your name.")
                        .font(.system(size: 16)).foregroundStyle(Palette.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 14)], spacing: 14) {
                    ForEach(candidates) { c in tile(c) }
                }
                Text("You can change this later, under Family & friends.")
                    .font(.system(size: 14)).foregroundStyle(Palette.muted)
                if let problem {
                    Text(problem).font(.system(size: 14)).foregroundStyle(Palette.danger)
                }
                Spacer()
                Button(busy ? "Saving…" : "That’s me") { confirm() }
                    .buttonStyle(.wideFill).disabled(chosen == nil || busy)
                Button("None of these") { onDone() }.buttonStyle(.widePlain).disabled(busy)
            }
        }
        .padding(20)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Palette.bg)
        .presentationDetents([.large])
        .task(id: state.generation) { await load() }
    }

    private func tile(_ c: Candidate) -> some View {
        let on = chosen == c.id
        let name = c.person.name.isEmpty ? "No name" : c.person.name
        return Button {
            chosen = c.id
        } label: {
            VStack(spacing: 6) {
                FaceCrop(face: c.person.cover, thumbnails: state.viewing(c.library.slug).thumbnails, size: 96)
                    .padding(3)
                    .overlay { Circle().strokeBorder(on ? Palette.accent : Color.clear, lineWidth: 3) }
                Text(name).font(.system(size: 15, weight: .semibold)).foregroundStyle(Palette.ink).lineLimit(1)
                Text(FaceWords.photos(c.person.faces)).font(.system(size: 13)).foregroundStyle(Palette.muted)
            }
            .frame(minWidth: 44, minHeight: 44)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(on ? [.isSelected] : [])
    }

    private func load() async {
        guard let client = state.client else { return }
        do {
            var found: [Candidate] = []
            for library in writable {
                // A library whose people cannot be read (faces off, access gone) adds none.
                guard let people = try? await client.namedPeople(slug: library.slug) else { continue }
                for p in people { found.append(Candidate(library: library, person: p)) }
            }
            let picked = whoYouMightBe(people: found.map(\.person), limit: 6)
            candidates = picked.compactMap { p in found.first { $0.person == p } }
            // The libraries the faces shown come from, each once.
            names = writable.filter { library in candidates.contains { $0.library.slug == library.slug } }.map(\.name)
            problem = nil
        } catch is CancellationError {
            return
        } catch {
            problem = LibraryState.message(error)
        }
        loaded = true
    }

    private func confirm() {
        guard let c = candidates.first(where: { $0.id == chosen }), let client = state.client else { return }
        busy = true
        Task {
            do {
                var me = try await client.family().me
                if me == nil { me = try await client.ownMember().me }
                guard let me else { problem = "The server did not accept this link."; busy = false; return }
                try await Changes.apply(.personLink(personId: c.person.personId, memberId: me),
                                        state: state.viewing(c.library.slug))
                if let cover = c.person.cover {
                    _ = try await client.changeMember(me, .picture(picture: MemberPicture(
                        libraryId: c.library.libraryId, assetId: cover.asset, faceBox: cover.faceBox)))
                }
                // The caller reads again once the sheet is closed; changing the state here would
                // make this sheet read again and show the faces left while it closes.
                onDone()
            } catch {
                busy = false
                problem = LibraryState.message(error)
            }
        }
    }
}
