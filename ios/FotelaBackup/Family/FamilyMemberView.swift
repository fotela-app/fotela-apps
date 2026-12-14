import SwiftUI

/// What a person who is not an administrator sees of someone in the family, and what anyone sees
/// of a member without an account: who they are to you, who they are in photos, and for a member
/// without an account whether they are in memory and a way to remove them. Nothing here changes
/// an account.
struct FamilyMemberView: View {
    let state: LibraryState
    let memberId: String

    @Environment(\.dismiss) private var dismiss
    @State private var family: Family?
    @State private var photoNames: [String] = []
    @State private var loaded = false
    @State private var problem: String?
    @State private var relating = false
    @State private var asking = false
    @State private var busy = false

    private var member: FamilyMember? { family?.members.first { $0.memberId == memberId } }

    var body: some View {
        List {
            if let member {
                Section {
                    VStack(spacing: 2) {
                        MemberAvatar(client: state.client, name: member.name, memberId: member.memberId,
                                     hasPicture: member.hasPicture, size: 88)
                        Text(member.name).font(.system(size: 24, weight: .bold)).foregroundStyle(Palette.ink)
                            .padding(.top, 8)
                    }
                    .frame(maxWidth: .infinity)
                    .listRowBackground(Color.clear)
                }
                Section {
                    Button { relating = true } label: { FamilyWords.relationRow(member) }
                        .foregroundStyle(Palette.ink)
                    FamilyWords.photosRow(photoNames)
                } footer: {
                    if let problem { Text(problem).foregroundStyle(Palette.danger) }
                }
                if !member.hasAccount {
                    Section {
                        Toggle("In memory", isOn: Binding(get: { member.memorial }, set: { value in
                            Task { await setMemorial(value) }
                        }))
                        .disabled(busy)
                    } footer: {
                        Text("Left out of “On this day” unless you ask")
                    }
                    Section {
                        Button("Remove \(member.name)…", role: .destructive) { asking = true }
                            .disabled(busy)
                    }
                }
            } else if loaded {
                Section {
                    Text(problem ?? "No longer in your family.").foregroundStyle(Palette.muted)
                }
            } else {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            }
        }
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle(member?.name ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: state.generation) { await load() }
        .refreshable { await load() }
        .sheet(isPresented: $relating) {
            if let member {
                RelationSheet(state: state, memberId: member.memberId, name: member.name, family: $family)
                    .presentationDetents([.medium, .large])
            }
        }
        .confirmationDialog("Remove \(member?.name ?? "")?",
                            isPresented: $asking, titleVisibility: .visible) {
            Button("Remove", role: .destructive) { Task { await remove() } }
        } message: {
            Text("Their relationships go too. People in photos linked to them stay, unlinked.")
        }
    }

    private func load() async {
        guard let client = state.client else { return }
        do {
            let answer = try await client.family()
            family = answer
            problem = nil
            loaded = true
            if answer.members.contains(where: { $0.memberId == memberId }) {
                photoNames = await FamilyWords.linkedNames(state: state, memberId: memberId)
            } else {
                problem = "No longer in your family."
                dismiss()
            }
        } catch {
            if FamilyWords.cancelled(error) { return }
            if FamilyWords.gone(error) {
                problem = "No longer in your family."
                loaded = true
                dismiss()
            } else {
                problem = LibraryState.message(error)
                loaded = true
            }
        }
    }

    private func setMemorial(_ value: Bool) async {
        guard let client = state.client else { return }
        busy = true
        problem = nil
        do {
            _ = try await client.changeMember(memberId, .memorial(value: value))
        } catch {
            problem = FamilyWords.memberMessage(error)
        }
        busy = false
        state.changed()
    }

    private func remove() async {
        guard let client = state.client else { return }
        busy = true
        problem = nil
        do {
            try await client.removeMember(memberId)
            busy = false
            state.changed()
            dismiss()
        } catch {
            problem = FamilyWords.memberMessage(error)
            busy = false
            await load()
        }
    }
}

/// The sheet "Who is <name> to you?": one of Parent, Child, Partner, Sibling, Relative, Friend, or
/// not related, the present one ticked. Each answer is the family as the server now holds it, put
/// into `family`. Used by the page of an account and the page of a member.
struct RelationSheet: View {
    let state: LibraryState
    let memberId: String
    let name: String
    @Binding var family: Family?

    @Environment(\.dismiss) private var dismiss
    @State private var problem: String?
    @State private var busy = false

    private static let choices: [(RelateChoice, String)] = [
        (.parent, "Parent"), (.child, "Child"), (.partner, "Partner"),
        (.sibling, "Sibling"), (.relative, "Relative"), (.friend, "Friend"),
    ]

    private var current: RelateChoice? {
        family.flatMap { relateChoiceOf(family: $0, otherMemberId: memberId) }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(Self.choices, id: \.1) { choice, label in
                        Button { Task { await send(choice, remove: false) } } label: {
                            HStack {
                                Text(label).foregroundStyle(Palette.ink)
                                Spacer()
                                if current == choice {
                                    Image(systemName: "checkmark").foregroundStyle(Palette.accent)
                                        .accessibilityLabel("Chosen")
                                }
                            }
                        }
                    }
                    Button { if let current { Task { await send(current, remove: true) } } } label: {
                        HStack {
                            Text("Not related").foregroundStyle(Palette.ink)
                            Spacer()
                            if current == nil {
                                Image(systemName: "checkmark").foregroundStyle(Palette.accent)
                                    .accessibilityLabel("Chosen")
                            }
                        }
                    }
                } footer: {
                    if let problem { Text(problem).foregroundStyle(Palette.danger) }
                }
            }
            .disabled(busy)
            .scrollContentBackground(.hidden)
            .background(Palette.bg)
            .navigationTitle("Who is \(name) to you?")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
        }
    }

    private func send(_ choice: RelateChoice, remove: Bool) async {
        guard let client = state.client else { return }
        busy = true
        problem = nil
        do {
            if family?.me == nil { family = try await client.ownMember() }
            family = try await client.relate(choice, other: memberId, remove: remove)
            busy = false
            dismiss()
        } catch {
            problem = FamilyWords.memberMessage(error)
            busy = false
            if let again = try? await client.family() { family = again }
        }
    }
}
