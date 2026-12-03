import SwiftUI

/// Changing when a photo was taken: the wall-clock date and time, and the offset from UTC.
struct ChangeTimeSheet: View {
    let state: LibraryState
    let asset: String
    let captured: String?
    let offsetMin: Int32?
    /// Called after the change went through, or on Cancel.
    let onDone: () -> Void

    @State private var date: Date
    @State private var offset: Int32?
    @State private var saving = false
    @State private var problem: String?

    private static let utc = TimeZone(identifier: "UTC") ?? .current
    private static let offsets: [Int32] = Array(stride(from: -720, through: 840, by: 15)).map { Int32($0) }

    init(state: LibraryState, asset: String, captured: String?, offsetMin: Int32?, onDone: @escaping () -> Void) {
        self.state = state
        self.asset = asset
        self.captured = captured
        self.offsetMin = offsetMin
        self.onDone = onDone
        _date = State(initialValue: captured.flatMap { Dates.wallClock($0) } ?? Date())
        _offset = State(initialValue: offsetMin)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    DatePicker("Date and time", selection: $date, displayedComponents: [.date, .hourAndMinute])
                        .datePickerStyle(.graphical)
                        .environment(\.timeZone, Self.utc)
                }
                Section {
                    Picker("Time zone", selection: $offset) {
                        Text("Not known").tag(Int32?.none)
                        ForEach(Self.offsets, id: \.self) { minutes in
                            Text(Self.label(minutes)).tag(Int32?.some(minutes))
                        }
                    }
                }
                if let problem {
                    Section { Text(problem).foregroundStyle(Palette.danger) }
                }
            }
            .scrollContentBackground(.hidden)
            .background(Palette.surface)
            .navigationTitle("Change time")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { onDone() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { save() }.disabled(saving)
                }
            }
        }
    }

    /// "UTC+01:00" for 60, "UTC−03:30" for -210.
    private static func label(_ minutes: Int32) -> String {
        let sign = minutes < 0 ? "\u{2212}" : "+"
        let m = abs(minutes)
        return "UTC" + sign + String(format: "%02d:%02d", m / 60, m % 60)
    }

    private func save() {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = Self.utc
        f.dateFormat = "yyyy-MM-dd'T'HH:mm:ss"
        let local = f.string(from: date)
        saving = true
        Task {
            do {
                try await Changes.apply(.setCaptured(asset: asset, local: local, offsetMin: offset), state: state)
                onDone()
            } catch {
                problem = LibraryState.message(error)
                saving = false
            }
        }
    }
}
