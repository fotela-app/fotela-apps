import SwiftUI

struct LoginView: View {
    @Bindable var model: AppModel
    @State private var server = "https://"
    @State private var login = ""
    @State private var password = ""

    var body: some View {
        Form {
            Section("Server") {
                TextField("https://photos.example", text: $server)
                    .textContentType(.URL).keyboardType(.URL)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
            }
            Section("Account") {
                TextField("Login name", text: $login)
                    .textContentType(.username).textInputAutocapitalization(.never).autocorrectionDisabled()
                SecureField("Password", text: $password).textContentType(.password)
            }
            if let problem = model.problem {
                Section { Text(problem).foregroundStyle(.red) }
            }
            Section {
                Button(model.busy ? "Logging in…" : "Log in") {
                    Task { await model.logIn(server: server, login: login, password: password) }
                }
                .disabled(model.busy || login.isEmpty || password.isEmpty)
            }
        }
        .navigationTitle("fotela")
    }
}

/// A new token for the same server, login and library, after the server stopped accepting the
/// old one. Only the password is asked; what is waiting to be sent stays.
struct LogInAgainView: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var password = ""

    var body: some View {
        Form {
            if let s = model.settings {
                Section {
                    LabeledContent("Server", value: s.server.host() ?? s.server.absoluteString)
                    LabeledContent("Login", value: s.login)
                    SecureField("Password", text: $password).textContentType(.password)
                } footer: {
                    Text("The photos waiting to be sent stay and are sent once you are logged in.")
                }
            }
            if let problem = model.problem {
                Section { Text(problem).foregroundStyle(.red) }
            }
            Section {
                Button(model.busy ? "Logging in…" : "Log in again") {
                    Task {
                        await model.logInAgain(password: password)
                        if !model.needsLogin && model.problem == nil { dismiss() }
                    }
                }
                .disabled(model.busy || password.isEmpty)
            }
        }
        .navigationTitle("Log in again")
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
        }
    }
}
