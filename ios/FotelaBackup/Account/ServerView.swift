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
        .listSectionSpacing(.compact)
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
            StatusCard(tone: .ok, symbol: "server.rack", title: host,
                       detail: "fotela \(s.version) · up \(Self.duration(s.uptimeSeconds, units: 1))")
        }
    }

    private func resources(_ r: ServerResources) -> some View {
        Section {
            // Load is the average number of tasks running or waiting over 1, 5 and 15 minutes:
            // above the number of cores, tasks wait, so the line turns to a warning.
            let busy = (r.loadAverage?.first ?? 0) > Double(r.cpuCores)
            let load = r.loadAverage.map { "Load " + $0.map { $0.formatted(.number.precision(.fractionLength(2))) }.joined(separator: " · ") }
            let own = r.processCpuPercent.map { "fotela uses \($0.formatted(.number.precision(.fractionLength(1)))) %" }
            LabeledContent {
                Text(r.cpuCores == 1 ? "1 core" : "\(r.cpuCores) cores")
            } label: {
                RowLabel(title: "Processor", symbol: "cpu",
                         hint: [load, own].compactMap { $0 }.joined(separator: "\n"),
                         hintTone: busy ? Palette.warnInk : Palette.muted)
            }
            .monospacedDigit()
            UsageRow(title: "Memory", symbol: "memorychip", total: r.memoryTotal, available: r.memoryAvailable, style: .memory,
                     note: "fotela uses \(r.processMemory.map { Self.bytes($0, .memory) } ?? Self.none)")
            UsageRow(title: "Disk", symbol: "internaldrive", total: r.diskTotal, available: r.diskAvailable, style: .file,
                     note: "\(Self.bytes(r.diskAvailable, .file)) available")
        } header: {
            Text("Computer")
        }
    }

    private func storage(_ r: ServerResources) -> some View {
        Section {
            size("Originals", "photo.on.rectangle", r.originalsBytes)
            size("Thumbnails", "square.grid.2x2", r.thumbnailsBytes)
            size("Index", "list.bullet.rectangle", r.indexBytes)
        } header: {
            Text("fotela's data")
        }
        .monospacedDigit()
    }

    private func size(_ title: String, _ symbol: String, _ bytes: UInt64?) -> some View {
        LabeledContent {
            Text(bytes.map { Self.bytes($0, .file) } ?? Self.none)
        } label: {
            RowLabel(title: title, symbol: symbol)
        }
    }

    private func libraries(_ libraries: [LibraryCounts]) -> some View {
        Section {
            if libraries.isEmpty {
                Text("No library yet.").foregroundStyle(Palette.muted)
            }
            ForEach(libraries, id: \.slug) { library in
                LabeledContent {
                    Text(Self.bytes(library.bytes, .file))
                } label: {
                    RowLabel(title: library.name, symbol: "photo.stack", hint: Self.counts(library))
                }
                .monospacedDigit()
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

    /// "3 days, 4 hours", "12 minutes, 5 seconds"; with `units: 1`, "3 days", "12 minutes".
    static func duration(_ seconds: UInt64, units: Int = 2) -> String {
        Duration.seconds(Int64(clamping: seconds))
            .formatted(.units(allowed: [.days, .hours, .minutes, .seconds], width: .wide, maximumUnitCount: units))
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
    let symbol: String
    let total: UInt64
    let available: UInt64
    let style: ByteCountFormatter.CountStyle
    let note: String
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var used: UInt64 { total - min(available, total) }
    private var fraction: Double { total > 0 ? Double(used) / Double(total) : 0 }

    var body: some View {
        Label {
            VStack(alignment: .leading, spacing: 6) {
                let layout = dynamicTypeSize.isAccessibilitySize
                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline))
                layout {
                    Text(title).foregroundStyle(Palette.ink)
                    Spacer(minLength: 0)
                    // A total of 0 is one the server could not read.
                    Text(total > 0 ? "\(ServerView.bytes(used, style)) of \(ServerView.bytes(total, style))" : "—")
                        .foregroundStyle(Palette.muted)
                }
                if total > 0 {
                    ProgressView(value: fraction)
                        .tint(fraction >= 0.9 ? Palette.danger : Palette.accent)
                        .accessibilityHidden(true)
                    Text(note).scaledFont(13).foregroundStyle(Palette.muted)
                }
            }
        } icon: {
            Image(systemName: symbol).foregroundStyle(Palette.muted)
        }
        .monospacedDigit()
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
        .accessibilityValue(total > 0 ? "\(Int((fraction * 100).rounded())) percent used" : "")
    }
}
