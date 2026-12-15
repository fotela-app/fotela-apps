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
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var writable: [LibraryInfo] { state.libraries.filter { ["writer", "owner"].contains($0.level) } }

    var body: some View {
        VStack(spacing: 18) {
            if candidates.isEmpty {
                Spacer()
                if loaded {
                    Text("No faces to choose from yet.").scaledFont(17).foregroundStyle(Palette.muted)
                    Button("Close") { onDone() }.buttonStyle(.wideFill)
                }
                Spacer()
            } else {
                // The text and faces scroll; the two buttons stay at the bottom.
                ScrollView {
                VStack(spacing: 18) {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Is one of these you?").scaledFont(28, weight: .bold).foregroundStyle(Palette.ink)
                    Text("fotela found these people in \(names.joined(separator: ", ")). Pick yourself and your photos carry your name.")
                        .scaledFont(16).foregroundStyle(Palette.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                LazyVGrid(columns: dynamicTypeSize.isAccessibilitySize
                          ? [GridItem(.flexible(), spacing: 10)]
                          : [GridItem(.adaptive(minimum: 104), spacing: 10)], spacing: 10) {
                    ForEach(candidates) { c in tile(c) }
                }
                Text("You can change this later, under Family & friends.")
                    .scaledFont(14).foregroundStyle(Palette.muted)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if let problem {
                    Text(problem).scaledFont(14).foregroundStyle(Palette.danger)
                }
                }
                }
                .scrollBounceBehavior(.basedOnSize)
                Button(busy ? "Saving…" : "That’s me") { confirm() }
                    .buttonStyle(.wideFill).disabled(chosen == nil || busy)
                Button("None of these") { onDone() }.buttonStyle(.wideSoft).disabled(busy)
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
            // A card each; the chosen one tinted and outlined.
            VStack(spacing: 4) {
                FaceCrop(face: c.person.cover, thumbnails: state.viewing(c.library.slug).thumbnails, size: 72)
                    .padding(.bottom, 4)
                Text(name).scaledFont(15, weight: .semibold).foregroundStyle(Palette.ink).lineLimit(2).multilineTextAlignment(.center)
                Text(FaceWords.photos(c.person.faces)).scaledFont(13).foregroundStyle(Palette.muted)
            }
            .padding(.vertical, 14).padding(.horizontal, 6)
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(on ? Palette.tint : Palette.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .strokeBorder(on ? Palette.accent : Color.clear, lineWidth: 2)
            }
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
