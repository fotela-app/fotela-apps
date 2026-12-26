import SwiftUI

/// Words and small readings the three family pages share.
@MainActor enum FamilyWords {
    /// "19 Dec" for a time the server wrote, in the phone's language.
    static func shortDate(_ text: String) -> String {
        Ends.text(text, Date.FormatStyle().day().month(.abbreviated))
    }

    static func status(_ error: Error) -> Int? { (error as? ServerError)?.status }

    /// A 403 or 404 on a page that was open: what it showed has gone, or is no longer ours to see.
    /// Not where the server only wants the person to sign in again.
    static func gone(_ error: Error) -> Bool {
        if (error as? ServerError)?.signInAgain == true { return false }
        let code = status(error)
        return code == 403 || code == 404
    }

    /// A reading given up because the page went away.
    static func cancelled(_ error: Error) -> Bool {
        error is CancellationError || (error as? URLError)?.code == .cancelled
    }

    /// What a refused change to an account says, chosen by the status.
    static func message(_ error: Error, remove: Bool = false) -> String {
        switch status(error) {
        case 409:
            remove ? "The server refused: someone must own each library first."
                : "The server refused: this would leave no administrator who can log in, or the account was removed."
        case 400: "The server did not accept this change."
        default: LibraryState.message(error)
        }
    }

    /// What a refused change to a member or a relationship says.
    static func memberMessage(_ error: Error) -> String {
        switch status(error) {
        case 403: "Only they, their family, or an administrator can change this."
        case 400: "The server did not accept this change."
        default: LibraryState.message(error)
        }
    }

    /// The names of the people in photos who are linked to this family member, in every library
    /// this account reads. A library that does not answer adds none.
    @MainActor static func linkedNames(state: LibraryState, memberId: String) async -> [String] {
        guard let client = state.client else { return [] }
        var names: [String] = []
        for library in state.libraries {
            guard let people = try? await client.namedPeople(slug: library.slug) else { continue }
            for person in people where person.member?.memberId == memberId && !names.contains(person.name) {
                names.append(person.name)
            }
        }
        return names
    }

    /// "<name> is your" and the word, or that they are not related yet.
    @ViewBuilder static func relationRow(_ member: FamilyMember) -> some View {
        HStack {
            if let word = relationWord(relation: member.relation, gender: member.gender) {
                Text("\(member.name) is your").foregroundStyle(Palette.ink)
                Spacer()
                Text(word).foregroundStyle(Palette.muted)
            } else {
                Text("Not related to you yet").foregroundStyle(Palette.ink)
                Spacer()
            }
            Image(systemName: "chevron.right").scaledFont(13, weight: .semibold)
                .foregroundStyle(Palette.muted).accessibilityHidden(true)
        }
        .scaledFont(17)
    }

    /// The "In photos" row: the linked people's names, not tappable.
    @ViewBuilder static func photosRow(_ names: [String]) -> some View {
        HStack {
            if names.isEmpty {
                Text("Not linked to anyone in photos").foregroundStyle(Palette.muted)
            } else {
                Text("In photos").foregroundStyle(Palette.ink)
                Spacer()
                Text(names.joined(separator: ", ")).foregroundStyle(Palette.muted)
                    .multilineTextAlignment(.trailing)
            }
        }
        .scaledFont(17)
    }
}

/// An invitation row's link id, as something a sheet can be about.
private struct LinkID: Identifiable { let id: String }

/// Family & friends: who the others are to this account. An administrator also sees every
/// account's state, the live invitations and a way to invite; a member sees only the people
/// connected to them.
struct FamilyView: View {
    let state: LibraryState

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var ownId: String?
    @State private var family: Family?
    @State private var groups: [SharingGroup] = []
    @State private var accounts: [ManagedAccount] = []
    @State private var invitations: [Invitation] = []
    @State private var chosen: String?
    @State private var problem: String?
    @State private var loaded = false
    @State private var inviting = false
    @State private var opened: LinkID?
    /// The group sheet open: a group to change, or a new one.
    @State private var editing: GroupEdit?

    private struct GroupEdit: Identifiable { let id = UUID(); let group: SharingGroup? }

    private var viewer: Viewer { Viewer(accountId: ownId, administrator: state.administrator) }

    private func build(_ groupMembers: [String]?) -> FamilyList? {
        guard let family else { return nil }
        return familyList(viewer: viewer, accounts: accounts, invitations: invitations, family: family,
                          groupMembers: groupMembers, libraries: state.libraries, now: nowSeconds())
    }

