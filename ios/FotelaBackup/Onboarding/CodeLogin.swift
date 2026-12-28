import SwiftUI

/// A link the app was opened with, while the sheet about it is up. Its code lives only here.
struct OpenedLink: Identifiable {
    let id = UUID()
    let link: FotelaLink
}

/// What an opened link leads to: the question before this phone logs in, a browser to sign in, or
/// why the link is of no use.
struct OpenedLinkSheet: View {
    let model: AppModel
    let opened: OpenedLink
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        switch opened.link {
        case .phone(let link):
            CodeLoginSheet(model: model, link: link, onCancel: { dismiss() }, onDone: { dismiss() })
        case .signIn(let link) where model.loggedIn:
            SignInSheet(model: model, link: link)
        case .signIn:
            useless("Set up sync first", "A browser is signed in as the account this phone uses, and this phone has none yet.")
        case .other:
            useless("Unknown link", "fotela does not know this link. Show a new code on the page, or update the app.")
        }
    }

    private func useless(_ title: String, _ text: String) -> some View {
        FittedSheet {
            SheetWords(title: title, text: text)
            Button("Close") { dismiss() }.buttonStyle(.wideSoft)
        }
    }
}

/// A sheet as high as what it holds, which scrolls where that is higher than the screen.
struct FittedSheet<Content: View>: View {
    @ViewBuilder let content: Content
    @State private var height: CGFloat = 320

    var body: some View {
        ScrollView {
            VStack(spacing: 24) { content }
                .padding(.horizontal, 16)
                .padding(.top, 36)
                .padding(.bottom, 16)
                .onGeometryChange(for: CGFloat.self, of: \.size.height) { height = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Palette.surface)
        .presentationDetents([.height(height)])
        .presentationDragIndicator(.visible)
    }
}

/// What a sheet asks or says, in the middle: a title and a sentence or two.
struct SheetWords: View {
    let title: String
    let text: String
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        VStack(spacing: 8) {
            Text(title)
                .scaledFont(24, weight: .bold)
                .accessibilityAddTraits(.isHeader)
            Text(text).scaledFont(17)
        }
        .foregroundStyle(Palette.ink)
        .multilineTextAlignment(.center)
        // The full width at the accessibility sizes, where a long word would break.
        .padding(.horizontal, dynamicTypeSize.isAccessibilitySize ? 0 : 16)
    }
}

/// Why a code of "Add a phone" did not log this phone in.
struct CodeProblem: Error {
    var title = "Not logged in"
    var text: String
    /// The same code may still work: it was not looked at, or never reached the server.
    var codeLeft = false
}

extension CodeProblem {
    /// What stopped the way to the server at `origin`, or the code's trade there.
    init(_ error: Error, origin: String) {
        guard let error = error as? ServerError else {
            self.init(text: error is URLError
                          ? "\(origin) did not answer. \(error.localizedDescription) This phone may have to be on the same network as the server."
                          : "\(origin) did not answer as a fotela server does. \(error.localizedDescription)",
                      codeLeft: true)
            return
        }
        switch deviceCodeFailure(status: UInt16(clamping: error.status), code: error.code, retryAfter: error.retryAfter) {
        case .codeDoesNotWork:
            self.init(text: "This code was already used, or it has ended. Show a new one on the computer: click your name, then find Add a phone.")
        case .tooManyDevices:
            self.init(text: "This account already has 50 devices. Log one out on your computer: click your name, then find it in the list. Then make a new code.")
        case .noAccount:
            self.init(text: error.localizedDescription)
        case .wait, .other:
            self.init(text: error.localizedDescription, codeLeft: true)
        }
    }
}

extension DeviceAccount {
    /// "Anna (anna)", or the login alone when the account has no other name.
    var words: String {
        guard let name, !name.isEmpty, name != login else { return login }
        return "\(name) (\(login))"
    }
}

/// Asks before the code of "Add a phone" is used, then logs in with it: the first login of this
/// phone, or logging in again. Nothing goes to the code's server before "Log in" is tapped.
struct CodeLoginSheet: View {
    let model: AppModel
    let link: AddPhoneLink
    /// Back to the scanner, when there is one, after a code that did not work.
    var onScanAgain: (() -> Void)?
    let onCancel: () -> Void
    let onDone: () -> Void

    private enum Phase {
        case looking
        /// With what went wrong the last time, when the same code may still work.
        case asking(String?)
        case working
        case over(CodeProblem)
    }

    @State private var phase = Phase.looking
    /// Whether this is "Log in again", told once: logging in changes it.
    @State private var again = false

    var body: some View {
        FittedSheet {
            switch phase {
            case .looking:
                ProgressView().padding(.vertical, 40).accessibilityLabel("Checking the code")
            case .asking(let problem):
                question(problem)
            case .working:
                question(nil)
            case .over(let problem):
                SheetWords(title: problem.title, text: problem.text)
                VStack(spacing: 10) {
                    if let onScanAgain {
                        Button("Scan again", action: onScanAgain).buttonStyle(.wideFill)
                        Button("Cancel", action: onCancel).buttonStyle(.widePlain)
                    } else {
                        Button("Close", action: onCancel).buttonStyle(.wideSoft)
                    }
                }
            }
        }
        .interactiveDismissDisabled(working)
        .task { await look() }
    }

    private var working: Bool { if case .working = phase { true } else { false } }

    @ViewBuilder private func question(_ problem: String?) -> some View {
        SheetWords(title: again ? "Log in again to \(link.serverName)?" : "Log in to \(link.serverName)?",
                   text: again ? "Only use a code from your own fotela page. The photos waiting to be sent stay."
                       : "Only use a code from your own fotela page. Your photos are not sent until you choose which.")
        if let problem {
            Text(problem)
                .font(.callout)
                .foregroundStyle(Palette.danger)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 16)
        }
        VStack(spacing: 10) {
            Button(working ? "Logging in…" : problem == nil ? "Log in" : "Try again") { Task { await logIn() } }
                .buttonStyle(.wideFill)
            Button("Cancel", action: onCancel).buttonStyle(.widePlain)
        }
        .disabled(working)
    }

    private func look() async {
        again = model.loggedIn
        // The server may have stopped taking this phone's token since the app last asked.
        if again && !model.needsLogin { await model.check() }
        phase = model.refusal(of: link).map(Phase.over) ?? .asking(nil)
    }

    private func logIn() async {
        phase = .working
        guard let problem = await model.logIn(with: link) else { return onDone() }
        phase = problem.codeLeft ? .asking(problem.text) : .over(problem)
        AccessibilityNotification.Announcement(problem.text).post()
    }
}
