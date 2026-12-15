import SwiftUI

/// Sharing a library: who has access and at what level, adding a person or a group, changing a
/// level and stopping. Every answer is the access list as the server holds it.
struct LibraryShareView: View {
    let state: LibraryState
    let slug: String

    @Environment(\.dismiss) private var dismiss
    @State private var access: LibraryAccess?
    @State private var people: [Person] = []
    @State private var groups: [SharingGroup] = []
    @State private var family: Family?
    @State private var ownId: String?
    @State private var problem: String?
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    /// Side by side, or one above the other at the accessibility text sizes.
    private var rowLayout: AnyLayout {
        dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
    }
    @State private var adding = false

    private var library: LibraryInfo? { state.libraries.first { $0.slug == slug } }

    /// Whom the add sheet offers: everyone not already here. Worked out in `body` and handed to the
    /// sheet, so that `body` depends on what was read; read only inside the sheet's closure, the
    /// sheet opened with the empty lists of before the read.
    private var candidates: (people: [Person], groups: [SharingGroup]) {
        (people.filter { person in !(access?.accounts.contains { $0.accountId == person.accountId } ?? false) },
         groups.filter { group in !(access?.groups.contains { $0.groupId == group.groupId } ?? false) })
    }

    var body: some View {
        List {
            if let problem {
                Section { Text(problem).foregroundStyle(Palette.danger) }
            }
            if let library {
                // Plain words under the bar, not a card.
                Section {
                    Text("\((library.dated + library.undated).formatted()) photos. Whoever is here sees every photo, album and person in it, and what is added later.")
                        .scaledFont(15).foregroundStyle(Palette.muted)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 0, leading: 16, bottom: 0, trailing: 16))
                }
            }
            if let access {
                Section {
                    ForEach(access.accounts, id: \.accountId) { account in
                        accountRow(account)
                    }
                    ForEach(access.groups, id: \.groupId) { group in
                        groupRow(group)
                    }
                } footer: {
                    Text("An owner or an administrator shares a library. Anyone here can leave it themselves.")
                }
            }
            Section {
                NavigationLink {
                    LibraryAlbums(state: state.viewing(slug), name: library?.name ?? "")
                } label: {
                    VStack(alignment: .leading, spacing: 1) {
                        Text("Share an album").foregroundStyle(Palette.accent)
                        Text("They see that album and nothing else").scaledFont(13).foregroundStyle(Palette.muted)
                    }
                }
            } header: {
                Text("Only some photos?").scaledFont(20, weight: .semibold).foregroundStyle(Palette.muted).textCase(nil)
            }
        }
        .scrollContentBackground(.hidden)
        .contentMargins(.top, 4, for: .scrollContent)
        .listSectionSpacing(14)
        .background(Palette.bg)
        .navigationTitle(library?.name ?? "Share")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { adding = true } label: { Image(systemName: "plus") }
                    .accessibilityLabel("Add a person or a group")
            }
        }
        .sheet(isPresented: $adding) { [candidates] in
            AddGrantee(people: candidates.people, groups: candidates.groups) { grantee, level in
                adding = false
                send(grantee, level: level)
            }
            .presentationDetents([.medium, .large])
        }
        .task(id: state.generation) { await load(opening: access == nil) }
    }

    // MARK: Rows

    private func accountRow(_ account: AccessAccount) -> some View {
        let member = family?.members.first { $0.accountId == account.accountId }
        let own = account.accountId == ownId
        return rowLayout {
            MemberAvatar(client: state.client, name: account.name, memberId: member?.memberId,
                         hasPicture: member?.hasPicture ?? false, size: 40)
            VStack(alignment: .leading, spacing: 1) {
                Text(own ? "\(account.name) (you)" : account.name).foregroundStyle(Palette.ink)
                if account.level == "owner" && (own || relationshipWord(member) == nil) {
                    Text("Made this library").scaledFont(13).foregroundStyle(Palette.muted)
                } else if let word = relationshipWord(member) {
                    Text("Your \(word.lowercased())").scaledFont(13).foregroundStyle(Palette.muted)
                }
            }
            Spacer(minLength: 0)
            if account.level == "owner" {
                Text("Owner").foregroundStyle(Palette.muted)
            } else {
                levelMenu(current: account.level, name: account.name) { send(.account(accountId: account.accountId), level: $0) }
            }
        }
    }

    private func groupRow(_ group: AccessGroup) -> some View {
        let names = (groups.first { $0.groupId == group.groupId }?.members ?? []).map(\.name)
        return rowLayout {
            Image(systemName: "person.2").font(.system(size: 16)).foregroundStyle(Palette.muted) // fixed: drawn inside a circle of a set size
                .frame(width: 40, height: 40)
                .background(Palette.bg, in: Circle())
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(group.name).foregroundStyle(Palette.ink)
                if !names.isEmpty {
                    Text(groupLine(names)).scaledFont(13).foregroundStyle(Palette.muted)
                }
            }
            Spacer(minLength: 0)
            levelMenu(current: group.level, name: group.name) { send(.group(groupId: group.groupId), level: $0) }
        }
    }

    private func levelMenu(current: String, name: String, choose: @escaping (String?) -> Void) -> some View {
        Menu {
            Button("Can view") { choose("reader") }
            Button("Can add") { choose("writer") }
            Button("Stop sharing", role: .destructive) { choose(nil) }
        } label: {
            HStack(spacing: 4) {
                Text(current == "writer" ? "Can add" : "Can view")
                Image(systemName: "chevron.up.chevron.down").scaledFont(11)
            }
            .foregroundStyle(Palette.muted)
        }
        .accessibilityLabel("Access for \(name)")
    }

    private func groupLine(_ names: [String]) -> String {
        if names.count <= 3 { return "Group · " + names.formatted(.list(type: .and)) }
        let others = names.count - 2
        return "Group · \(names[0]), \(names[1]) and \(others) others"
    }

    /// The word the server worked out for this member (grandparent, aunt or uncle … too), not
    /// only the facts said directly.
    private func relationshipWord(_ member: FamilyMember?) -> String? {
        guard let member else { return nil }
        return relationWord(relation: member.relation, gender: member.gender)
    }

    // MARK: Reading and sending

    private func load(opening: Bool) async {
        guard let client = state.client else { return }
        do {
            access = try await client.libraryAccess(slug)
            problem = nil
        } catch let error as ServerError where opening && error.status == 404 {
            problem = "This library is no longer yours to share."
            dismiss()
            return
        } catch {
            problem = refusal(error)
            return
        }
        // What only helps to draw the rows: a failure here leaves the plain rows.
        people = (try? await client.people()) ?? []
        groups = (try? await client.groups()) ?? []
        family = try? await client.family()
        ownId = (try? await client.ownAccountId()) ?? nil
    }

    private func send(_ grantee: Grantee, level: String?) {
        guard let client = state.client else { return }
        Task {
            do {
                access = try await client.setAccess(slug, grantee, level: level)
                problem = nil
                state.changed()
            } catch {
                problem = refusal(error)
                access = try? await client.libraryAccess(slug)
            }
        }
    }

    private func refusal(_ error: Error) -> String {
        if let error = error as? ServerError, error.status == 400 || error.status == 403 {
            return "The change was not made."
        }
        return LibraryState.message(error)
    }
}