    private var chosenGroup: SharingGroup? { groups.first { $0.groupId == chosen } }

    private var list: FamilyList? { build(chosenGroup.map { $0.members.map(\.accountId) }) }

    /// How many people there are, whichever group is chosen.
    private var everyone: UInt32 { (chosenGroup == nil ? list : build(nil))?.total ?? 0 }

    var body: some View {
        List {
            if let problem {
                Section { Text(problem).foregroundStyle(Palette.danger) }
            }
            if !groups.isEmpty || state.administrator {
                Section { chips }
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
            }
            if let chosenGroup {
                Section {
                    Text("Share a library or an album with \(chosenGroup.name) and everyone in the group gets it, also people who join later.")
                        .scaledFont(14).foregroundStyle(Palette.muted)
                    if state.administrator {
                        Button("Edit the group") { editing = GroupEdit(group: chosenGroup) }
                            .foregroundStyle(Palette.accent)
                    }
                }
            }
            if let list {
                if list.rows.isEmpty && list.withoutAccount.isEmpty && !state.administrator {
                    Section { Text("Nobody is connected to you yet.").foregroundStyle(Palette.muted) }
                }
                if !list.rows.isEmpty {
                    Section { ForEach(list.rows, id: \.self) { row in entry(row) } }
                }
                if !list.withoutAccount.isEmpty {
                    Section {
                        ForEach(list.withoutAccount, id: \.self) { row in entry(row) }
                    } header: {
                        Text("In your photos, no account")
                            .scaledFont(20, weight: .semibold).foregroundStyle(Palette.muted).textCase(nil)
                    }
                }
            } else if !loaded {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            }
        }
        .scrollContentBackground(.hidden)
        // The chips sit right under the bar, the sections close together.
        .contentMargins(.top, 4, for: .scrollContent)
        .listSectionSpacing(14)
        .background(Palette.bg)
        .navigationTitle("Family & friends")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if state.administrator {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { inviting = true } label: { Image(systemName: "plus") }
                        .accessibilityLabel("Invite someone")
                }
            }
        }
        // Read again once the server is reached and the account known: opened at launch, the page
        // comes before either.
        .task(id: "\(state.generation) \(state.client != nil) \(state.administrator)") { await load() }
        .refreshable { await load() }
        .sheet(isPresented: $inviting) {
            InviteView(state: state, onDone: {
                inviting = false
                Task { await load() }
            })
            .presentationDetents([.large])
        }
        .sheet(item: $opened, onDismiss: { Task { await load() } }) { link in
            InvitationSheet(state: state, linkId: link.id)
        }
        .sheet(item: $editing, onDismiss: { Task { await load() } }) { edit in
            GroupSheet(state: state, group: edit.group, accounts: accounts) { editing = nil }
        }
        #if DEBUG
        // `FOTELA_DEBUG_GROUP`: "new" opens the new group sheet, a group's name opens it to edit.
        .task(id: loaded) {
            guard loaded, editing == nil, let which = ProcessInfo.processInfo.environment["FOTELA_DEBUG_GROUP"] else { return }
            if which == "new" { editing = GroupEdit(group: nil) }
            else if let group = groups.first(where: { $0.name == which }) { chosen = group.groupId; editing = GroupEdit(group: group) }
        }
        #endif
    }

    private var chips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                chip("Everyone", count: everyone, on: chosenGroup == nil) { chosen = nil }
                ForEach(groups, id: \.groupId) { group in
                    chip(group.name, count: UInt32(group.members.count), on: chosen == group.groupId) {
                        chosen = group.groupId
                    }
                }
                if state.administrator {
                    Button { editing = GroupEdit(group: nil) } label: {
                        Label("New group", systemImage: "plus")
                            .scaledFont(15)
                            .foregroundStyle(Palette.accent)
                            .padding(.horizontal, 14).frame(minHeight: 34)
                            .overlay(Capsule().strokeBorder(Palette.accent.opacity(0.5)))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.vertical, 2)
        }
        // At the cards' edge, not indented to their text.
        .scrollClipDisabled()
    }

    private func chip(_ name: String, count: UInt32, on: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Text(name).fontWeight(on ? .semibold : .regular)
                Text("\(count)").fontWeight(.regular).foregroundStyle(on ? Palette.tintInk : Palette.muted)
            }
            .scaledFont(15)
            .foregroundStyle(on ? Palette.tintInk : Palette.ink)
            .padding(.horizontal, 14).frame(minHeight: 34)
            .background(on ? Palette.tint : Palette.field, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    /// One row, and where tapping it goes.
    @ViewBuilder private func entry(_ row: FamilyRow) -> some View {
        switch row.kind {
        case .invitation:
            Button { opened = LinkID(id: row.id) } label: { label(row) }
        case .account:
            if state.administrator {
                NavigationLink { FamilyPersonView(state: state, accountId: row.id) } label: { label(row) }
            } else if let memberId = row.memberId {
                NavigationLink { FamilyMemberView(state: state, memberId: memberId) } label: { label(row) }
            } else {
                label(row)
            }
        case .member:
            NavigationLink { FamilyMemberView(state: state, memberId: row.memberId ?? row.id) } label: { label(row) }
        }
    }

    private func label(_ row: FamilyRow) -> some View {
        Group {
            // At the accessibility text sizes the avatar goes above and the pill below, so the
            // name and its line have the row's width.
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 6) {
                    avatar(row)
                    texts(row)
                    pillView(row)
                }
            } else {
                HStack(spacing: 12) {
                    avatar(row)
                    texts(row)
                    Spacer(minLength: 8)
                    pillView(row)
                }
            }
        }
        .frame(minHeight: 46)
        .contentShape(Rectangle())
    }

    private func avatar(_ row: FamilyRow) -> some View {
        MemberAvatar(client: state.client, name: row.name, memberId: row.memberId,
                     hasPicture: row.hasPicture, size: 40)
    }

    private func texts(_ row: FamilyRow) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(row.own ? "\(row.name) (you)" : row.name)
                .scaledFont(17).foregroundStyle(Palette.ink)
            let parts = details(row)
            if !parts.isEmpty {
                Text(parts.joined(separator: " · ")).scaledFont(13).foregroundStyle(Palette.muted)
            }
        }
    }

    @ViewBuilder private func pillView(_ row: FamilyRow) -> some View {
        if let pill = pill(row.state) {
            // An invitation waits on someone: drawn in the warning colours, as the design does.
            let invited = if case .invited = row.state { true } else { false }
            Text(pill)
                .scaledFont(12, weight: .semibold).foregroundStyle(invited ? Palette.warnInk : Palette.tintInk)
                .padding(.horizontal, 10).frame(minHeight: 26)
                .background(invited ? Palette.warn : Palette.tint, in: Capsule())
        }
    }

    /// The relationship, then what they see, then "in memory".
    private func details(_ row: FamilyRow) -> [String] {
        var parts: [String] = []
        if let word = relationWord(relation: row.relation, gender: row.gender) {
            parts.append("Your " + word.lowercased())
        }
        switch row.sees {
        case .nothing: break
        case .everything: parts.append("Administrator")
        case .noLibrary: parts.append("No library yet")
        case .libraries(let count): parts.append("\(count) libraries")
        case .library(let name, let level):
            parts.append(level == "owner" ? name : level == "writer" ? "can add" : "can view")
        }
        if row.kind == .member && row.memorial { parts.append("in memory") }
        return parts
    }

    private func pill(_ rowState: RowState) -> String? {
        switch rowState {
        case .ordinary: nil
        case .invited(let ends): ends.map { "Invited · until \(FamilyWords.shortDate($0))" } ?? "Invited"
        case .ends(let ends): "Until \(FamilyWords.shortDate(ends))"
        case .off: "Off"
        case .removed: "Removed"
        }
    }

    /// Reads everything again. What was read before stays when a reading fails.
    private func load() async {
        guard let client = state.client else { return }
        do {
            let own = try await client.ownAccountId()
            let family = try await client.family()
            let groups = try await client.groups()
            var accounts: [ManagedAccount] = []
            var invitations: [Invitation] = []
            if state.administrator {
                accounts = try await client.accounts()
                invitations = try await client.invitations()
            }
            ownId = own
            self.family = family
            self.groups = groups
            self.accounts = accounts
            self.invitations = invitations
            if let chosen, !groups.contains(where: { $0.groupId == chosen }) { self.chosen = nil }
            problem = nil
        } catch {
            if FamilyWords.cancelled(error) { return }
            problem = LibraryState.message(error)
        }
        loaded = true
    }
}
