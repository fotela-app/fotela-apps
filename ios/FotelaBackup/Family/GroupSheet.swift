import SwiftUI

/// Making a group, or renaming, filling and removing one, for an administrator: as the web page's
/// group dialog. The name, who is in it (every account not removed), then Make the group or Save;
/// Remove the group asks first, saying what stops being shared.
struct GroupSheet: View {
    let state: LibraryState
    /// The group changed; nil makes a new one.
    let group: SharingGroup?
    /// The accounts that may be members.
    let accounts: [ManagedAccount]
    let onDone: () -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var name: String
    @State private var members: [String]
    @State private var asking = false
    @State private var sending = false
    @State private var problem: String?

    init(state: LibraryState, group: SharingGroup?, accounts: [ManagedAccount], onDone: @escaping () -> Void) {
        self.state = state
        self.group = group
        self.accounts = accounts
        self.onDone = onDone
        _name = State(initialValue: group?.name ?? "")
        _members = State(initialValue: group?.members.map(\.accountId) ?? [])
    }

    private var title: String { group.map { "Edit \($0.name)" } ?? "New group" }
    private var usable: Bool { checkGroupName(name: name) != nil }
    private var people: [ManagedAccount] { accounts.filter { !$0.removed } }

    var body: some View {
        NavigationStack {
            form
                .toolbar(.hidden, for: .navigationBar)
                // The title at the left and the close button, as the sheet's own head.
                .safeAreaInset(edge: .top, spacing: 0) {
                    HStack {
                        Text(title).scaledFont(20, weight: .bold).foregroundStyle(Palette.ink)
                            .lineLimit(2).accessibilityAddTraits(.isHeader)
                        Spacer()
                        Button { onDone() } label: {
                            Image(systemName: "xmark").font(.system(size: 14, weight: .semibold))  // fixed: an icon inside a fixed 36-pt circle
                                .frame(width: 36, height: 36)
                                .background(Palette.field, in: Circle())
                        }
                        .foregroundStyle(Palette.ink)
                        .frame(minWidth: 44, minHeight: 44)
                        .accessibilityLabel("Cancel")
                    }
                    .padding(.leading, 20).padding(.trailing, 12).padding(.top, 14).padding(.bottom, 4)
                    .background(Palette.bg)
                }
        }
        .presentationDetents([.large])
        .confirmationDialog(group.map { "Remove the group \($0.name)?" } ?? "", isPresented: $asking, titleVisibility: .visible) {
            Button("Remove the group", role: .destructive) { Task { await remove() } }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("What was shared with the group stops being shared with its members, unless it was also shared with them by name.")
        }
    }

    private var form: some View {
        Form {
            Section {
                if dynamicTypeSize.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 4) { Text("Name"); field }
                } else {
                    HStack(spacing: 12) { Text("Name").frame(minWidth: 80, alignment: .leading); field }
                }
            }
            Section("Who is in it") {
                if people.isEmpty {
                    Text("There are no accounts yet.").foregroundStyle(Palette.muted)
                }
                ForEach(people, id: \.accountId) { account in
                    memberRow(account)
                }
            }
            Section {
                if let problem { Text(problem).scaledFont(14).foregroundStyle(Palette.danger) }
                Button { Task { await save() } } label: {
                    Text(group == nil ? "Make the group" : "Save").frame(maxWidth: .infinity)
                }
                .buttonStyle(.wideFill)
                .disabled(!usable || sending)
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets())
                if group != nil {
                    Button(role: .destructive) { asking = true } label: {
                        Text("Remove the group").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.widePlain)
                    .disabled(sending)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
                }
            }
        }
        .scrollContentBackground(.hidden)
        .contentMargins(.top, 0, for: .scrollContent)
        .listSectionSpacing(18)
        .background(Palette.bg)
    }

    private var field: some View {
        TextField("Name", text: $name)
            .textInputAutocapitalization(.words)
            .submitLabel(.done)
            .accessibilityLabel("Name")
            .onChange(of: name) { _, new in
                // As the page's field: at most 64 characters.
                if new.count > 64 { name = String(new.prefix(64)) }
            }
    }

    private func memberRow(_ account: ManagedAccount) -> some View {
        let on = members.contains(account.accountId)
        return Button {
            if on { members.removeAll { $0 == account.accountId } } else { members.append(account.accountId) }
        } label: {
            HStack(spacing: 12) {
                MemberAvatar(client: state.client, name: account.name, memberId: nil, hasPicture: false, size: 32)
                Text(account.name).foregroundStyle(Palette.ink)
                Spacer()
                Image(systemName: on ? "checkmark.square.fill" : "square")
                    .scaledFont(24).foregroundStyle(on ? Palette.accent : Palette.muted)
                    .accessibilityHidden(true)
            }
            .contentShape(Rectangle())
        }
        .accessibilityAddTraits(on ? .isSelected : [])
        .accessibilityValue(on ? "In the group" : "Not in the group")
    }

    /// Makes the group, or sends only what changed (nothing at all when nothing did).
    private func save() async {
        guard let client = state.client else { return }
        sending = true
        defer { sending = false }
        problem = nil
        do {
            if let group {
                if let body = try groupChangeBody(group: group, name: name, members: members) {
                    _ = try await client.post(groupChangePath(groupId: group.groupId), body: body)
                }
            } else {
                _ = try await client.post(groupCreatePath(), body: try groupCreateBody(name: name, members: members))
            }
            onDone()
        } catch {
            problem = Self.message(error)
        }
    }

    private func remove() async {
        guard let client = state.client, let group else { return }
        sending = true
        defer { sending = false }
        problem = nil
        do {
            _ = try await client.post(groupRemovePath(groupId: group.groupId), body: "{}")
            onDone()
        } catch {
            problem = Self.message(error)
        }
    }

    /// By the status: 409 is a name another group has.
    static func message(_ error: Error) -> String {
        if let e = error as? ServerError, e.status == 409 { return "Another group already has that name." }
        return LibraryState.message(error)
    }
}
