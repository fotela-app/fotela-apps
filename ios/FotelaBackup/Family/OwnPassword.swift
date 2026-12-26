import SwiftUI

/// An administrator's own password, asked for when the server wants it before power over it is
/// given away: making someone an administrator, inviting one, making a reset link.
///
/// A request goes without the password first, and the question comes only when the server answers
/// `current_needed`, with nothing done yet. A server from before it asked refuses a `current` it
/// does not know, and goes on working like this. The password lives in the question's field only.
@MainActor @Observable
final class OwnPassword {
    struct Words {
        var title: String
        var reason: String
        var button: String
    }

    fileprivate struct Question: Identifiable {
        let id = UUID()
        let words: Words
        /// Sends the request with what was typed; throws what is said at the field.
        let send: (String) async throws -> Void
    }

    fileprivate var question: Question?
    private var closed: CheckedContinuation<Void, Never>?

    /// The answer of `request`, or nil when the question was cancelled: then nothing was done.
    func send<Answer>(_ words: Words, _ request: @escaping (_ current: String?) async throws -> Answer) async throws -> Answer? {
        do {
            return try await request(nil)
        } catch let e as ServerError where e.aboutCurrentPassword == .currentNeeded {}
        var result: Result<Answer, Error>?
        // Goes on once the question is off the screen, so that what comes next can be shown.
        await withCheckedContinuation { continuation in
            closed = continuation
            question = Question(words: words) { typed in
                do {
                    result = .success(try await request(typed))
                } catch let e as ServerError {
                    switch e.aboutCurrentPassword {
                    case .currentNeeded, .currentWrong, .wait: throw e
                    case .other: result = .failure(e)
                    }
                } catch {
                    result = .failure(error)
                }
            }
        }
        return try result?.get()
    }

    fileprivate func close() {
        closed?.resume()
        closed = nil
    }
}

extension View {
    /// Where the question of `own` comes up.
    func asks(_ own: OwnPassword) -> some View {
        sheet(item: Bindable(own).question, onDismiss: own.close) { question in
            OwnPasswordSheet(question: question)
        }
        .onDisappear(perform: own.close)
    }
}

private struct OwnPasswordSheet: View {
    let question: OwnPassword.Question

    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var typed = ""
    @State private var problem: String?
    @State private var working = false
    @FocusState private var focused: Bool

    var body: some View {
        FittedSheet {
            SheetWords(title: question.words.title, text: question.words.reason)
            VStack(alignment: .leading, spacing: 8) {
                SecureField("Your password", text: $typed)
                    .textContentType(.password)
                    .focused($focused)
                    .submitLabel(.go)
                    .onSubmit { Task { await send() } }
                    .scaledFont(17)
                    .padding(.horizontal, 16)
                    .frame(minHeight: 52)
                    .background(Palette.field, in: RoundedRectangle(cornerRadius: 16))
                if let problem {
                    Text(problem).scaledFont(14).foregroundStyle(Palette.danger).padding(.horizontal, 16)
                }
            }
            VStack(spacing: 10) {
                Button(question.words.button) { Task { await send() } }
                    .buttonStyle(.wideFill)
                    .disabled(typed.isEmpty)
                Button("Cancel") { dismiss() }.buttonStyle(.widePlain)
            }
            // Not the field: a disabled one would lose the keyboard.
            .disabled(working)
        }
        .interactiveDismissDisabled(working)
        // At the accessibility sizes the field would push the question out of view.
        .onAppear { focused = !dynamicTypeSize.isAccessibilitySize }
    }

    private func send() async {
        guard !typed.isEmpty, !working else { return }
        working = true
        defer { working = false }
        do {
            try await question.send(typed)
            dismiss()
        } catch {
            typed = ""
            let text = (error as? ServerError)?.aboutCurrentPassword == .currentWrong
                ? "That is not your password." : error.localizedDescription
            problem = text
            AccessibilityNotification.Announcement(text).post()
            focused = true
        }
    }
}
