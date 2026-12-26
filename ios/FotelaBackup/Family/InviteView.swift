import SwiftUI

/// Inviting someone: the form, then the invitation with its QR code and link.
struct InviteView: View {
    let state: LibraryState
    let onDone: () -> Void

    private static let kinds: [(kind: String, word: String)] = [
        ("parent", "Parent"), ("partner", "Partner"), ("sibling", "Sibling"), ("relative", "Relative"), ("friend", "Friend"),
    ]

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    /// Side by side, or one above the other at the accessibility text sizes.
    private var rowLayout: AnyLayout {
        dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
    }
    @State private var name = ""
    @State private var kind = ""
    @State private var of = "me"
    @State private var ticked: Set<String> = []
    @State private var ownLibrary = true
    @State private var administrator = false
    @State private var levels: [String: String] = [:]
    @State private var end: EndChoice = .never
    @State private var family: Family?
    @State private var groups: [SharingGroup] = []
    @State private var problem: String?
    @State private var making = false
    @State private var made: InvitationMade?
    @State private var own = OwnPassword()
    /// Whether the link is shown only now: a server that asked for the password does not give it again.
    @State private var shownOnce = false

    private var nameProblem: String? { name.isEmpty ? nil : checkName(name: name) }
    private var acceptable: Bool { !name.trimmingCharacters(in: .whitespaces).isEmpty && checkName(name: name) == nil }
    private var others: [FamilyMember] { (family?.members ?? []).filter { $0.memberId != family?.me } }

