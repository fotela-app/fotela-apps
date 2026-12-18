import SwiftUI

/// Setting a new password from this phone, without the old one: for a person who forgot it.
/// Face ID first. Every other device and browser of the account is signed out; this phone stays.
struct NewPasswordView: View {
    let model: AppModel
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
                        .disabled(busy || refusal != nil)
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
            try await LibraryClient(base: settings.server, token: token).setNewPassword(new)
            new = ""
            again = ""
            problem = nil
            done = true
        } catch let e as ServerError where e.status == 400 {
            problem = "The server did not accept this password."
        } catch {
            problem = LibraryState.message(error)
        }
    }
}
