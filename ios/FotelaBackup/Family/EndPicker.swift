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

    /// A day as "YYYY-MM-DD" on the phone's calendar, the way the core takes it.
    static func text(_ date: Date) -> String { Ends.day(date) }

    /// The phone's midnight that starts a day "YYYY-MM-DD".
    static func date(_ text: String) -> Date? { Ends.start(text) }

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
                return date.formatted(Date.FormatStyle().day().month(.abbreviated).year())
            }
            return "On a date…"
        }
    }

    private var earliest: Date {
        Self.date(firstChoosableDay(today: Ends.day(Date()))) ?? Date()
    }

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            // The title beside the menu, in a Form or not: a menu picker outside a Form shows only its
            // value. At the accessibility text sizes the title goes above, so the date is not squeezed.
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    Text(title).foregroundStyle(Palette.ink)
                    // A menu picker's own label clips text that wraps: this one wraps.
                    Menu { menu } label: {
                        HStack(alignment: .firstTextBaseline, spacing: 6) {
                            Text(words(offered.indices.contains(selected) ? offered[selected] : choice))
                                .multilineTextAlignment(.leading)
                            Image(systemName: "chevron.up.chevron.down").imageScale(.small)
                        }
                        .foregroundStyle(Palette.accent)
                    }
                }
            } else {
                LabeledContent { menu } label: { Text(title).foregroundStyle(Palette.ink) }
            }
            if asking {
                DatePicker(title, selection: Binding(get: { day }, set: { picked in
                    day = picked
                    choice = .date(date: Self.text(picked))
                }), in: earliest..., displayedComponents: .date)
                    .datePickerStyle(.graphical)
                    .labelsHidden()
            }
        }
    }

    private var menu: some View {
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
        .labelsHidden()
    }
}