    var body: some View {
        NavigationStack {
            Group {
                if let made, let base = state.client?.base.absoluteString {
                    ScrollView {
                        InvitationCard(invitation: made.invitation, link: invitationLink(server: base, token: made.token),
                                       shownOnce: shownOnce) {
                            await takeBack(made.invitation.linkId)
                        }
                        .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 24)
                    }
                    .background(Palette.surface)
                } else {
                    form
                }
            }
            .toolbar(.hidden, for: .navigationBar)
            // The title at the left and the close button, as the sheet's own head.
            .safeAreaInset(edge: .top, spacing: 0) {
                HStack {
                    Text(made == nil ? "Invite someone" : "").scaledFont(20, weight: .bold).foregroundStyle(Palette.ink)
                        .accessibilityAddTraits(.isHeader)
                    Spacer()
                    Button { onDone() } label: {
                        Image(systemName: "xmark").font(.system(size: 14, weight: .semibold))  // fixed: an icon inside a fixed 36-pt circle
                            .frame(width: 36, height: 36)
                            .background(Palette.field, in: Circle())
                    }
                    .foregroundStyle(Palette.ink)
                    .frame(minWidth: 44, minHeight: 44)
                    .accessibilityLabel("Close")
                }
                .padding(.leading, 20).padding(.trailing, 12).padding(.top, 14).padding(.bottom, 4)
                .background(made == nil ? Palette.bg : Palette.surface)
            }
        }
        .presentationDetents([.large])
        .asks(own)
        .task(id: state.generation) { await load() }
    }

    private var form: some View {
        Form {
            Section {
                rowLayout {
                    Text("Name").frame(minWidth: 80, alignment: .leading)
                    TextField("Name", text: $name)
                        .textContentType(.name)
                        .accessibilityLabel("Name")
                }
                if let nameProblem { Text(nameProblem).scaledFont(13).foregroundStyle(Palette.danger) }
                relationRow
            }

            if !groups.isEmpty {
                Section("Groups") {
                    ForEach(groups, id: \.groupId) { group in
                        checkRow(group.name, group.members.count == 1 ? "1 person" : "\(group.members.count) people",
                                 on: Binding(
                                    get: { ticked.contains(group.groupId) },
                                    set: { if $0 { ticked.insert(group.groupId) } else { ticked.remove(group.groupId) } }))
                    }
                }
            }

            Section {
                checkRow("A library of their own", "For their phone’s photos", on: $ownLibrary)
                Picker("Role", selection: $administrator) {
                    Text("Member").tag(false)
                    Text("Administrator").tag(true)
                }
                EndPicker(title: "Account ends", offered: [.never, .week, .days30, .date(date: "")], choice: $end)
            }
            // A choice reads as a value, in the muted colour, not as a link.
            .tint(Palette.muted)

            if !administrator && !state.libraries.isEmpty {
                Section("Libraries") {
                    ForEach(state.libraries, id: \.slug) { library in
                        Picker(library.name, selection: Binding(
                            get: { levels[library.slug] ?? "" },
                            set: { levels[library.slug] = $0.isEmpty ? nil : $0 }
                        )) {
                            Text("None").tag("")
                            Text("Can view").tag("reader")
                            Text("Can add").tag("writer")
                        }
                    }
                }
                .tint(Palette.muted)
            }

            Section {
                if let problem { Text(problem).scaledFont(14).foregroundStyle(Palette.danger) }
                Button { Task { await make() } } label: { Text("Create invitation").frame(maxWidth: .infinity) }
                    .buttonStyle(.wideFill)
                    .disabled(!acceptable || making)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
            }
        }
        .scrollContentBackground(.hidden)
        .contentMargins(.top, 0, for: .scrollContent)
        .listSectionSpacing(18)
        .background(Palette.bg)
    }

    /// The other member a relation is said to, or nil for the person inviting.
    private var ofMember: FamilyMember? { of == "me" ? nil : others.first { $0.memberId == of } }

    /// One row: "To you, your" and the word, a menu of the words; the relation can also be said to
    /// another member of the family, under "To someone else".
    private var relationRow: some View {
        Menu {
            Button("Not set") { kind = ""; of = "me" }
            Section("To you") {
                ForEach(Self.kinds, id: \.kind) { k in
                    Button(relationWord(relation: k.kind, gender: nil) ?? k.word) { kind = k.kind; of = "me" }
                }
            }
            if !others.isEmpty {
                Menu("To someone else") {
                    ForEach(others, id: \.memberId) { member in
                        Menu(member.name) {
                            ForEach(Self.kinds, id: \.kind) { k in
                                Button(k.word) { kind = k.kind; of = member.memberId }
                            }
                        }
                    }
                }
            }
        } label: {
            HStack(spacing: 8) {
                rowLayout {
                    Text(ofMember.map { "To \($0.name), their" } ?? "To you, your").foregroundStyle(Palette.ink)
                    if !dynamicTypeSize.isAccessibilitySize { Spacer() }
                    Text(kind.isEmpty ? "Not set" : (relationWord(relation: kind, gender: nil) ?? kind))
                        .foregroundStyle(Palette.muted)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right").scaledFont(13, weight: .semibold)
                    .foregroundStyle(Palette.muted).accessibilityHidden(true)
            }
        }
        .accessibilityLabel(ofMember.map { "What they are to \($0.name)" } ?? "What they are to you")
    }

    /// A row with a title, a line under it and a square to tick at the right.
    private func checkRow(_ title: String, _ line: String, on: Binding<Bool>) -> some View {
        Button { on.wrappedValue.toggle() } label: {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).foregroundStyle(Palette.ink)
                    Text(line).scaledFont(13).foregroundStyle(Palette.muted)
                }
                Spacer()
                Image(systemName: on.wrappedValue ? "checkmark.square.fill" : "square")
                    .scaledFont(24).foregroundStyle(on.wrappedValue ? Palette.accent : Palette.muted)
                    .accessibilityHidden(true)
            }
            .contentShape(Rectangle())
        }
        .accessibilityAddTraits(on.wrappedValue ? .isSelected : [])
        .accessibilityValue(on.wrappedValue ? "On" : "Off")
    }

    private func load() async {
        guard let client = state.client else { return }
        family = try? await client.family()
        groups = (try? await client.groups()) ?? []
    }

    private func make() async {
        guard let client = state.client else { return }
        making = true
        defer { making = false }
        do {
            var relation: InvitationRelation?
            if !kind.isEmpty {
                var target = of
                if of == "me" {
                    var me = family?.me
                    if me == nil {
                        let after = try await client.ownMember()
                        family = after
                        me = after.me
                    }
                    target = me ?? ""
                }
                if !target.isEmpty { relation = InvitationRelation(kind: kind, of: target) }
            }
            let grants = administrator ? [] : state.libraries.compactMap { library in
                levels[library.slug].map { Grant(library: library.slug, level: $0) }
            }
            let request = InvitationRequest(
                name: name.trimmingCharacters(in: .whitespaces),
                role: administrator ? "administrator" : "member",
                grants: grants,
                groups: groups.map(\.groupId).filter { ticked.contains($0) },
                ownLibrary: ownLibrary,
                accountEnds: try Ends.time(end),
                relation: relation
            )
            problem = nil
            if administrator {
                let words = OwnPassword.Words(title: "Invite \(request.name) as an administrator?",
                                              reason: "They will see every library and can change everything here: people, libraries, backup. Your own password is needed.",
                                              button: "Create invitation")
                made = try await own.send(words) { current in
                    let made = try await client.invite(request, current: current)
                    shownOnce = current != nil
                    return made
                }
            } else {
                made = try await client.invite(request)
            }
            if made != nil { state.changed() }
        } catch let e as ServerError {
            switch e.status {
            case 400: problem = "The server did not accept this invitation."
            case 403 where !e.signInAgain: problem = "Only an administrator can invite."
            default: problem = LibraryState.message(e)
            }
        } catch {
            problem = LibraryState.message(error)
        }
    }

    private func takeBack(_ id: String) async {
        guard let client = state.client else { return }
        do {
            _ = try await client.withdrawInvitation(id)
            state.changed()
            onDone()
        } catch {
            problem = LibraryState.message(error)
            made = nil
        }
    }
}
