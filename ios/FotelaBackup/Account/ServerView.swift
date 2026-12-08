import SwiftUI

/// What the "Server status" row of the account sheet opens, for an administrator: the server's
/// version and uptime, what it takes of its computer, what fotela's data takes on disk, and each
/// library's counts (`GET /api/v1/server`). Read again every 10 seconds while open, and on pull.
struct ServerView: View {
    let client: LibraryClient
    /// The server's address as the account sheet shows it.
    let host: String

    @State private var state: ServerState?
    @State private var problem: String?
    @State private var loaded = false

    var body: some View {
        List {
            if let problem {
                Section { Text(problem).foregroundStyle(state == nil ? Palette.muted : Palette.danger) }
            }
            if let state {
                server(state)
                resources(state.resources)
                storage(state.resources)
                libraries(state.libraries)
            } else if !loaded {
                ProgressView().frame(maxWidth: .infinity).listRowBackground(Color.clear)
            }
        }
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle("Server status")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await load() }
        .task {
            while !Task.isCancelled {
                await load()
                try? await Task.sleep(for: .seconds(10))
            }
        }
    }

    private func load() async {
        do {
            state = try await client.serverState()
            problem = nil
        } catch is CancellationError {
            return
        } catch let error as ServerError where error.status == 403 {
            state = nil
            problem = "Only an administrator can see the server's state."
        } catch let error as ServerError where error.status == 404 {
            state = nil
            problem = "This server cannot show its state yet. It needs a newer version of fotela."
        } catch {
            if (error as? URLError)?.code == .cancelled { return }
            // A reading that fails keeps the last one on screen, under what went wrong.
            problem = state == nil ? LibraryState.message(error) : "Could not read it again: \(LibraryState.message(error))"
        }
        loaded = true
    }

    // MARK: Groups

    private func server(_ s: ServerState) -> some View {
        Section {
            LabeledContent("Address", value: host)
            LabeledContent("Version", value: s.version)
            LabeledContent("Up for", value: Self.duration(s.uptimeSeconds))
        } header: {
            Text("Server")
        }
    }

    private func resources(_ r: ServerResources) -> some View {
        Section {
            LabeledContent("Processor", value: r.cpuCores == 1 ? "1 core" : "\(r.cpuCores) cores")
            LabeledContent("Load", value: r.loadAverage.map { $0.map { $0.formatted(.number.precision(.fractionLength(2))) }.joined(separator: " · ") } ?? Self.none)
                .monospacedDigit()
            LabeledContent("Processor used by fotela", value: r.processCpuPercent.map { "\($0.formatted(.number.precision(.fractionLength(1)))) %" } ?? Self.none)
                .monospacedDigit()
            UsageRow(title: "Memory", total: r.memoryTotal, available: r.memoryAvailable, style: .memory,
                     note: "fotela uses \(r.processMemory.map { Self.bytes($0, .memory) } ?? Self.none)")
            UsageRow(title: "Disk", total: r.diskTotal, available: r.diskAvailable, style: .file,
                     note: "\(Self.bytes(r.diskAvailable, .file)) available")
        } header: {
            Text("Resources")
        } footer: {
            Text("Load is the average number of tasks running or waiting over the last 1, 5 and 15 minutes. Below the number of cores, nothing waits long.")
        }
    }

    private func storage(_ r: ServerResources) -> some View {
        Section {
            LabeledContent("Originals", value: r.originalsBytes.map { Self.bytes($0, .file) } ?? Self.none)
            LabeledContent("Thumbnails", value: r.thumbnailsBytes.map { Self.bytes($0, .file) } ?? Self.none)
            LabeledContent("Index", value: r.indexBytes.map { Self.bytes($0, .file) } ?? Self.none)
        } header: {
            Text("Storage")
        } footer: {
            Text("What fotela's data takes on the server's disk.")
        }
        .monospacedDigit()
    }

    private func libraries(_ libraries: [LibraryCounts]) -> some View {
        Section {
            if libraries.isEmpty {
                Text("No library yet.").foregroundStyle(Palette.muted)
            }
            ForEach(libraries, id: \.slug) { library in
                VStack(alignment: .leading, spacing: 2) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(library.name).foregroundStyle(Palette.ink)
                        Spacer()
                        Text(Self.bytes(library.bytes, .file)).foregroundStyle(Palette.muted)
                    }
                    Text(Self.counts(library)).font(.system(size: 13)).foregroundStyle(Palette.muted)
                }
                .monospacedDigit()
                .padding(.vertical, 2)
            }
        } header: {
            Text("Libraries")
        }
    }

    // MARK: Words

    private static let none = "—"

    static func bytes(_ n: UInt64, _ style: ByteCountFormatter.CountStyle) -> String {
        ByteCountFormatter.string(fromByteCount: Int64(clamping: n), countStyle: style)
    }

    /// "3 days, 4 hours", "12 minutes, 5 seconds".
    static func duration(_ seconds: UInt64) -> String {
        Duration.seconds(Int64(clamping: seconds))
            .formatted(.units(allowed: [.days, .hours, .minutes, .seconds], width: .wide, maximumUnitCount: 2))
    }

    /// "29,151 items · 2 in the trash · 3 albums".
    static func counts(_ l: LibraryCounts) -> String {
        var parts = [DayHeading.items(Int(clamping: l.assets))]
        if l.trashed > 0 { parts.append("\(l.trashed.formatted()) in the trash") }
        parts.append(l.albums == 1 ? "1 album" : "\(l.albums.formatted()) albums")
        return parts.joined(separator: " · ")
    }
}

/// A part of the computer that fills up: how much is used of how much, a bar, and a line below.
private struct UsageRow: View {
    let title: String
    let total: UInt64
    let available: UInt64
    let style: ByteCountFormatter.CountStyle
    let note: String

    private var used: UInt64 { total - min(available, total) }
    private var fraction: Double { total > 0 ? Double(used) / Double(total) : 0 }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline) {
                Text(title).foregroundStyle(Palette.ink)
                Spacer()
                // A total of 0 is one the server could not read.
                Text(total > 0 ? "\(ServerView.bytes(used, style)) of \(ServerView.bytes(total, style))" : "—")
                    .foregroundStyle(Palette.muted)
            }
            if total > 0 {
                ProgressView(value: fraction)
                    .tint(fraction >= 0.9 ? Palette.danger : Palette.accent)
                    .accessibilityHidden(true)
                Text(note).font(.system(size: 13)).foregroundStyle(Palette.muted)
            }
        }
        .monospacedDigit()
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
        .accessibilityValue(total > 0 ? "\(Int((fraction * 100).rounded())) percent used" : "")
    }
}
