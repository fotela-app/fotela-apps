import SwiftUI

/// Setting a new password from this phone: without the old one where the phone logged in with it,
/// for a person who forgot it; with the current one where a code added the phone, as the server
/// asks. Face ID first. Every other device and browser of the account is signed out; this phone stays.
struct NewPasswordView: View {
    let model: AppModel
    /// Whether the server wants the current password from this phone: told by how the phone was
    /// added, or by the server when it is asked without.
    @State private var needsCurrent = false
    @State private var current = ""
    @FocusState private var currentFocused: Bool
    @State private var new = ""
    @State private var again = ""
    @State private var busy = false
    @State private var problem: String?
    @State private var done = false

    private var refusal: String? { checkNewPassword(new: new, again: again) }

    var body: some View {
        Form {
            if done {
                Section {
                    StatusCard(tone: .ok, symbol: "checkmark", title: "New password set",
                               detail: "Your other devices and browsers are signed out")
                }
            } else {
                if needsCurrent {
                    Section {
                        SecureField("Current password", text: $current)
                            .textContentType(.password)
                            .focused($currentFocused)
                    } footer: {
                        Text("This phone was added with a code, so the password you have now is needed. If you forgot it, an administrator can make you a reset link.")
                    }
                }
                Section {
                    SecureField("New password", text: $new)
                        .textContentType(.newPassword)
                    SecureField("New password again", text: $again)
                        .textContentType(.newPassword)
                    // Shown once both fields have something in them, not while the first is typed.
                    if !new.isEmpty, !again.isEmpty, let refusal {
                        Text(refusal).scaledFont(14).foregroundStyle(Palette.danger)
                    }
                } footer: {
                    Text("At least 8 characters.")
                }
                Section {
                    if let problem {
                        Text(problem).scaledFont(14).foregroundStyle(Palette.danger)
                    }
                    Button("Set the new password") { Task { await save() } }
                        .buttonStyle(.wideFill)
                        .disabled(busy || refusal != nil || (needsCurrent && current.isEmpty))
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets())
                } footer: {
                    // The warning stays at the button it is about.
                    Text("Signs out your other devices and browsers. This phone stays signed in.")
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle("New password")
        .navigationBarTitleDisplayMode(.inline)
        .task { await look() }
    }

    /// Not known without an answer: the server then says so when the password is sent.
    private func look() async {
        guard let settings = model.settings, let token = Token.load(),
              let devices = try? await Server(base: settings.server, token: token).devices() else { return }
        if needsCurrentPassword(devices: devices, deviceId: settings.deviceID) { needsCurrent = true }
    }

    private func save() async {
        guard let settings = model.settings, let token = Token.load() else { return }
        if let why = await confirmOwner("Set a new password") {
            problem = why
            return
        }
        busy = true
        defer { busy = false }
        do {
            try await LibraryClient(base: settings.server, token: token).setNewPassword(new, current: needsCurrent ? current : nil)
            current = ""
            new = ""
            again = ""
            problem = nil
            done = true
        } catch let e as ServerError {
            switch e.aboutCurrentPassword {
            case .currentNeeded:
                needsCurrent = true
                problem = "Type the password you have now, too."
                currentFocused = true
            case .currentWrong:
                current = ""
                problem = "That is not the password you have now."
                currentFocused = true
            case .wait:
                problem = e.localizedDescription
            case .other:
                problem = e.status == 400 ? "The server did not accept this password." : LibraryState.message(e)
            }
        } catch {
            problem = LibraryState.message(error)
        }
    }
}
