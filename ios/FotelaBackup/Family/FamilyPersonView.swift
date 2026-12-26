import SwiftUI
import UIKit

/// An administrator's view of one account: who they are to you, what they can see and at what
/// level, their devices, their role and end date, a reset link, turning them off, removing them.
/// Every change sends one route and then reads everything again, so the page shows what the server
/// holds; a refusal is a line under the section it came from.
struct FamilyPersonView: View {
    let state: LibraryState
    let accountId: String

    private enum Part { case relation, grants, devices, account }

    @Environment(\.dismiss) private var dismiss
    @State private var accounts: [ManagedAccount] = []
    @State private var family: Family?
    @State private var ownId: String?
    @State private var devices: [DeviceInfo] = []
    @State private var photoNames: [String] = []
    @State private var loaded = false
    @State private var gone = false
    @State private var problems: [Part: String] = [:]
    @State private var busy = false

    @State private var end: EndChoice = .never
    @State private var relating = false
    @State private var askingDevice: DeviceInfo?
    @State private var askingOff = false
    @State private var askingReset = false
    @State private var askingRemove = false
    @State private var choosingOwners = false
    @State private var ownersChosen = false
    @State private var owners: [String: String] = [:]
    @State private var own = OwnPassword()
    /// The reset link, with its token, while the sheet that shows it is open: nowhere else.
    @State private var reset: ResetLink?

    private var account: ManagedAccount? { accounts.first { $0.accountId == accountId } }
    private var member: FamilyMember? { family?.members.first { $0.accountId == accountId } }

    private var controls: PersonControls? {
        guard account != nil else { return nil }
        return personControls(viewer: Viewer(accountId: ownId, administrator: state.administrator),
                              accountId: accountId, accounts: accounts, now: nowSeconds())
    }

