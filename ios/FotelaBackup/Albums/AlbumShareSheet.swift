import SwiftUI

/// Showing an album to people on the server: the switch, who sees it, and "Send copies to another app".
struct AlbumShareSheet: View {
    let state: LibraryState
    let client: LibraryClient
    let albumId: String
    let items: [TimelineItem]

    @Environment(\.dismiss) private var dismiss
    @State private var album: Album?
    @State private var people: [Person] = []
    @State private var groups: [SharingGroup] = []
    @State private var problem: String?
    @State private var copying = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                HStack {
                    Text("Share this album").font(.system(size: 20, weight: .bold)).foregroundStyle(Palette.ink)
                    Spacer()
                    Button { dismiss() } label: { Image(systemName: "xmark").font(.system(size: 14, weight: .semibold)) }
                        .buttonStyle(.glass).buttonBorderShape(.circle)
                        .accessibilityLabel("Close")
                }
                .padding(.bottom, 10)
                if let problem { Text(problem).font(.system(size: 14)).foregroundStyle(Palette.danger).padding(.bottom, 8) }
                Toggle(isOn: Binding(get: { album?.shared ?? false }, set: { set(shared: $0) })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Show it to people on this server").fontWeight(.semibold).foregroundStyle(Palette.ink)
                        Text("They see these photos, not the rest of the library").font(.system(size: 13)).foregroundStyle(Palette.muted)
                    }
                }
                .tint(Palette.accent)
                .padding(.horizontal, 16).padding(.vertical, 12)
                .background(Palette.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                Text("People").font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.muted)
                    .padding(.top, 18).padding(.bottom, 6).padding(.horizontal, 4)
                if people.isEmpty {
                    Text("No one else has an account on this server.").foregroundStyle(Palette.muted).padding(.horizontal, 4)
                } else {
                    VStack(spacing: 0) {
                        ForEach(people, id: \.accountId) { person in
                            let on = album?.people.contains { $0.accountId == person.accountId } ?? false
                            Button { toggle(person, on: on) } label: {
                                HStack(spacing: 12) {
                                    Avatar(name: person.name, size: 32)
                                    Text(person.name).foregroundStyle(Palette.ink)
                                    Spacer()
                                    Image(systemName: on ? "checkmark.circle.fill" : "circle")
                                        .font(.system(size: 22)).foregroundStyle(on ? Palette.accent : Palette.muted)
                                }
                                .padding(.horizontal, 16).padding(.vertical, 10)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(person.name)
                            .accessibilityAddTraits(on ? .isSelected : [])
                        }
                    }
                    .background(Palette.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                }
                if !groups.isEmpty {
                    Text("Groups").font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.muted)
                        .padding(.top, 18).padding(.bottom, 6).padding(.horizontal, 4)
                    VStack(spacing: 0) {
                        ForEach(groups, id: \.groupId) { group in
                            let on = album?.groups.contains { $0.groupId == group.groupId } ?? false
                            Button { toggle(group, on: on) } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: "person.3").font(.system(size: 16)).foregroundStyle(Palette.accent)
                                        .frame(width: 32, height: 32).accessibilityHidden(true)
                                    Text(group.name).foregroundStyle(Palette.ink)
                                    Spacer()
                                    Image(systemName: on ? "checkmark.circle.fill" : "circle")
                                        .font(.system(size: 22)).foregroundStyle(on ? Palette.accent : Palette.muted)
                                }
                                .padding(.horizontal, 16).padding(.vertical, 10)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(group.name)
                            .accessibilityAddTraits(on ? .isSelected : [])
                        }
                    }
                    .background(Palette.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                }
                CollectSection(state: state, client: client, albumId: albumId).padding(.top, 18)
                Button { copying = true } label: {
                    Label("Send copies to another app", systemImage: "square.and.arrow.up").font(.system(size: 16, weight: .semibold))
                }
                .buttonStyle(.wideSoft).padding(.top, 18)
            }
            .padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 24)
        }
        .background(Palette.surface)
        .presentationDetents([.medium, .large])
        .sheet(isPresented: $copying) {
            ShareOriginalsSheet(client: client, items: items) { copying = false }
        }
        .task(id: state.generation) { await load() }
    }

    private func load() async {
        do {
            album = try await client.album(albumId)
            people = try await client.people()
            groups = try await client.groups()
            problem = nil
        } catch {
            problem = LibraryState.message(error)
        }
    }

    private func set(shared: Bool) {
        send(.albumShare(albumId: albumId, shared: shared))
    }

    private func toggle(_ person: Person, on: Bool) {
        send(on ? .albumRevoke(albumId: albumId, accountId: person.accountId)
                : .albumGrant(albumId: albumId, accountId: person.accountId))
    }

    private func toggle(_ group: SharingGroup, on: Bool) {
        send(on ? .albumRevokeGroup(albumId: albumId, groupId: group.groupId)
                : .albumGrantGroup(albumId: albumId, groupId: group.groupId))
    }

    private func send(_ change: Change) {
        Task {
            do {
                try await Changes.apply(change, state: state)
                album = try await client.album(albumId)
                problem = nil
            } catch {
                problem = LibraryState.message(error)
            }
        }
    }
}
