import SwiftUI

/// Who a person in photos is: the family member they are linked to, whether that member is
/// remembered, and the same person in the other libraries. Whoever may change the library links
/// and unlinks; a reader sees it as it is.
struct PersonLinkView: View {
    let state: LibraryState
    let person: NamedPerson

    @Environment(\.dismiss) private var dismiss
    @State private var family: Family?
    /// The people of the other libraries, with the library each came from.
    @State private var elsewhere: [(library: LibraryInfo, person: NamedPerson)] = []
    @State private var elsewhereAll: [String: [NamedPerson]] = [:]
    @State private var shown: NamedPerson?
    @State private var problem: String?
    @State private var busy = false
    @State private var relating = false
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    /// Side by side, or one above the other at the accessibility text sizes.
    private var rowLayout: AnyLayout {
        dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
    }

    private var current: NamedPerson { shown ?? person }
    private var libraryName: String { state.current?.name ?? "this library" }
    private var member: FamilyMember? {
        guard let id = current.member?.memberId else { return nil }
        return family?.members.first { $0.memberId == id }
    }
    private var others: [LibraryInfo] { state.libraries.filter { $0.slug != state.slug } }
    private var writableOthers: [LibraryInfo] { others.filter { ["writer", "owner"].contains($0.level) } }

    var body: some View {
        NavigationStack {
            List {
                head
                Section {
                    accountRow
                    // What they are to you, unless they are you.
                    if let member, member.memberId != family?.me { relationRow(member) }
                    if let member, !member.hasAccount { memoryRow(member) }
                } footer: {
                    Text("No account is fine: a child, a grandparent, someone who is gone. With one, the person shows the account’s name and picture in every library, and \(member?.name ?? current.name) is asked before anyone else renames them.")
                }
                if current.member != nil, !elsewhere.isEmpty || (state.canWrite && !writableOthers.isEmpty) {
                    Section {
                        ForEach(elsewhere, id: \.person.personId) { row in
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(row.person.name).foregroundStyle(Palette.ink)
                                    Text("\(row.library.name) · \(FaceWords.photos(row.person.faces))")
                                        .scaledFont(13).foregroundStyle(Palette.muted)
                                }
                                Spacer()
                                if ["writer", "owner"].contains(row.library.level) {
                                    Button("Unlink") { unlinkElsewhere(row.library, row.person) }
                                        .disabled(busy)
                                        .accessibilityLabel("Unlink \(row.person.name) in \(row.library.name)")
                                }
                            }
                        }
                        if state.canWrite, !writableOthers.isEmpty {
                            NavigationLink { libraryChoice } label: {
                                Text("Link a person from another library").foregroundStyle(Palette.accent)
                            }
                            .navigationLinkIndicatorVisibility(.hidden)
                        }
                    } header: {
                        Text("The same person elsewhere")
                            .scaledFont(20, weight: .semibold).foregroundStyle(Palette.muted).textCase(nil)
                    }
                }
                if let problem {
                    Section { Text(problem).scaledFont(14).foregroundStyle(Palette.danger) }
                }
            }
            .scrollContentBackground(.hidden)
            .contentMargins(.top, 0, for: .scrollContent)
            .listSectionSpacing(22)
            .background(Palette.bg)
            .sheet(isPresented: $relating) {
                if let member {
                    RelationSheet(state: state, memberId: member.memberId, name: member.name, family: $family)
                        .presentationDetents([.medium, .large])
                }
            }
            .navigationTitle("Who is this?")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } }
            }
            .task(id: "\(state.generation)/\(state.slug ?? "")/\(person.personId)") { await load() }
        }
    }

    private var head: some View {
        VStack(spacing: 4) {
            FaceCrop(face: current.cover, thumbnails: state.thumbnails, size: 96)
                .padding(.bottom, 8)
            Text(current.name).scaledFont(24, weight: .bold).foregroundStyle(Palette.ink)
            Text("\(FaceWords.photos(current.faces)) in \(libraryName)")
                .scaledFont(15).foregroundStyle(Palette.muted)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .listRowBackground(Color.clear)
    }

    /// "To you, your" and the word; it opens the choice of words.
    private func relationRow(_ member: FamilyMember) -> some View {
        Button { relating = true } label: {
            HStack {
                rowLayout {
                    Text("To you, your").foregroundStyle(Palette.ink)
                    if !dynamicTypeSize.isAccessibilitySize { Spacer() }
                    Text(relationWord(relation: member.relation, gender: member.gender) ?? "Not set").foregroundStyle(Palette.muted)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right").scaledFont(13, weight: .semibold)
                    .foregroundStyle(Palette.muted).accessibilityHidden(true)
            }
        }
        .disabled(busy)
    }

    /// "In memory", ticked in a square.
    private func memoryRow(_ member: FamilyMember) -> some View {
        Button { remember(!member.memorial) } label: {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("In memory").foregroundStyle(Palette.ink)
                    Text("Left out of “On this day” unless you ask").scaledFont(13).foregroundStyle(Palette.muted)
                }
                Spacer()
                Image(systemName: member.memorial ? "checkmark.square.fill" : "square")
                    .scaledFont(24).foregroundStyle(member.memorial ? Palette.accent : Palette.muted)
                    .accessibilityHidden(true)
            }
            .contentShape(Rectangle())
        }
        .disabled(!state.canWrite || busy)
        .accessibilityValue(member.memorial ? "On" : "Off")
    }

    @ViewBuilder private var accountRow: some View {
        if state.canWrite {
            NavigationLink {
                memberChoice
            } label: { accountLabel }
        } else {
            accountLabel
        }
    }

    private var accountLabel: some View {
        rowLayout {
            Text("Account").foregroundStyle(Palette.ink)
            if !dynamicTypeSize.isAccessibilitySize { Spacer() }
            Text(current.member?.name ?? "No one").foregroundStyle(Palette.muted)
        }
    }

    /// The family members: those with an account first, then the others, by name; and "No one".
    private var memberChoice: some View {
        let members = (family?.members ?? []).sorted {
            $0.hasAccount != $1.hasAccount ? $0.hasAccount
                : $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
        }
        return List {
            Button {
                unlink()
            } label: {
                HStack {
                    Text("No one").foregroundStyle(Palette.ink)
                    Spacer()
                    if current.member == nil { Image(systemName: "checkmark").foregroundStyle(Palette.accent) }
                }
            }
            ForEach(members, id: \.memberId) { m in
                Button {
                    link(m.memberId)
                } label: {
                    HStack {
                        MemberAvatar(client: state.client, name: m.name, memberId: m.memberId,
                                     hasPicture: m.hasPicture, size: 32)
                        Text(m.name).foregroundStyle(Palette.ink)
                        Spacer()
                        if current.member?.memberId == m.memberId {
                            Image(systemName: "checkmark").foregroundStyle(Palette.accent)
                        }
                    }
                }
            }
        }
        .disabled(busy)
        .navigationTitle("Account")
        .navigationBarTitleDisplayMode(.inline)
    }

    private var libraryChoice: some View {
        List(writableOthers, id: \.slug) { library in
            NavigationLink(library.name) { personChoice(library) }
        }
        .navigationTitle("Library")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func personChoice(_ library: LibraryInfo) -> some View {
        let free = (elsewhereAll[library.slug] ?? []).filter { $0.member == nil }
        return List {
            if free.isEmpty {
                Text("No one there is left to link.").foregroundStyle(Palette.muted)
            }
            ForEach(free, id: \.personId) { theirs in
                Button {
                    linkElsewhere(library, theirs)
                } label: {
                    HStack {
                        FaceCrop(face: theirs.cover, thumbnails: state.viewing(library.slug).thumbnails, size: 40)
                        Text(theirs.name).foregroundStyle(Palette.ink)
                    }
                }
            }
        }
        .disabled(busy)
        .navigationTitle(library.name)
        .navigationBarTitleDisplayMode(.inline)
    }

    private func load() async {
        guard let client = state.client, let slug = state.slug else { return }
        do {
            family = try await client.family()
            if let fresh = try await client.namedPeople(slug: slug).first(where: { $0.personId == person.personId }) {
                shown = fresh
            }
            var all: [String: [NamedPerson]] = [:]
            var rows: [(library: LibraryInfo, person: NamedPerson)] = []
            for library in others {
                // A library whose people cannot be read adds none.
                guard let people = try? await client.namedPeople(slug: library.slug) else { continue }
                all[library.slug] = people
                if let id = shown?.member?.memberId ?? person.member?.memberId {
                    rows += people.filter { $0.member?.memberId == id }.map { (library, $0) }
                }
            }
            elsewhereAll = all
            elsewhere = rows
        } catch is CancellationError {
            return
        } catch {
            fail(error)
        }
    }

    private func link(_ memberId: String) {
        send(.personLink(personId: person.personId, memberId: memberId), on: state)
    }

    private func unlink() {
        send(.personUnlink(personId: person.personId), on: state)
    }

    private func linkElsewhere(_ library: LibraryInfo, _ theirs: NamedPerson) {
        guard let id = current.member?.memberId else { return }
        send(.personLink(personId: theirs.personId, memberId: id), on: state.viewing(library.slug))
    }

    private func unlinkElsewhere(_ library: LibraryInfo, _ theirs: NamedPerson) {
        send(.personUnlink(personId: theirs.personId), on: state.viewing(library.slug))
    }

    private func send(_ change: Change, on target: LibraryState) {
        busy = true
        problem = nil
        Task {
            do {
                try await Changes.apply(change, state: target)
                state.changed()
            } catch {
                fail(error)
                await load()
            }
            busy = false
        }
    }

    private func remember(_ value: Bool) {
        guard let id = current.member?.memberId, let client = state.client else { return }
        busy = true
        problem = nil
        Task {
            do {
                _ = try await client.changeMember(id, .memorial(value: value))
            } catch {
                fail(error)
            }
            family = try? await client.family()
            busy = false
        }
    }

    /// A refusal in words. The caller reads again what the server holds; `state.changed()` is not
    /// called here, since the reading it starts would clear the words.
    private func fail(_ error: Error) {
        if let e = error as? ServerError {
            switch e.status {
            case 400: problem = "The server did not accept this link."
            case 403: problem = "You cannot change this library."
            case 404:
                problem = "This person is no longer there."
                dismiss()
            default: problem = LibraryState.message(error)
            }
        } else {
            problem = LibraryState.message(error)
        }
    }
}
