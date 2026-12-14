import SwiftUI

/// Inviting someone: the form, then the invitation with its QR code and link.
struct InviteView: View {
    let state: LibraryState
    let onDone: () -> Void

    private static let kinds: [(kind: String, word: String)] = [
        ("parent", "Parent"), ("partner", "Partner"), ("sibling", "Sibling"), ("relative", "Relative"), ("friend", "Friend"),
    ]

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

    private var nameProblem: String? { name.isEmpty ? nil : checkName(name: name) }
    private var acceptable: Bool { !name.trimmingCharacters(in: .whitespaces).isEmpty && checkName(name: name) == nil }
    private var others: [FamilyMember] { (family?.members ?? []).filter { $0.memberId != family?.me } }

    var body: some View {
        NavigationStack {
            Group {
                if let made, let base = state.client?.base.absoluteString {
                    ScrollView {
                        InvitationCard(invitation: made.invitation, link: invitationLink(server: base, token: made.token)) {
                            await takeBack(made.invitation.linkId)
                        }
                        .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 24)
                    }
                    .background(Palette.surface)
                } else {
                    form
                }
            }
            .navigationTitle(made == nil ? "Invite someone" : "")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { onDone() } label: { Image(systemName: "xmark").font(.system(size: 14, weight: .semibold)) }
                        .buttonStyle(.glass).buttonBorderShape(.circle)
                        .accessibilityLabel("Close")
                }
            }
        }
        .presentationDetents([.large])
        .task(id: state.generation) { await load() }
    }

    private var form: some View {
        Form {
            Section {
                TextField("Name", text: $name)
                if let nameProblem { Text(nameProblem).font(.system(size: 13)).foregroundStyle(Palette.danger) }
            } header: { Text("Name") }

            Section {
                Picker("They are", selection: $kind) {
                    Text("Not set").tag("")
                    ForEach(Self.kinds, id: \.kind) { Text($0.word).tag($0.kind) }
                }
                Picker("Of", selection: $of) {
                    Text("You").tag("me")
                    ForEach(others, id: \.memberId) { Text($0.name).tag($0.memberId) }
                }
                if of == "me", !kind.isEmpty, let word = relationWord(relation: kind, gender: nil) {
                    Text("To you, your \(word.lowercased())").foregroundStyle(Palette.ink)
                }
            } header: { Text("Relationship") } footer: {
                Text("What they are to someone here. Everyone else’s word is worked out.")
            }

            if !groups.isEmpty {
                Section("Groups") {
                    ForEach(groups, id: \.groupId) { group in
                        Toggle(isOn: Binding(
                            get: { ticked.contains(group.groupId) },
                            set: { if $0 { ticked.insert(group.groupId) } else { ticked.remove(group.groupId) } }
                        )) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(group.name)
                                Text(group.members.count == 1 ? "1 person" : "\(group.members.count) people")
                                    .font(.system(size: 13)).foregroundStyle(Palette.muted)
                            }
                        }
                        .tint(Palette.accent)
                    }
                }
            }

            Section {
                Toggle(isOn: $ownLibrary) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("A library of their own")
                        Text("For their phone’s photos").font(.system(size: 13)).foregroundStyle(Palette.muted)
                    }
                }
                .tint(Palette.accent)
                Picker("Role", selection: $administrator) {
                    Text("Member").tag(false)
                    Text("Administrator").tag(true)
                }
            }

            if !administrator {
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
            }

            Section {
                EndPicker(title: "Account ends", offered: [.never, .week, .days30, .date(date: "")], choice: $end)
            }

            Section {
                if let problem { Text(problem).font(.system(size: 14)).foregroundStyle(Palette.danger) }
                Button { Task { await make() } } label: { Text("Make the invitation").frame(maxWidth: .infinity) }
                    .buttonStyle(.wideFill)
                    .disabled(!acceptable || making)
                    .listRowBackground(Color.clear)
            }
        }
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
                accountEnds: try endTime(choice: end, now: nowSeconds()),
                relation: relation
            )
            made = try await client.invite(request)
            problem = nil
            state.changed()
        } catch let e as ServerError {
            switch e.status {
            case 400: problem = "The server did not accept this invitation."
            case 403: problem = "Only an administrator can invite."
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
