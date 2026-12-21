import SwiftUI

/// What the "Devices" row of the account sheet opens: every phone and program logged in to this
/// account (`GET /api/v1/devices`), this phone marked, each of the others with Revoke
/// (`DELETE /api/v1/devices/{id}`), what Revoke does said once beneath, the dates written for the
/// phone's locale.
struct DevicesView: View {
    let model: AppModel

    @State private var devices: [DeviceInfo] = []
    @State private var loaded = false
    @State private var problem: String?
    /// The device whose Revoke was tapped, while the question is on screen.
    @State private var asking: DeviceInfo?
    /// The device being revoked now, so its row says so and no second revoke starts.
    @State private var revoking: String?
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    /// This phone first, the rest in the order the server gives them. The settings are read every
    /// time, because logging in again gives this phone another device id.
    private var rows: [DeviceInfo] {
        guard let mine = model.settings?.deviceID else { return devices }
        return devices.filter { $0.deviceId == mine } + devices.filter { $0.deviceId != mine }
    }

    private var server: Server? {
        guard let settings = model.settings, let token = Token.load() else { return nil }
        return Server(base: settings.server, token: token)
    }

    private var question: String { asking.map { "Revoke \($0.name)?" } ?? "" }

    var body: some View {
        List {
            Section {
                if let problem {
                    Text(problem).foregroundStyle(Palette.danger)
                }
                if !loaded {
                    ProgressView().frame(maxWidth: .infinity)
                } else if devices.isEmpty && problem == nil {
                    Text("No device is logged in.").foregroundStyle(Palette.muted)
                }
                ForEach(rows) { device in row(device) }
            } footer: {
                Text("Revoking a device logs it out.")
            }
        }
        .scrollContentBackground(.hidden)
        .background(Palette.bg)
        .navigationTitle("Devices")
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
        .refreshable { await load() }
        .confirmationDialog(question,
                            isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } }),
                            titleVisibility: .visible,
                            presenting: asking) { device in
            Button("Revoke", role: .destructive) { Task { await revoke(device) } }
        }
    }

    @ViewBuilder private func row(_ device: DeviceInfo) -> some View {
        let mine = device.deviceId == model.settings?.deviceID
        // At the accessibility sizes the glyph, the words and the badge or Revoke stack, so the
        // name keeps the width.
        let stacked = dynamicTypeSize.isAccessibilitySize
        let layout = stacked ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
        layout {
            // The contract says what kind no device is, so only this phone's glyph is known.
            Image(systemName: mine ? "iphone" : "macbook.and.iphone")
                .scaledFont(20).foregroundStyle(Palette.accent).frame(minWidth: 28)
            VStack(alignment: .leading, spacing: 1) {
                Text(device.name).scaledFont(17).foregroundStyle(Palette.ink)
                Text(Self.when(device)).scaledFont(13).foregroundStyle(Palette.muted)
            }
            if !stacked { Spacer(minLength: 8) }
            if mine {
                Text("This iPhone")
                    .scaledFont(13, weight: .semibold)
                    .foregroundStyle(Palette.tintInk)
                    .padding(.horizontal, 10).padding(.vertical, 5)
                    .background(Palette.tint, in: Capsule())
            } else if revoking == device.deviceId {
                ProgressView()
            } else {
                Button("Revoke") { asking = device }
                    .buttonStyle(.borderless)
                    .scaledFont(17, weight: .semibold)
                    .foregroundStyle(Palette.danger)
                    .disabled(revoking != nil)
                    .accessibilityLabel("Revoke \(device.name)")
            }
        }
        .padding(.vertical, 4)
    }

    private func load() async {
        guard let server else {
            problem = "This phone is not logged in."
            loaded = true
            return
        }
        do {
            devices = try await server.devices()
            problem = nil
        } catch {
            problem = error.localizedDescription
        }
        loaded = true
    }

    /// Revokes, then reads the list again: a device revoked from somewhere else goes too. What went
    /// wrong is put back after the reading, so a reading that works does not hide it.
    private func revoke(_ device: DeviceInfo) async {
        guard let server else { return }
        revoking = device.deviceId
        var failure: String?
        do {
            try await server.revoke(deviceID: device.deviceId)
        } catch {
            failure = error.localizedDescription
        }
        await load()
        revoking = nil
        if let failure { problem = failure }
    }

    /// "Used <how long ago> · added <date>", or "Not used since the server started · added <date>".
    private static func when(_ device: DeviceInfo) -> String {
        // The year only when it is not this one: "Dec 18", "Mar 3, 2025".
        let added = Dates.utcText(device.created).map { date in
            Calendar.current.isDate(date, equalTo: .now, toGranularity: .year)
                ? date.formatted(.dateTime.month(.abbreviated).day())
                : date.formatted(Date.FormatStyle(date: .abbreviated, time: .omitted))
        } ?? device.created
        guard let seen = device.lastUsed else {
            return "Not used since the server started · \(Self.added(added))"
        }
        return "Used \(used(seen)) · \(Self.added(added))"
    }

    /// "added Dec 18", kept on one line when the hint wraps.
    private static func added(_ date: String) -> String {
        "added \(date)".replacingOccurrences(of: " ", with: "\u{00A0}")
    }

    /// How long ago the server last saw the token. This phone's own was used to ask for the list,
    /// and a server clock a little ahead would read as the future, so under a minute is "just now".
    private static func used(_ text: String, now: Date = .now) -> String {
        guard let date = Dates.utcText(text) else { return text }
        return now.timeIntervalSince(date) < 60 ? "just now" : date.formatted(.relative(presentation: .named))
    }
}
