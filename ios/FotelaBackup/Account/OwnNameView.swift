import SwiftUI

/// Your own name, as everyone on this server sees it.
struct OwnNameView: View {
    let state: LibraryState
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var started = false
    @State private var busy = false
    @State private var problem: String?

    private var original: String { state.accountName ?? "" }
    private var refusal: String? { checkName(name: name) }
    private var unchanged: Bool { name.trimmingCharacters(in: .whitespaces) == original }

    var body: some View {
        Form {
            Section {
                TextField("Your name", text: $name)
                    .textContentType(.name)
                    .submitLabel(.done)
                if let refusal {
                    Text(refusal).font(.system(size: 14)).foregroundStyle(Palette.danger)
                }
            } footer: {
                Text("How you are shown to everyone on this server.")
            }
            Section {
                if let problem {
                    Text(problem).font(.system(size: 14)).foregroundStyle(Palette.danger)
                }
                Button("Save") { Task { await save() } }
                    .buttonStyle(.wideFill)
                    .disabled(busy || unchanged || refusal != nil)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
            }
        }
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle("Your name")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if !started { name = original; started = true }
        }
    }

    private func save() async {
        guard let client = state.client else { return }
        busy = true
        defer { busy = false }
        do {
            _ = try await client.setOwnName(name.trimmingCharacters(in: .whitespaces))
            problem = nil
            await state.refresh()
            dismiss()
        } catch {
            if let refused = error as? ServerError, refused.status == 400 {
                problem = "The server did not accept this name."
            } else {
                problem = LibraryState.message(error)
            }
        }
    }
}
