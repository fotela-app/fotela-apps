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
                    if let token = answer.token, let base = state.client?.base.absoluteString {
                        InvitationCard(invitation: answer.invitation, link: invitationLink(server: base, token: token)) {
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
    let link: String
    let onTakeBack: () async -> Void

    @State private var copied = false
    @State private var confirming = false

    var body: some View {
        VStack(spacing: 16) {
            Text("\(invitation.name)’s invitation").scaledFont(20, weight: .bold).foregroundStyle(Palette.ink)
            QRCodeImage(text: link)
            Text("\(invitation.name) points a phone’s camera at this, then chooses a login and password.")
                .scaledFont(14).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
            // Side by side, or one above the other when the largest text would not fit beside.
            HStack(spacing: 28) { shareButtons }
            if let ends = invitation.ends {
                Text("Works once, until \(Ends.text(ends, Date.FormatStyle().day().month(.wide).year())).")
                    .scaledFont(13).foregroundStyle(Palette.muted)
            }
            Button("Take the invitation back", role: .destructive) { confirming = true }
                .buttonStyle(.widePlain).foregroundStyle(Palette.danger)
        }
        .confirmationDialog("Take back \(invitation.name)’s invitation?", isPresented: $confirming, titleVisibility: .visible) {
            Button("Take the invitation back", role: .destructive) { Task { await onTakeBack() } }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("The link stops working at once.")
        }
    }

    /// Two round buttons, an icon each: send (filled) and copy (soft); the words are their labels.
    @ViewBuilder private var shareButtons: some View {
        if let url = URL(string: link) {
            ShareLink(item: url) { circle("square.and.arrow.up", fill: Palette.accent, ink: Palette.onAccent) }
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
            circle(copied ? "checkmark" : "doc.on.doc", fill: Palette.tint, ink: Palette.tintInk)
        }
        .accessibilityLabel(copied ? "Copied" : "Copy the link")
    }

    private func circle(_ symbol: String, fill: Color, ink: Color) -> some View {
        Image(systemName: symbol)
            .font(.system(size: 22, weight: .semibold)) // fixed: a glyph in a circle of a set size
            .foregroundStyle(ink)
            .frame(width: 60, height: 60)
            .background(fill, in: Circle())
            .contentShape(Circle())
    }
}
