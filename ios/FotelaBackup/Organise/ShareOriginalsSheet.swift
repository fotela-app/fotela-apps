import SwiftUI
import UIKit

/// Downloads the originals of `items` and hands them to the system share sheet ("Send copies to
/// another app").
struct ShareOriginalsSheet: View {
    let client: LibraryClient
    let items: [TimelineItem]
    let onDone: () -> Void

    private static let confirmAbove = 100
    private static let parallel = 4

    @State private var confirmed = false
    @State private var started = false
    @State private var done = 0
    @State private var files: [URL] = []
    @State private var failure: (name: String, message: String)?
    @State private var sharing = false
    @State private var work: Task<Void, Never>?

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                if items.count > Self.confirmAbove && !confirmed {
                    Text("Send \(items.count) originals? They are downloaded to this phone first.")
                        .multilineTextAlignment(.center)
                    Button("Continue") { confirmed = true }.buttonStyle(.wideFill)
                    Button("Cancel") { onDone() }.buttonStyle(.widePlain)
                } else if let failure {
                    Text("Could not read \(failure.name): \(failure.message)")
                        .foregroundStyle(Palette.danger)
                        .multilineTextAlignment(.center)
                    if !files.isEmpty {
                        Button("Share the others") { failure_clear(); sharing = true }.buttonStyle(.wideFill)
                    }
                    Button("Close") { discard(); onDone() }.buttonStyle(.widePlain)
                } else {
                    ProgressView()
                    Text("Preparing \(done) of \(items.count)…").foregroundStyle(Palette.muted)
                    Button("Cancel") { discard(); onDone() }.buttonStyle(.widePlain)
                }
            }
            .padding(24)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Palette.bg)
            .navigationTitle("Send copies to another app")
            .navigationBarTitleDisplayMode(.inline)
            .task(id: confirmed) { await begin() }
            .background(
                ActivitySheet(files: files, isPresented: $sharing) {
                    discard()
                    onDone()
                }
            )
        }
        .presentationDetents([.medium])
        .interactiveDismissDisabled()
    }

    private func failure_clear() { failure = nil }

    private func begin() async {
        guard !started, items.count <= Self.confirmAbove || confirmed else { return }
        started = true
        let task = Task { await download() }
        work = task
        await task.value
    }

    private func discard() {
        work?.cancel()
        for url in files { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
        files = []
    }

    /// Downloads in order, at most four at a time; stops at the first error.
    private func download() async {
        var results: [URL?] = Array(repeating: nil, count: items.count)
        var next = 0
        var bad: (Int, String)?
        await withTaskGroup(of: (Int, Result<URL, Error>).self) { group in
            func launch() {
                guard bad == nil, next < items.count, !Task.isCancelled else { return }
                let index = next
                next += 1
                let item = items[index]
                group.addTask {
                    do { return (index, .success(try await client.downloadOriginal(item))) }
                    catch { return (index, .failure(error)) }
                }
            }
            for _ in 0..<Self.parallel { launch() }
            while let (index, result) = await group.next() {
                switch result {
                case .success(let url):
                    results[index] = url
                    done += 1
                case .failure(let error):
                    if bad == nil || index < bad!.0 { bad = (index, LibraryState.message(error)) }
                }
                launch()
            }
        }
        let got = results.compactMap { $0 }
        if Task.isCancelled {
            for url in got { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
            return
        }
        files = got
        if let (index, message) = bad {
            let item = items[index]
            failure = (name: item.name ?? item.id, message: message)
        } else {
            sharing = true
        }
    }
}

/// Presents the system share sheet over the sheet that holds it.
private struct ActivitySheet: UIViewControllerRepresentable {
    let files: [URL]
    @Binding var isPresented: Bool
    let finished: () -> Void

    func makeUIViewController(context: Context) -> UIViewController { UIViewController() }

    func updateUIViewController(_ host: UIViewController, context: Context) {
        guard isPresented, host.presentedViewController == nil, !files.isEmpty else { return }
        let controller = UIActivityViewController(activityItems: files, applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in
            isPresented = false
            finished()
        }
        host.present(controller, animated: true)
    }
}
