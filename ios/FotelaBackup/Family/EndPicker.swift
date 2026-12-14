import SwiftUI

/// A menu of the ways a time can end: tomorrow, in a week, in 30 days, never, or on a date. A
/// `.date(date: "")` among `offered` stands for "On a date…": choosing it shows a calendar, and the
/// binding changes only once a day is picked, to `.date(date: "YYYY-MM-DD")`.
struct EndPicker: View {
    let title: String
    let offered: [EndChoice]
    @Binding var choice: EndChoice

    @State private var asking = false
    @State private var day = Date()

    private static let utc = TimeZone(identifier: "UTC") ?? .current

    private static func formatter() -> DateFormatter {
        let format = DateFormatter()
        format.locale = Locale(identifier: "en_US_POSIX")
        format.timeZone = utc
        format.dateFormat = "yyyy-MM-dd"
        return format
    }

    /// A day as "YYYY-MM-DD" in UTC, the way the core takes it.
    static func text(_ date: Date) -> String { formatter().string(from: date) }

    static func date(_ text: String) -> Date? { formatter().date(from: text) }

    /// Whether two choices are the same kind (every `.date` is one kind).
    private func same(_ a: EndChoice, _ b: EndChoice) -> Bool {
        if case .date = a, case .date = b { return true }
        return a == b
    }

    private var selected: Int {
        offered.firstIndex(where: { same($0, choice) }) ?? 0
    }

    private func words(_ item: EndChoice) -> String {
        switch item {
        case .tomorrow: return "Tomorrow"
        case .week: return "In a week"
        case .days30: return "In 30 days"
        case .never: return "Never"
        case .date:
            if case .date(let current) = choice, !current.isEmpty, let date = Self.date(current) {
                return Dates.format(date, Date.FormatStyle().day().month(.abbreviated).year())
            }
            return "On a date…"
        }
    }

    private var earliest: Date {
        Self.date(firstChoosableDate(now: nowSeconds())) ?? Date()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Picker(title, selection: Binding(get: { selected }, set: { index in
                guard offered.indices.contains(index) else { return }
                let item = offered[index]
                if case .date = item {
                    day = max(earliest, day)
                    asking = true
                } else {
                    asking = false
                    choice = item
                }
            })) {
                ForEach(Array(offered.enumerated()), id: \.offset) { index, item in
                    Text(words(item)).tag(index)
                }
            }
            .pickerStyle(.menu)
            if asking {
                DatePicker(title, selection: Binding(get: { day }, set: { picked in
                    day = picked
                    choice = .date(date: Self.text(picked))
                }), in: earliest..., displayedComponents: .date)
                    .datePickerStyle(.graphical)
                    .environment(\.timeZone, Self.utc)
                    .labelsHidden()
            }
        }
    }
}