/// The library's albums, to choose the one to share: each opens its album, where it is shared.
private struct LibraryAlbums: View {
    let state: LibraryState
    let name: String

    @State private var albums: [Album]?
    @State private var problem: String?

    var body: some View {
        List {
            if let problem { Text(problem).foregroundStyle(Palette.danger) }
            if let albums {
                if albums.isEmpty {
                    Text("\(name) has no albums yet.").foregroundStyle(Palette.muted)
                }
                ForEach(albums, id: \.albumId) { album in
                    NavigationLink { AlbumView(state: state, albumId: album.albumId) } label: {
                        HStack(spacing: 12) {
                            AlbumCover(item: album.cover, thumbnails: state.thumbnails, corner: 8)
                                .frame(width: 44)
                                .accessibilityHidden(true)
                            Text(album.title).foregroundStyle(Palette.ink)
                            Spacer()
                            Text(album.count.formatted()).foregroundStyle(Palette.muted).monospacedDigit()
                        }
                    }
                }
            } else if problem == nil {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            }
        }
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle("Share an album")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            guard let client = state.client, let slug = state.slug else { return }
            do { albums = try await client.albums(slug: slug) } catch {
                if !Task.isCancelled { problem = LibraryState.message(error) }
            }
        }
    }
}

/// The sheet that chooses whom to share with, then asks for the level.
private struct AddGrantee: View {
    let people: [Person]
    let groups: [SharingGroup]
    let choose: (Grantee, String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var picked: Grantee?
    @State private var name = ""

    var body: some View {
        NavigationStack {
            List {
                if !people.isEmpty {
                    Section("People") {
                        ForEach(people, id: \.accountId) { person in
                            Button { pick(.account(accountId: person.accountId), person.name) } label: {
                                HStack(spacing: 12) {
                                    Avatar(name: person.name, size: 32)
                                    Text(person.name).foregroundStyle(Palette.ink)
                                }
                            }
                        }
                    }
                }
                if !groups.isEmpty {
                    Section("Groups") {
                        ForEach(groups, id: \.groupId) { group in
                            Button { pick(.group(groupId: group.groupId), group.name) } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: "person.3").foregroundStyle(Palette.accent).frame(width: 32)
                                    Text(group.name).foregroundStyle(Palette.ink)
                                }
                            }
                        }
                    }
                }
                if people.isEmpty && groups.isEmpty {
                    Text("No one else to share with.").foregroundStyle(Palette.muted)
                }
            }
            .scrollContentBackground(.hidden)
            .background(Palette.surface)
            .navigationTitle("Share with")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { dismiss() } label: { Image(systemName: "xmark") }
                        .accessibilityLabel("Close")
                }
            }
            .confirmationDialog(name, isPresented: Binding(get: { picked != nil }, set: { if !$0 { picked = nil } }),
                                titleVisibility: .visible) {
                if let picked {
                    Button("Can view") { choose(picked, "reader") }
                    Button("Can add") { choose(picked, "writer") }
                }
                Button("Cancel", role: .cancel) {}
            }
        }
    }

    private func pick(_ grantee: Grantee, _ name: String) {
        self.name = name
        picked = grantee
    }
}
