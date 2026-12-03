import Combine
import Photos
import SwiftUI

struct StatusView: View {
    @Bindable var model: AppModel
    private let tick = Timer.publish(every: 5, on: .main, in: .common).autoconnect()
    @State private var loggingInAgain = false
    @State private var askingScope = false
    @State private var askingForegroundScope = false

    var body: some View {
        List {
            Section("Backup") {
                if let down = model.status.unreachable {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("The server has not answered since \(down.t.formatted(date: .omitted, time: .shortened))")
                            .foregroundStyle(.red)
                        if let why = down.detail { Text(why).font(.caption).foregroundStyle(.secondary) }
                    }
                }
                if model.needsLogin {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("The server no longer accepts this phone, so nothing is sent. Photos taken meanwhile are kept for later.")
                            .foregroundStyle(.red)
                        Button("Log in again") { loggingInAgain = true }
                    }
                }
                if !model.extensionUsable && model.loggedIn {
                    if model.settings?.cutoff == nil {
                        Button("Choose which photos to back up") { askingForegroundScope = true }
                            .confirmationDialog("Which photos should be backed up?", isPresented: $askingForegroundScope, titleVisibility: .visible) {
                                Button("Only photos taken from now on") { model.chooseScope(.fromNow) }
                                Button("Everything, older photos too") { model.chooseScope(.everything) }
                            } message: {
                                Text("Older photos are first checked with the server while this app is open, so what it already has is not sent again. This is asked once.")
                            }
                    } else if model.foregroundActive {
                        Text("Sending from the app while it is open")
                    } else if model.photoAccess == .limited {
                        Text("Photos are sent only while the app is open, because access is limited to selected photos")
                    } else {
                        Text("Background backup is off: photos are sent only while the app is open")
                    }
                }
                LabeledContent("Last photo reached the server") {
                    Text(model.status.lastReached.map { $0.formatted(.relative(presentation: .named)) } ?? "not yet")
                }
                if let flight = model.status.inFlight {
                    LabeledContent("Being sent", value: "\(flight.sending)")
                    if flight.heldBack > 0 {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Held back by the system: \(flight.heldBack)")
                                .foregroundStyle(.red)
                            if let oldest = flight.oldestHeld {
                                Text("The oldest since \(oldest.formatted(.relative(presentation: .named)))")
                                    .font(.caption).foregroundStyle(.red)
                            }
                            Text("The server answers, but the system has not sent these for over 30 minutes. Send what's missing makes them again.")
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
                LabeledContent("Photos not yet on the server", value: "\(model.status.waiting)")
                if model.backgroundOn {
                    Button(model.status.waiting > 0 ? "Send what's missing (\(model.status.waiting))" : "Send what's missing") {
                        Task { await model.sendMissing() }
                    }
                    .disabled(model.busy)
                    if let result = model.sendResult { Text(result).font(.caption).foregroundStyle(.secondary) }
                }
                LabeledContent("Failed", value: "\(model.status.failures.count)")
                    .foregroundStyle(model.status.failures.isEmpty ? Color.primary : Color.red)
            }
            if !model.status.failures.isEmpty {
                Section("What failed") {
                    ForEach(Array(model.status.failures.enumerated()), id: \.offset) { _, e in
                        VStack(alignment: .leading) {
                            Text(e.name ?? e.asset ?? "?").font(.body)
                            Text([e.outcome, e.detail].compactMap { $0 }.joined(separator: " · "))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            }
            Section("Settings") {
                if let s = model.settings {
                    LabeledContent("Server", value: s.server.host() ?? s.server.absoluteString)
                    LabeledContent("Library", value: s.libraryName)
                    LabeledContent("Photos backed up", value: s.cutoff == nil ? "not chosen yet"
                        : s.scope == .everything ? "everything"
                        : "from \(s.cutoff!.formatted(date: .abbreviated, time: .shortened))")
                }
                switch model.photoAccess {
                case .authorized:
                    Toggle("Back up in the background", isOn: Binding(get: { model.backgroundOn }, set: { on in
                        if on && model.asksScope { askingScope = true } else { model.setBackground(on) }
                    }))
                    .confirmationDialog("Which photos should be backed up?", isPresented: $askingScope, titleVisibility: .visible) {
                        Button("Only photos taken from now on") { model.setBackground(true, scope: .fromNow) }
                        Button("Everything, older photos too") { model.setBackground(true, scope: .everything) }
                    } message: {
                        Text("Older photos are first checked with the server while this app is open, so what it already has is not sent again. This is asked once.")
                    }
                    if let left = model.backlogLeft, left > 0 || model.backlogRunning {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(model.backlogRunning
                                 ? "Checking older photos with the server: \(left) left"
                                 : "\(left) older photo\(left == 1 ? "" : "s") still to check. This goes on while the app is open.")
                            if let why = model.backlogProblem { Text(why).font(.caption).foregroundStyle(.red) }
                        }
                    }
                case .notDetermined:
                    Button("Allow access to all photos") { Task { await model.askForPhotos() } }
                default:
                    Text("Background backup needs access to all photos. Change it in Settings › Privacy › Photos.")
                        .foregroundStyle(.red)
                }
                if let problem = model.problem { Text(problem).foregroundStyle(.red) }
            }
            Section {
                LabeledContent("Extension last ran") {
                    Text(model.status.lastWake.map { $0.formatted(.relative(presentation: .named)) } ?? "never")
                }
                ShareLink("Share the event log", item: EventLog.file)
                ForEach(Array(model.events.suffix(40).reversed().enumerated()), id: \.offset) { _, e in
                    VStack(alignment: .leading, spacing: 2) {
                        Text("\(e.t.formatted(date: .omitted, time: .standard)) \(e.who) \(String(describing: e.kind)) \(e.outcome ?? "")")
                            .font(.caption.monospaced())
                        if let line = e.name ?? e.detail {
                            Text(line).font(.caption2).foregroundStyle(.secondary)
                        }
                    }
                }
            } header: { Text("Events") }
            Section {
                Button("Log out", role: .destructive) { Task { await model.logOut() } }
            }
        }
        .navigationTitle("Backup")
        .refreshable { model.refresh(); await model.check() }
        .onAppear { model.refresh() }
        .sheet(isPresented: $loggingInAgain) {
            NavigationStack { LogInAgainView(model: model) }
        }
        .onReceive(tick) { _ in model.refresh() }
    }
}
