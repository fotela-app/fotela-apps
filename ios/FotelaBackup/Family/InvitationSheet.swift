import SwiftUI
import UIKit

/// An invitation shown again from the list, until it is used.
struct InvitationSheet: View {
    let state: LibraryState
    let linkId: String

    @Environment(\.dismiss) private var dismiss
    @State private var answer: InvitationAgain?
    @State private var problem: String?
    @State private var gone = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Spacer()
                    Button { dismiss() } label: { Image(systemName: "xmark").scaledFont(14, weight: .semibold) }
                        .buttonStyle(.glass).buttonBorderShape(.circle)
                        .accessibilityLabel("Close")
                }
                if let problem { Text(problem).scaledFont(14).foregroundStyle(Palette.danger) }
                if gone {
                    Text("This invitation is no longer there.").foregroundStyle(Palette.muted)
                } else if let answer {
                    if answer.token != nil || answer.invitation.state == "live", let base = state.client?.base.absoluteString {
                        InvitationCard(invitation: answer.invitation,
                                       link: answer.token.map { invitationLink(server: base, token: $0) }) {
                            await takeBack(answer.invitation.linkId)
                        }
                    } else {
                        Text(Self.words(for: answer.invitation)).foregroundStyle(Palette.muted)
                    }
                } else if problem == nil {
                    ProgressView().frame(maxWidth: .infinity)
                }
            }
            .padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 24)
        }
        .background(Palette.surface)
        .presentationDetents([.large])
        .task(id: state.generation) { await load() }
    }

    private static func words(for invitation: Invitation) -> String {
        switch invitation.state {
        case "used": "\(invitation.name) has joined."
        case "ended": "This invitation ended before it was used."
        default: "This invitation was taken back."
        }
    }

    private func takeBack(_ id: String) async {
        guard let client = state.client else { return }
        do {
            _ = try await client.withdrawInvitation(id)
            dismiss()
            state.changed()
        } catch {
            problem = LibraryState.message(error)
        }
    }

    private func load() async {
        guard let client = state.client else { return }
        do {
            answer = try await client.invitation(linkId)
            problem = nil
        } catch let e as ServerError where e.status == 404 {
            gone = true
            answer = nil
        } catch {
            problem = LibraryState.message(error)
        }
    }
}

/// An invitation: its QR code, the link to send, and taking it back. Used by the form after it
/// makes one and by `InvitationSheet`; the token lives only in the view that holds the link.
struct InvitationCard: View {
    let invitation: Invitation
    /// Nil for an administrator's invitation opened again: the server gives its link only when it is made.
    let link: String?
    var shownOnce = false
    let onTakeBack: () async -> Void

    @State private var copied = false
    @State private var confirming = false

    var body: some View {
        VStack(spacing: 16) {
            Text("\(invitation.name)’s invitation").scaledFont(20, weight: .bold).foregroundStyle(Palette.ink)
            if let link {
                QRCodeImage(text: link)
                Text("\(invitation.name) points a phone’s camera at this, then chooses a login and password.")
                    .scaledFont(14).foregroundStyle(Palette.muted)
                // Side by side, or one above the other when the largest text would not fit beside.
                HStack(spacing: 28) { shareButtons(link) }
                if shownOnce {
                    Text("This link is shown only now: it cannot be shown again.")
                        .scaledFont(14, weight: .semibold).foregroundStyle(Palette.ink)
                }
            } else {
                Text("The link of an invitation for an administrator is shown once, when it is made. If it is lost, take the invitation back and make a new one.")
                    .scaledFont(17).foregroundStyle(Palette.ink)
            }
            if let ends = invitation.ends {
                Text("Works once, until \(Ends.text(ends, Date.FormatStyle().day().month(.wide).year())).")
                    .scaledFont(13).foregroundStyle(Palette.muted)
            }
            Button("Take the invitation back", role: .destructive) { confirming = true }
                .buttonStyle(.widePlain).foregroundStyle(Palette.danger)
        }
        .multilineTextAlignment(.center)
        .confirmationDialog("Take back \(invitation.name)’s invitation?", isPresented: $confirming, titleVisibility: .visible) {
            Button("Take the invitation back", role: .destructive) { Task { await onTakeBack() } }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("The link stops working at once.")
        }
    }

    /// Two round buttons, an icon each: send (filled) and copy (soft); the words are their labels.
    @ViewBuilder private func shareButtons(_ link: String) -> some View {
        if let url = URL(string: link) {
            ShareLink(item: url) { IconCircle(symbol: "square.and.arrow.up") }
                .accessibilityLabel("Send the link")
        }
        Button {
            UIPasteboard.general.string = link
            copied = true
            Task {
                try? await Task.sleep(for: .seconds(2))
                copied = false
            }
        } label: {
            IconCircle(symbol: copied ? "checkmark" : "doc.on.doc", filled: false)
        }
        .accessibilityLabel(copied ? "Copied" : "Copy the link")
    }
}
