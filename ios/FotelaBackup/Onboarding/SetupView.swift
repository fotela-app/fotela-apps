import Photos
import SwiftUI

/// Shown once after logging in: which photos to sync.
struct SetupView: View {
    @Bindable var model: AppModel
    /// Called after "Start sync" or "Not now".
    let onDone: () -> Void
    @State private var scope: Settings.Scope = .everything
    /// While "Start sync" is at work: a second tap would ask iOS to switch on twice.
    @State private var starting = false
    /// The number of photos and videos, read only when access is already given.
    @State private var photoCount: Int?

    var body: some View {
        // The screen's height, and more where the text is larger: then it scrolls.
        GeometryReader { proxy in
            ScrollView { content.frame(minHeight: proxy.size.height, alignment: .topLeading) }
                .scrollBounceBehavior(.basedOnSize)
        }
        .background(Palette.bg.ignoresSafeArea())
        .task {
            if model.photoAccess == .authorized || model.photoAccess == .limited {
                photoCount = PHAsset.fetchAssets(with: nil).count
            }
        }
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 10) {
                Image(systemName: "icloud.and.arrow.up")
                    .font(.system(size: 28, weight: .medium))  // fixed: an icon inside a fixed 64-pt circle
                    .foregroundStyle(Palette.tintInk)
                    .frame(width: 64, height: 64)
                    .background(Palette.tint, in: Circle())
                    .accessibilityHidden(true)
                Text("Sync this phone")
                    .scaledFont(28, weight: .bold)
                    .foregroundStyle(Palette.ink)
                if let s = model.settings {
                    // A code may have been someone else's: whose account this is, before anything is sent.
                    Text("Logged in as \(Text(model.account?.words ?? s.login).bold()) on \(Text(serverName(address: s.server.absoluteString)).bold()).")
                        .font(.body)
                        .foregroundStyle(Palette.ink)
                    Text("New photos go to \(s.libraryName) on \(s.server.host() ?? s.server.absoluteString) on their own, also when fotela is closed.")
                        .font(.body)
                        .foregroundStyle(Palette.muted)
                }
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 24)

            Text("Which photos")
                .scaledFont(13)
                .foregroundStyle(Palette.muted)
                .padding(.horizontal, 32)
                .padding(.bottom, 6)
            VStack(spacing: 0) {
                scopeRow(.everything, title: "Everything, older photos too", detail: everythingDetail)
                Rectangle().fill(Palette.line).frame(height: 1)
                scopeRow(.fromNow, title: "Only photos taken from now on", detail: "Good when the server already has your older photos.")
            }
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 22))
            .padding(.horizontal, 16)

            if let accessNote {
                Text(accessNote)
                    .scaledFont(13)
                    .foregroundStyle(Palette.muted)
                    .padding(.horizontal, 32)
                    .padding(.top, 14)
            }

            Spacer(minLength: 24)
            if let problem = model.problem {
                Text(problem)
                    .font(.callout)
                    .foregroundStyle(Palette.danger)
                    .padding(.horizontal, 32)
                    .padding(.bottom, 10)
            }
            VStack(spacing: 10) {
                Button("Start sync") {
                    guard !starting else { return }
                    starting = true
                    Task {
                        defer { starting = false }
                        await model.askForPhotos()
                        if model.photoAccess == .authorized {
                            model.setBackground(true, scope: scope)
                        } else {
                            model.chooseScope(scope)
                        }
                        if model.problem == nil { onDone() }
                    }
                }
                .buttonStyle(.wideFill)
                .disabled(starting)
                Button("Not now") { onDone() }
                    .buttonStyle(.widePlain)
            }
            .padding(.horizontal, 16)
        }
        .padding(.top, 70)
        .padding(.bottom, 34)
        .frame(maxWidth: .infinity, alignment: .topLeading)
    }

    /// Nothing with access to all photos: the heading already says what happens.
    private var accessNote: String? {
        switch model.photoAccess {
        case .authorized: nil
        case .limited: "fotela sees only the photos you chose. With only some, photos go up only while the app is open; allow all photos in Settings for sync in the background."
        default: "iOS asks next whether fotela may see your photos. Sync needs all of them; with only some, photos go up only while the app is open."
        }
    }

    private var everythingDetail: String {
        let older = "While the app is open, older ones are checked with the server first, so what it already has is not sent again."
        guard let photoCount else { return older }
        return "\(photoCount.formatted()) photos and videos. \(older)"
    }

    /// One radio row: a filled accent circle when it is the choice.
    private func scopeRow(_ value: Settings.Scope, title: String, detail: String) -> some View {
        let chosen = scope == value
        return Button {
            scope = value
        } label: {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: chosen ? "largecircle.fill.circle" : "circle")
                    .scaledFont(22)
                    .foregroundStyle(Palette.accent)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(Palette.ink)
                    Text(detail)
                        .scaledFont(13)
                        .foregroundStyle(Palette.muted)
                }
                Spacer(minLength: 0)
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}
