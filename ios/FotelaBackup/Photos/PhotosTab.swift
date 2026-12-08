import SwiftUI

/// The library on the server, newest first, read online: days in justified rows, with the
/// library's name under the title, the account at the top right, and selecting.
struct PhotosTab: View {
    let model: AppModel
    let state: LibraryState
    @State private var accountOpen = false
    @State private var selection = Selection()
    @State private var topDay: [String] = []

    private var total: UInt64 { (state.current?.dated ?? 0) + (state.current?.undated ?? 0) }

    var body: some View {
        NavigationStack {
            content
                .background(Palette.bg)
                .navigationTitle("Photos")
                .navigationBarTitleDisplayMode(selection.on ? .inline : .large)
                .toolbar { toolbar }
        }
        .toolbar(selection.on ? .hidden : .automatic, for: .tabBar)
        .sheet(isPresented: $accountOpen) { AccountSheet(model: model, state: state) }
        #if DEBUG
        .onAppear { if ProcessInfo.processInfo.environment["FOTELA_DEBUG_ACCOUNT"] != nil { accountOpen = true } }
        #endif
        .onChange(of: state.slug) { selection.end() }
    }

    @ToolbarContentBuilder private var toolbar: some ToolbarContent {
        if selection.on {
            ToolbarItem(placement: .topBarLeading) { Button("Cancel") { selection.end() } }
            ToolbarItem(placement: .principal) {
                Text(selection.count == 0 ? "Select items" : "\(selection.count.formatted()) selected")
                    .font(.system(size: 17, weight: .semibold))
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button("Select day") { selection.add(topDay) }.disabled(topDay.isEmpty)
            }
        } else {
            // Select, then the avatar at the top right, each in a glass shape of its own.
            if total > 0 {
                ToolbarItem(placement: .topBarTrailing) { Button("Select") { selection.start() } }
                ToolbarSpacer(.fixed, placement: .topBarTrailing)
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button { accountOpen = true } label: { avatar }
                    .accessibilityLabel(model.needsLogin
                        ? "Account and sync: sync has stopped" : "Account and sync: up to date")
            }
        }
    }

    private var avatar: some View {
        Avatar(name: state.accountName ?? model.settings?.login ?? "?", size: 28)
            .padding(2)
            .overlay(Circle().strokeBorder(model.needsLogin ? Palette.danger : Palette.accent, lineWidth: 2))
            .overlay(alignment: .topTrailing) {
                if model.needsLogin {
                    Circle().fill(Palette.danger).frame(width: 14, height: 14)
                        .overlay(Circle().strokeBorder(Palette.bg, lineWidth: 2))
                        .offset(x: 4, y: -4)
                }
            }
    }

    @ViewBuilder private var content: some View {
        if let problem = state.problem {
            notice {
                Text(problem).font(.system(size: 15)).foregroundStyle(Palette.danger).multilineTextAlignment(.center)
                Button("Try again") { Task { await state.load(settings: model.settings) } }.buttonStyle(.wideSoft)
            }
        } else if !state.loadedOnce {
            ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let slug = state.slug, let client = state.client, let thumbnails = state.thumbnails {
            if total == 0 {
                ScrollView {
                    libraryLine
                    empty
                }
                .refreshable { await state.refresh() }
            } else {
                // A new device id (after logging in again) means a new token: the timeline starts again with it.
                TimelineView(slug: slug, client: client, thumbnails: thumbnails, state: state,
                             selection: selection, topDay: $topDay) { libraryLine }
                    .id([slug, model.settings?.deviceID ?? ""])
            }
        } else {
            notice { Text("This account has no library to show.").font(.system(size: 15)).foregroundStyle(Palette.muted) }
        }
    }

    private func notice<C: View>(@ViewBuilder _ body: () -> C) -> some View {
        VStack(spacing: 12, content: body).padding(24).frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    /// "<library> · <N items>", a menu of the libraries when there are two or more.
    @ViewBuilder private var libraryLine: some View {
        if let current = state.current {
            let text = "\(current.name) · \(DayHeading.items(Int(total)))"
            Group {
                if state.libraries.count >= 2 {
                    Menu {
                        ForEach(state.libraries, id: \.slug) { l in
                            Button { state.choose(l.slug) } label: {
                                if l.slug == current.slug { Label(l.name, systemImage: "checkmark") } else { Text(l.name) }
                            }
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Text(text)
                            Image(systemName: "chevron.down").font(.system(size: 12, weight: .semibold))
                        }
                    }
                } else {
                    Text(text)
                }
            }
            .font(.system(size: 15))
            .foregroundStyle(Palette.muted)
            .padding(.horizontal, 16)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var empty: some View {
        VStack(spacing: 12) {
            Image(systemName: "photo").font(.system(size: 26)).foregroundStyle(Palette.tintInk)
                .frame(width: 64, height: 64).background(Palette.tint, in: Circle())
            Text("No photos yet").font(.system(size: 20, weight: .bold)).foregroundStyle(Palette.ink)
            Text("Photos from this phone appear here as they sync. Photos added on the web page or from a watched folder appear too.")
                .font(.system(size: 15)).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
            Button("Sync settings") { accountOpen = true }.buttonStyle(.wideSoft).padding(.horizontal, 24).padding(.top, 8)
        }
        .padding(.horizontal, 32).padding(.top, 80)
        .frame(maxWidth: .infinity)
    }
}
