import LocalAuthentication
import SwiftUI

/// A sign-in link the app was opened with (`fotela://sign-in#o=…&c=…`, from a browser's QR code),
/// or why it cannot be used. The code lives only here and in the sheet's state.
struct OpenedSignIn: Identifiable {
    let id = UUID()
    var link: SignInLink?
    var problem: String?

    init(url: URL, loggedIn: Bool) {
        guard let link = try? readSignInLink(link: url.absoluteString) else {
            problem = "This is not a fotela sign-in link."
            return
        }
        guard loggedIn else {
            problem = "Set up sync on this phone first. A browser is signed in as the account this phone uses."
            return
        }
        self.link = link
    }
}

/// Asks for Face ID, Touch ID or the phone's passcode. Nil when the owner proved it, otherwise
/// what to tell them.
@MainActor
func confirmOwner(_ reason: String) async -> String? {
    let context = LAContext()
    var error: NSError?
    guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) else {
        return "This phone has no passcode. Set one in Settings first: it guards what this phone can do on your server."
    }
    do {
        return try await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason) ? nil : "Not confirmed."
    } catch {
        return "Not confirmed."
    }
}

/// The sign-in routes of the app contract. The core builds the paths and bodies and reads the
/// answers; decisions are by status and code.
extension LibraryClient {
    func lookAtSignIn(code: String) async throws -> SignInAsking {
        let data = try await post(signInLookPath(), body: signInLookBody(code: code))
        return try readSignInAsking(json: String(decoding: data, as: UTF8.self))
    }

    /// With a number, approves; without, refuses.
    func answerSignIn(code: String, number: UInt32?) async throws {
        _ = try await post(signInApprovePath(), body: signInApproveBody(code: code, number: number))
    }

    /// Sets this account's password without the current one: only a device token may. Every
    /// other device and browser of the account is signed out; this phone keeps its token.
    func setNewPassword(_ new: String) async throws {
        _ = try await post(ownPasswordPath(), body: try newPasswordBody(new: new))
    }
}

/// What the phone asks before a browser is signed in: which browser, from where, and which of
/// three numbers the browser shows. Face ID before the number is sent.
struct SignInSheet: View {
    let model: AppModel
    let link: SignInLink
    @Environment(\.dismiss) private var dismiss

    private enum Phase {
        case looking
        case asking(SignInAsking)
        case sending
        case done(String)
        case problem(String)
    }

    @State private var phase = Phase.looking
    @State private var notConfirmed: String?
    @Environment(\.dynamicTypeSize) private var typeSize

    private var client: LibraryClient? {
        guard let settings = model.settings, let token = Token.load() else { return nil }
        return LibraryClient(base: settings.server, token: token)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    content
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .background(Palette.bg)
            .navigationTitle("Sign in on a browser")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { dismiss() } label: { Image(systemName: "xmark") }
                        .accessibilityLabel("Close")
                }
            }
        }
        .task { await look() }
    }

    @ViewBuilder private var content: some View {
        switch phase {
        case .looking, .sending:
            ProgressView().frame(maxWidth: .infinity)
        case .asking(let asking):
            asked(asking)
        case .done(let text):
            Label(text, systemImage: "checkmark.circle")
                .scaledFont(17)
                .foregroundStyle(Palette.ink)
            Button("Done") { dismiss() }.buttonStyle(.wideFill)
        case .problem(let text):
            Text(text).scaledFont(17).foregroundStyle(Palette.ink)
            Button("Close") { dismiss() }.buttonStyle(.wideSoft)
        }
    }

    @ViewBuilder private func asked(_ asking: SignInAsking) -> some View {
        let started = Date(timeIntervalSince1970: TimeInterval(asking.started))
        Text("\(Text(asking.browser).bold()) at \(asking.address) asks to sign in as \(Text(model.settings?.login ?? "you").bold()), at \(started.formatted(date: .omitted, time: .shortened)).")
            .scaledFont(17)
            .foregroundStyle(Palette.ink)
        Text("Only if you are signing in on that browser yourself. Never for someone who sent you a code.")
            .scaledFont(15)
            .foregroundStyle(Palette.muted)
        Text("Which number does the browser show?")
            .scaledFont(17, weight: .semibold)
            .foregroundStyle(Palette.ink)
        // Side by side; one above the other at the accessibility text sizes, where three do not fit.
        let row = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 12)) : AnyLayout(HStackLayout(spacing: 12))
        row {
            ForEach(asking.choices, id: \.self) { number in
                Button { Task { await approve(number) } } label: {
                    Text("\(number)")
                        .scaledFont(34, weight: .bold)
                        .monospacedDigit()
                        .frame(maxWidth: .infinity, minHeight: 72)
                }
                .buttonStyle(.bordered)
                .tint(Palette.accent)
                .accessibilityLabel("The browser shows \(number)")
            }
        }
        if let notConfirmed {
            Text(notConfirmed).scaledFont(14).foregroundStyle(Palette.danger)
        }
        Button("Not me", role: .destructive) { Task { await refuse() } }
            .buttonStyle(.widePlain)
    }

    private func look() async {
        guard let client, let base = model.settings?.server else {
            phase = .problem("Set up sync on this phone first.")
            return
        }
        do {
            phase = .asking(try await client.lookAtSignIn(code: link.code))
        } catch let e as ServerError where e.status == 404 {
            if sameServer(origin: link.origin, base: base.absoluteString) {
                phase = .problem("This sign-in has ended or was already used. Start again on the browser.")
            } else {
                let other = URL(string: link.origin)?.host() ?? link.origin
                phase = .problem("This code is for another fotela server, \(other). This phone signs in to \(base.host() ?? base.absoluteString).")
            }
        } catch {
            phase = .problem(LibraryState.message(error))
        }
    }

    private func approve(_ number: UInt32) async {
        guard let client else { return }
        if let why = await confirmOwner("Sign in on the browser") {
            notConfirmed = why
            return
        }
        notConfirmed = nil
        phase = .sending
        do {
            try await client.answerSignIn(code: link.code, number: number)
            phase = .done("Signed in. You can go back to the browser.")
        } catch let e as ServerError where e.status == 403 && e.code == "wrong_number" {
            phase = .problem("That was not the number. The browser has to start again.")
        } catch let e as ServerError where e.status == 404 {
            phase = .problem("This sign-in has ended. Start again on the browser.")
        } catch {
            phase = .problem(LibraryState.message(error))
        }
    }

    private func refuse() async {
        guard let client else { return }
        phase = .sending
        do {
            try await client.answerSignIn(code: link.code, number: nil)
            phase = .done("Refused. The browser was not signed in.")
        } catch let e as ServerError where e.status == 404 {
            phase = .done("This sign-in had already ended. The browser was not signed in.")
        } catch {
            phase = .problem(LibraryState.message(error))
        }
    }
}

/// One link that cannot be used, said in a sheet.
struct SignInProblemSheet: View {
    let text: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(text).scaledFont(17).foregroundStyle(Palette.ink)
            Button("Close") { dismiss() }.buttonStyle(.wideSoft)
        }
        .padding(20)
        .presentationDetents([.medium])
        .background(Palette.bg)
    }
}
