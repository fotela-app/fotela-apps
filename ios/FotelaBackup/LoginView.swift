import SwiftUI

struct LoginView: View {
    @Bindable var model: AppModel
    let scan: CodeScan
    @State private var server = "https://"
    @State private var login = ""
    @State private var password = ""

    var body: some View {
        GeometryReader { proxy in
            ScrollView {
                VStack(spacing: 14) {
                    VStack(spacing: 12) {
                        AppIconImage()
                        Text("Set up sync")
                            .scaledFont(34, weight: .bold)
                            .foregroundStyle(Palette.ink)
                        Text("Copy this phone's photos to your own fotela server.")
                            .font(.body)
                            .foregroundStyle(Palette.muted)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 24)
                    }
                    .padding(.top, 24)
                    .padding(.bottom, 8)

                    ScanCodeButton(model: model, scan: scan)
                    LoginDivider(text: "Or type it in")

                    VStack(spacing: 0) {
                        LoginField(label: "Server address") {
                            TextField("https://photos.example", text: $server)
                                .textContentType(.URL).keyboardType(.URL)
                                .textInputAutocapitalization(.never).autocorrectionDisabled()
                                .accessibilityLabel("Server address")
                        }
                        Rectangle().fill(Palette.line).frame(height: 1)
                        LoginField(label: "Login name") {
                            TextField("", text: $login)
                                .textContentType(.username)
                                .textInputAutocapitalization(.never).autocorrectionDisabled()
                                .accessibilityLabel("Login name")
                        }
                        Rectangle().fill(Palette.line).frame(height: 1)
                        LoginField(label: "Password") {
                            SecureField("", text: $password)
                                .textContentType(.password)
                                .accessibilityLabel("Password")
                        }
                    }
                    .background(Palette.surface, in: RoundedRectangle(cornerRadius: 22))
                    .padding(.horizontal, 16)

                    if let problem = model.problem {
                        Text(problem)
                            .font(.callout)
                            .foregroundStyle(Palette.danger)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 32)
                    }
                    Button(model.busy ? "Logging in…" : "Log in") {
                        Task { await model.logIn(server: server, login: login, password: password) }
                    }
                    .buttonStyle(.wideSoft)
                    .disabled(model.busy || server.isEmpty || login.isEmpty || password.isEmpty)
                    .padding(.horizontal, 16)

                    Spacer(minLength: 24)
                    Text("fotela talks to this server only.")
                        .scaledFont(13)
                        .foregroundStyle(Palette.muted)
                    NavigationLink("About fotela") { AboutView() }
                        .scaledFont(13)
                        .padding(.bottom, 24)
                }
                .frame(maxWidth: .infinity, minHeight: proxy.size.height)
            }
        }
        .background(Palette.bg.ignoresSafeArea())
    }
}

/// The app's own icon, as on the Home Screen.
private struct AppIconImage: View {
    var body: some View {
        if let icon = UIImage(named: "AppIcon60x60") {
            Image(uiImage: icon)
                .resizable()
                .frame(width: 64, height: 64)
                .clipShape(RoundedRectangle(cornerRadius: 15))
                .shadow(color: .black.opacity(0.18), radius: 1.5, y: 1)
                .accessibilityHidden(true)
        }
    }
}

/// The words between "Scan a code" and the login that is typed.
private struct LoginDivider: View {
    let text: String

    var body: some View {
        Text(text)
            .scaledFont(13)
            .foregroundStyle(Palette.muted)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 32)
            .padding(.top, 8)
            .padding(.bottom, -6)
    }
}

/// One field of the group: its label above the value.
private struct LoginField<Content: View>: View {
    let label: String
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label)
                .scaledFont(12)
                .foregroundStyle(Palette.muted)
            content
                .scaledFont(17)
                .foregroundStyle(Palette.ink)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
    }
}

/// A new token for the same server, login and library, after the server stopped accepting the
/// old one: with a code of the same account, or its password. What is waiting to be sent stays.
struct LogInAgainView: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var password = ""
    @State private var scan = CodeScan()

    var body: some View {
        NavigationStack { form }
            .scans(scan, model: model) { dismiss() }
    }

    private var form: some View {
        ScrollView {
            VStack(spacing: 14) {
                if let s = model.settings {
                    Text("\(s.login) on \(serverName(address: s.server.absoluteString))")
                        .font(.body)
                        .foregroundStyle(Palette.muted)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 16)
                        .padding(.top, 24)
                        .padding(.bottom, 8)
                    ScanCodeButton(model: model, scan: scan)
                    LoginDivider(text: "Or type your password")
                    VStack(spacing: 0) {
                        LoginField(label: "Password") {
                            SecureField("", text: $password)
                                .textContentType(.password)
                                .accessibilityLabel("Password")
                        }
                    }
                    .background(Palette.surface, in: RoundedRectangle(cornerRadius: 22))
                    .padding(.horizontal, 16)
                    Text("The photos waiting to be sent stay and are sent once you are logged in.")
                        .scaledFont(13)
                        .foregroundStyle(Palette.muted)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 32)
                }
                if let problem = model.problem {
                    Text(problem)
                        .font(.callout)
                        .foregroundStyle(Palette.danger)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 32)
                }
                Button(model.busy ? "Logging in…" : "Log in again") {
                    Task {
                        await model.logInAgain(password: password)
                        if !model.needsLogin && model.problem == nil { dismiss() }
                    }
                }
                .buttonStyle(.wideSoft)
                .disabled(model.busy || password.isEmpty)
                .padding(.horizontal, 16)
            }
        }
        .background(Palette.bg.ignoresSafeArea())
        .navigationTitle("Log in again")
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
        }
    }
}
