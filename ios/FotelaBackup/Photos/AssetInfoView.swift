import SwiftUI

/// The details of one asset, from `GET /api/v1/assets/{id}`. Absent values are left out.
struct AssetInfoView: View {
    let item: TimelineItem
    let client: LibraryClient

    @Environment(\.dismiss) private var dismiss
    @State private var detail: AssetDetail?
    @State private var failed = false

    var body: some View {
        NavigationStack {
            List {
                if let detail {
                    ForEach(rows(detail), id: \.0) { row in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(row.0).font(.caption).foregroundStyle(.secondary)
                            Text(row.1)
                        }
                    }
                } else if failed {
                    Text("Could not load the details")
                } else {
                    ProgressView()
                }
            }
            .navigationTitle("Details")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
        }
        .task {
            do {
                let data = try await client.get(assetPath(assetId: item.id))
                detail = try readAsset(json: String(decoding: data, as: UTF8.self))
            } catch {
                failed = true
            }
        }
    }

    private func rows(_ d: AssetDetail) -> [(String, String)] {
        var out: [(String, String)] = []
        func add(_ label: String, _ value: String?) {
            if let value, !value.isEmpty { out.append((label, value)) }
        }
        add("Name", d.item.name)
        add("Captured", d.item.captured.map { capturedText($0) })
        if let w = d.width, let h = d.height { add("Size", "\(w) × \(h)") }
        add("Camera", [d.cameraMake, d.cameraModel].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " "))
        add("Title", d.title)
        add("Description", d.description)
        add("Imported", d.importedAt)
        return out
    }
}

/// "YYYY-MM-DDTHH:MM:SS" as wall-clock time in the phone's style; the text itself when it does not parse.
func capturedText(_ captured: String) -> String {
    let parser = DateFormatter()
    parser.locale = Locale(identifier: "en_US_POSIX")
    parser.timeZone = TimeZone(identifier: "UTC")
    parser.dateFormat = "yyyy-MM-dd'T'HH:mm:ss"
    guard let date = parser.date(from: captured) else { return captured }
    let shown = DateFormatter()
    shown.timeZone = TimeZone(identifier: "UTC")
    shown.dateStyle = .medium
    shown.timeStyle = .short
    return shown.string(from: date)
}
