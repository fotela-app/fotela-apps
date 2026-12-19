import SwiftUI

/// What this app is: its version, where its source and privacy policy are, and the licences of what
/// is inside it. Opened from the account sheet and, before any server is set up, from "Set up
/// sync". The licence's app-store permission asks that the app say where its source is.
struct AboutView: View {
    static let source = URL(string: "https://github.com/fotela-app/fotela-apps")!
    static let privacy = URL(string: "https://fotela.app/privacy")!

    static var version: String { info("CFBundleShortVersionString") }

    private static func info(_ key: String) -> String {
        Bundle.main.object(forInfoDictionaryKey: key) as? String ?? ""
    }

    var body: some View {
        List {
            Section {
                LabeledContent("Version") {
                    Text("\(Self.version) (\(Self.info("CFBundleVersion")))").monospacedDigit().textSelection(.enabled)
                }
            }
            Section {
                Link(destination: Self.privacy) { RowLabel(title: "Privacy policy", symbol: "hand.raised") }
                Link(destination: Self.source) {
                    RowLabel(title: "Source code", symbol: "chevron.left.forwardslash.chevron.right",
                             hint: "github.com/fotela-app/fotela-apps")
                }
            }
            Section {
                NavigationLink { LicenceView(title: "Licence", files: ["APP-STORE-PERMISSION", "LICENSE"]) } label: {
                    RowLabel(title: "Licence", symbol: "doc.text", hint: "AGPL-3.0, with a permission for app stores")
                }
                NavigationLink { LicenceView(title: "Open source used", files: ["rust-crates"]) } label: {
                    RowLabel(title: "Open source used", symbol: "shippingbox")
                }
            } footer: {
                Text("Copyright © 2026 The fotela authors")
            }
        }
        .listSectionSpacing(.compact)
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle("About fotela")
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// Licence texts from the bundle (`build-core.sh` puts them in `Generated/Licences`), a paragraph a
/// row, since the crates' are too long for one `Text`.
struct LicenceView: View {
    let title: String
    let files: [String]

    @State private var paragraphs: [String] = []

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 10) {
                ForEach(Array(paragraphs.enumerated()), id: \.offset) { _, text in
                    Text(text).scaledFont(13).foregroundStyle(Palette.ink)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .textSelection(.enabled)
            .padding(16)
        }
        .background(Palette.bg)
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .task {
            let files = files
            paragraphs = await Task.detached { files.flatMap(Self.read) }.value
        }
    }

    private nonisolated static func read(_ file: String) -> [String] {
        guard let url = Bundle.main.url(forResource: file, withExtension: "txt"),
              let text = try? String(contentsOf: url, encoding: .utf8) else { return ["\(file) is missing from this build."] }
        // The rules between the crates' texts are wider than a phone.
        let lines = text.components(separatedBy: "\n").filter { $0.count < 60 || $0.contains { $0 != "-" } }
        return lines.joined(separator: "\n").components(separatedBy: "\n\n")
            .map { $0.trimmingCharacters(in: .newlines) }
            .filter { !$0.isEmpty }
    }
}