    var body: some View {
        ScrollViewReader { page in
            List {
                if gone {
                    Section { Text("This account is no longer there.").foregroundStyle(Palette.muted) }
                } else if let account, let controls {
                    head(account)
                    Section {
                        // Nobody is related to themselves: on their own page only "In photos" shows.
                        if accountId == ownId {
                            EmptyView()
                        } else if let member {
                            Button { relating = true } label: { FamilyWords.relationRow(member) }
                                .foregroundStyle(Palette.ink)
                        } else {
                            Text("Not related to you yet").scaledFont(17).foregroundStyle(Palette.ink)
                        }
                        FamilyWords.photosRow(photoNames)
                    } footer: { problem(.relation) }
                    canSee(account, controls)
                    accountSection(account, controls)
                } else if !loaded {
                    ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
                }
            }
            // It stands under the last button, which can be below the screen. A list scrolls to a row
            // and not to a footer, and only as far as it was long before the words were laid out.
            .task(id: problems[.account]) {
                guard let text = problems[.account] else { return }
                AccessibilityNotification.Announcement(text).post()
                try? await Task.sleep(for: .milliseconds(100))
                withAnimation { page.scrollTo(Part.account, anchor: .top) }
            }
        }
        .scrollContentBackground(.hidden)
        .contentMargins(.top, 0, for: .scrollContent)
        .listSectionSpacing(22)
        .background(Palette.bg)
        .navigationTitle(account?.name ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .disabled(busy)
        .task(id: state.generation) { await load() }
        .refreshable { await load() }
        .asks(own)
        .sheet(isPresented: $relating) {
            if let member {
                RelationSheet(state: state, memberId: member.memberId, name: member.name, family: $family)
                    .presentationDetents([.medium, .large])
            }
        }
        .sheet(isPresented: Binding(get: { reset != nil }, set: { if !$0 { reset = nil } })) {
            if let reset, let client = state.client {
                ResetSheet(name: account?.name ?? "", server: client.base.absoluteString, link: reset)
                    .presentationDetents([.large])
            }
        }
        .sheet(isPresented: $choosingOwners, onDismiss: {
            if ownersChosen { ownersChosen = false; askingRemove = true }
        }) { ownersSheet }
        .confirmationDialog("Turn off \(account?.name ?? "")’s account?", isPresented: $askingOff,
                            titleVisibility: .visible) {
            Button("Turn off account", role: .destructive) { Task { await change(.disabled(value: true)) } }
        } message: {
            Text("They are logged out everywhere and cannot log in until it is turned on again.")
        }
        .confirmationDialog("Make a reset link for \(account?.name ?? "")?", isPresented: $askingReset,
                            titleVisibility: .visible) {
            Button("Make a reset link") { Task { await makeReset() } }
        } message: {
            Text("It works once, for 24 hours. Their password keeps working until it is used.")
        }
        .confirmationDialog("Remove \(account?.name ?? "")?", isPresented: $askingRemove,
                            titleVisibility: .visible) {
            Button("Remove", role: .destructive) { Task { await remove() } }
        } message: {
            Text("Their account goes for good. Their photos and libraries stay.")
        }
    }

    // MARK: Sections

    @ViewBuilder private func problem(_ part: Part) -> some View {
        if let text = problems[part] { Text(text).foregroundStyle(Palette.danger) }
    }

    private func head(_ account: ManagedAccount) -> some View {
        Section {
            VStack(spacing: 2) {
                MemberAvatar(client: state.client, name: account.name, memberId: member?.memberId,
                             hasPicture: member?.hasPicture ?? false, size: 64)
                Text(account.name).scaledFont(24, weight: .bold).foregroundStyle(Palette.ink)
                    .padding(.top, 8)
                Text(headLine(account)).scaledFont(15).foregroundStyle(Palette.muted)
                    .multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity)
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 0, leading: 24, bottom: 0, trailing: 24))
        }
    }

    private func headLine(_ account: ManagedAccount) -> String {
        var parts = [account.login, account.role == "administrator" ? "Administrator" : "Member"]
        if let date = Dates.utcText(account.created) {
            parts.append("Joined " + date.formatted(Date.FormatStyle(date: .abbreviated, time: .omitted)))
        }
        return parts.joined(separator: " · ")
    }

    private func levelWords(_ level: String) -> String {
        level == "owner" ? "Owner" : level == "writer" ? "Can add" : "Can view"
    }

    private func libraryName(_ slug: String) -> String {
        state.libraries.first { $0.slug == slug }?.name ?? slug
    }

    @ViewBuilder private func canSee(_ account: ManagedAccount, _ controls: PersonControls) -> some View {
        Section {
            if account.role == "administrator" {
                Text("Sees every library").scaledFont(17).foregroundStyle(Palette.ink)
            } else {
                ForEach(account.grants, id: \.library) { grant in
                    HStack {
                        Text(libraryName(grant.library)).scaledFont(17).foregroundStyle(Palette.ink)
                        Spacer()
                        if controls.administer && grant.level != "owner" {
                            Menu {
                                Button("Can view") { Task { await setGrant(account, grant.library, "reader") } }
                                Button("Can add") { Task { await setGrant(account, grant.library, "writer") } }
                                Button("Stop sharing", role: .destructive) {
                                    Task { await setGrant(account, grant.library, nil) }
                                }
                            } label: {
                                Text(levelWords(grant.level)).scaledFont(17)
                                Image(systemName: "chevron.up.chevron.down").scaledFont(12)
                            }
                            .foregroundStyle(Palette.muted)
                        } else {
                            Text(levelWords(grant.level)).scaledFont(17).foregroundStyle(Palette.muted)
                        }
                    }
                }
                let others = state.libraries.filter { library in
                    !account.grants.contains { $0.library == library.slug }
                }
                if controls.administer && !others.isEmpty {
                    Menu {
                        ForEach(others, id: \.slug) { library in
                            Button(library.name) { Task { await setGrant(account, library.slug, "reader") } }
                        }
                    } label: {
                        Text("Add a library…").scaledFont(17)
                    }
                    .foregroundStyle(Palette.accent)
                }
            }
        } header: {
            Text("Can see").scaledFont(20, weight: .semibold).foregroundStyle(Palette.muted).textCase(nil)
        } footer: { problem(.grants) }
    }

    /// "Devices  N ›": the account's devices on a page of their own, each removed by a swipe.
    private var devicesRow: some View {
        NavigationLink {
            List {
                Section {
                    if devices.isEmpty {
                        Text("No phone or program is logged in to this account.").foregroundStyle(Palette.muted)
                    }
                    ForEach(devices) { device in
                        VStack(alignment: .leading, spacing: 1) {
                            Text(device.name).scaledFont(17).foregroundStyle(Palette.ink)
                            Text(lastUsed(device)).scaledFont(13).foregroundStyle(Palette.muted)
                        }
                        .swipeActions(edge: .trailing) {
                            Button("Remove", role: .destructive) { askingDevice = device }
                        }
                    }
                } footer: { problem(.devices) }
            }
            .scrollContentBackground(.hidden)
            .background(Palette.bg)
            .navigationTitle("Devices")
            .navigationBarTitleDisplayMode(.inline)
            // On this page, where the swipe is: the page under it cannot show a dialog.
            .confirmationDialog("Remove \(askingDevice?.name ?? "")?",
                                isPresented: Binding(get: { askingDevice != nil }, set: { if !$0 { askingDevice = nil } }),
                                titleVisibility: .visible, presenting: askingDevice) { device in
                Button("Remove", role: .destructive) { Task { await removeDevice(device) } }
            } message: { _ in
                Text("It is logged out at once.")
            }
        } label: {
            HStack {
                Text("Devices").foregroundStyle(Palette.ink)
                Spacer()
                Text("\(devices.count)").foregroundStyle(Palette.muted).monospacedDigit()
            }
            .scaledFont(17)
        }
    }

    private func lastUsed(_ device: DeviceInfo) -> String {
        guard let text = device.lastUsed, let date = Dates.utcText(text) else {
            return "Never used since the server started"
        }
        let when = Date.now.timeIntervalSince(date) < 60 ? "just now" : date.formatted(.relative(presentation: .named))
        return "Last used \(when)"
    }

    @ViewBuilder private func accountSection(_ account: ManagedAccount, _ controls: PersonControls) -> some View {
        if controls.administer {
            Section {
                // Shows what the server holds: a cancelled question leaves it as it was.
                Picker("Role", selection: Binding(get: { account.role }, set: { role in
                    Task { await setRole(role, name: account.name) }
                })) {
                    Text("Member").tag("member")
                    Text("Administrator").tag("administrator")
                }
                .disabled(controls.locked)
                EndPicker(title: "Account ends",
                          offered: [.never, .week, .days30, .date(date: "")],
                          choice: Binding(get: { end }, set: { choice in
                              end = choice
                              Task { await changeEnd(choice) }
                          }))
                    .disabled(controls.locked)
            } footer: {
                if controls.locked {
                    Text("The only administrator cannot be turned off, given an end or made a member.")
                }
            }
        }
        Section {
            devicesRow
            if controls.administer {
                if controls.canReset {
                    Button("Make a reset link") { askingReset = true }.foregroundStyle(Palette.accent)
                }
                Button(account.disabled ? "Turn on account" : "Turn off account") {
                    if account.disabled { Task { await change(.disabled(value: false)) } } else { askingOff = true }
                }
                .foregroundStyle(Palette.ink)
                .disabled(controls.locked)
                .id(Part.account)
                if controls.canRemove {
                    Button("Remove \(account.name)…", role: .destructive) { startRemove(account) }
                }
            }
        } footer: {
            VStack(alignment: .leading, spacing: 6) {
                problem(.devices)
                problem(.account)
            }
        }
    }

    // MARK: Removing

    @ViewBuilder private var ownersSheet: some View {
        let orphans = orphanedLibraries(accountId: accountId, accounts: accounts)
        let candidates = newOwnerCandidates(accountId: accountId, accounts: accounts,
                                            now: nowSeconds(), viewerId: ownId)
        NavigationStack {
            List {
                ForEach(orphans, id: \.self) { slug in
                    Section {
                        if candidates.isEmpty {
                            Text("Nobody can take it.").foregroundStyle(Palette.muted)
                        } else {
                            Picker("Owner", selection: Binding(
                                get: { owners[slug] ?? candidates.first?.accountId ?? "" },
                                set: { owners[slug] = $0 })) {
                                ForEach(candidates, id: \.accountId) { candidate in
                                    Text(candidate.accountId == ownId ? "\(candidate.name) (you)" : candidate.name)
                                        .tag(candidate.accountId)
                                }
                            }
                            .pickerStyle(.inline)
                            .labelsHidden()
                        }
                    } header: {
                        Text("Who gets \(libraryName(slug))?")
                            .scaledFont(17, weight: .semibold).foregroundStyle(Palette.ink).textCase(nil)
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(Palette.bg)
            .navigationTitle("New owners")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { choosingOwners = false } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Continue") { ownersChosen = true; choosingOwners = false }
                        .disabled(candidates.isEmpty)
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func startRemove(_ account: ManagedAccount) {
        problems[.account] = nil
        if orphanedLibraries(accountId: account.accountId, accounts: accounts).isEmpty {
            askingRemove = true
        } else {
            owners = [:]
            choosingOwners = true
        }
    }

    // MARK: Reading and changing

    private func isGone(_ error: Error) -> Bool { FamilyWords.gone(error) }

    private func leave() {
        gone = true
        dismiss()
    }

    private func load() async {
        guard let client = state.client else { return }
        do {
            let own = try await client.ownAccountId()
            let accounts = try await client.accounts()
            let family = try await client.family()
            guard let account = accounts.first(where: { $0.accountId == accountId }) else {
                loaded = true
                leave()
                return
            }
            let devices = try await client.accountDevices(accountId)
            ownId = own
            self.accounts = accounts
            self.family = family
            self.devices = devices
            end = account.ends.flatMap { Dates.utcText($0) }.map { .date(date: EndPicker.text($0)) } ?? .never
            gone = false
            loaded = true
            if let memberId = family.members.first(where: { $0.accountId == accountId })?.memberId {
                photoNames = await FamilyWords.linkedNames(state: state, memberId: memberId)
            } else {
                photoNames = []
            }
        } catch {
            if FamilyWords.cancelled(error) { return }
            loaded = true
            if isGone(error) { leave() } else { problems[.account] = LibraryState.message(error) }
        }
    }

    private func setRole(_ role: String, name: String) async {
        guard role == "administrator" else { return await change(.role(role: role)) }
        let words = OwnPassword.Words(title: "Make \(name) an administrator?",
                                      reason: "They will see every library and can change everything here: people, libraries, backup. Your own password is needed.",
                                      button: "Make administrator")
        await changing(.account) { client in
            _ = try await own.send(words) { try await client.changeAccount(accountId, .role(role: role), current: $0) }
        }
    }

    private func change(_ change: AccountChange, part: Part = .account) async {
        await changing(part) { client in _ = try await client.changeAccount(accountId, change) }
    }

    /// Sends one change, then reads again whatever the answer was.
    private func changing(_ part: Part, _ send: (LibraryClient) async throws -> Void) async {
        guard let client = state.client else { return }
        busy = true
        problems[part] = nil
        var failure: Error?
        do {
            try await send(client)
        } catch {
            failure = error
        }
        await load()
        busy = false
        if let failure {
            if isGone(failure) { leave() } else { problems[part] = FamilyWords.message(failure) }
        } else {
            state.changed()
        }
    }

    private func changeEnd(_ choice: EndChoice) async {
        do {
            let time = try Ends.time(choice)
            await change(.ends(ends: time))
        } catch {
            problems[.account] = "The server did not accept this change."
            await load()
        }
    }

    private func setGrant(_ account: ManagedAccount, _ library: String, _ level: String?) async {
        var grants = account.grants.filter { $0.library != library }
        if let level { grants.append(Grant(library: library, level: level)) }
        await change(.grants(grants: grants), part: .grants)
    }

    private func removeDevice(_ device: DeviceInfo) async {
        guard let client = state.client else { return }
        busy = true
        problems[.devices] = nil
        var failure: Error?
        do {
            try await client.removeAccountDevice(accountId, deviceId: device.deviceId)
        } catch {
            failure = error
        }
        await load()
        busy = false
        if let failure {
            if isGone(failure) { leave() } else { problems[.devices] = LibraryState.message(failure) }
        }
    }

    private func makeReset() async {
        guard let client = state.client else { return }
        busy = true
        problems[.account] = nil
        do {
            let words = OwnPassword.Words(title: "Your password",
                                          reason: "Whoever has the link can log in as \(account?.name ?? "them"), so making it needs your own password.",
                                          button: "Make a reset link")
            reset = try await own.send(words) { try await client.makeResetLink(accountId, current: $0) }
        } catch {
            if isGone(error) { leave() } else { problems[.account] = LibraryState.message(error) }
        }
        busy = false
    }

    private func remove() async {
        guard let client = state.client else { return }
        busy = true
        problems[.account] = nil
        let orphans = orphanedLibraries(accountId: accountId, accounts: accounts)
        let candidates = newOwnerCandidates(accountId: accountId, accounts: accounts,
                                            now: nowSeconds(), viewerId: ownId)
        let chosen = orphans.compactMap { slug -> NewOwner? in
            guard let owner = owners[slug] ?? candidates.first?.accountId else { return nil }
            return NewOwner(library: slug, accountId: owner)
        }
        do {
            _ = try await client.removeAccount(accountId, newOwners: chosen)
            busy = false
            state.changed()
            dismiss()
        } catch {
            if isGone(error) && FamilyWords.status(error) == 404 {
                busy = false
                leave()
                return
            }
            await load()
            busy = false
            problems[.account] = FamilyWords.message(error, remove: true)
        }
    }
}

/// The reset link as a sheet: its QR code, a way to send it and to copy it, and until when it
/// works. The token lives in this sheet's value and goes nowhere else.
private struct ResetSheet: View {
    let name: String
    let server: String
    let link: ResetLink

    @Environment(\.dismiss) private var dismiss
    @State private var copied = false

    private var address: String { resetLink(server: server, token: link.token) }

    private var until: String {
        guard let date = Dates.utcText(link.ends) else { return link.ends }
        return date.formatted(Date.FormatStyle(date: .abbreviated, time: .shortened))
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 18) {
                Text("A link for \(name) to choose a new password.")
                    .scaledFont(17).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
                QRCodeImage(text: address)
                    .accessibilityLabel("QR code of the reset link")
                HStack(spacing: 28) {
                    if let url = URL(string: address) {
                        ShareLink(item: url) { IconCircle(symbol: "square.and.arrow.up") }
                            .accessibilityLabel("Send the link")
                    }
                    Button {
                        UIPasteboard.general.string = address
                        copied = true
                    } label: {
                        IconCircle(symbol: copied ? "checkmark" : "doc.on.doc", filled: false)
                    }
                    .accessibilityLabel(copied ? "Copied" : "Copy the link")
                }
                Text("Works once, until \(until).").scaledFont(13).foregroundStyle(Palette.muted)
                Spacer()
            }
            .padding(24)
            .background(Palette.bg)
            .navigationTitle("Reset link")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
        }
    }
}
