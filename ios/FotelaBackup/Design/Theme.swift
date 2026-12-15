import SwiftUI
import UIKit

/// The app's colours, each with its light and dark value: warm neutrals and one green accent,
/// the same values as the server's web page.
enum Palette {
    static let bg = dynamic(0xf6f5f2, 0x151514)
    static let surface = dynamic(0xffffff, 0x1e1d1c)
    static let field = dynamic(0xf0eee9, 0x272624)
    static let ink = dynamic(0x1d1c1a, 0xecebe7)
    static let muted = dynamic(0x65625c, 0xa8a49c)
    static let line = dynamic(0xdedbd4, 0x33312e)
    static let tile = dynamic(0xe7e4dd, 0x272624)
    static let accent = dynamic(0x2f5d50, 0x8fc7b3)
    static let onAccent = dynamic(0xffffff, 0x10211b)
    static let tint = dynamic(0xdde7e2, 0x26352f)
    static let tintInk = dynamic(0x1f4439, 0xbfe0d3)
    static let danger = dynamic(0xb3261e, 0xf2a39b)
    static let warn = dynamic(0xf6ead0, 0x3a2f17)
    static let warnInk = dynamic(0x5c4310, 0xf0d9a6)

    private static func dynamic(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            let v = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: CGFloat(v >> 16 & 0xff) / 255, green: CGFloat(v >> 8 & 0xff) / 255,
                           blue: CGFloat(v & 0xff) / 255, alpha: 1)
        })
    }
}

/// A round initial on the accent colour, for the person logged in and for people an album is shown to.
struct Avatar: View {
    let name: String
    var size: CGFloat = 34

    var body: some View {
        Text(name.first.map { String($0).uppercased() } ?? "?")
            .font(.system(size: size * 0.44, weight: .semibold)) // fixed: drawn inside a circle of a set size
            .foregroundStyle(Palette.onAccent)
            .frame(width: size, height: size)
            .background(Palette.accent, in: Circle())
            .accessibilityHidden(true)
    }
}

/// The big buttons: filled with the accent, tonal on the tint, or plain text (red when destructive).
struct WideButtonStyle: ButtonStyle {
    enum Kind { case fill, soft, plain }
    var kind: Kind = .fill

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaledFont(17, weight: .semibold)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 12)
            .frame(maxWidth: .infinity, minHeight: 50)
            .foregroundStyle(kind == .fill ? Palette.onAccent : kind == .soft ? Palette.tintInk
                             : configuration.role == .destructive ? Palette.danger : Palette.accent)
            .background {
                switch kind {
                case .fill: Capsule().fill(Palette.accent)
                case .soft: Capsule().fill(Palette.tint)
                case .plain: Color.clear
                }
            }
            .opacity(configuration.isPressed ? 0.7 : 1)
            .contentShape(Capsule())
    }
}

/// A round button's face: one symbol in a circle, filled with the accent or tonal on the tint.
/// The button that holds it carries the words as its accessibility label.
struct IconCircle: View {
    let symbol: String
    var filled = true
    var size: CGFloat = 60

    var body: some View {
        Image(systemName: symbol)
            .font(.system(size: size * 0.37, weight: .semibold)) // fixed: a glyph in a circle of a set size
            .foregroundStyle(filled ? Palette.onAccent : Palette.tintInk)
            .frame(width: size, height: size)
            .background(filled ? Palette.accent : Palette.tint, in: Circle())
            .contentShape(Circle())
    }
}

extension ButtonStyle where Self == WideButtonStyle {
    static var wideFill: WideButtonStyle { WideButtonStyle(kind: .fill) }
    static var wideSoft: WideButtonStyle { WideButtonStyle(kind: .soft) }
    static var widePlain: WideButtonStyle { WideButtonStyle(kind: .plain) }
}

/// A day's heading over its rows: the day on the left, the count on the right.
struct DayHeading: View {
    let title: String
    let count: Int
    var note: String? = nil

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title).scaledFont(15, weight: .semibold).foregroundStyle(Palette.ink)
            Spacer()
            Text(note ?? Self.items(count)).monospacedDigit().scaledFont(13).foregroundStyle(Palette.muted)
        }
        .padding(.horizontal, 16)
    }

    static func items(_ n: Int) -> String { n == 1 ? "1 item" : "\(n.formatted()) items" }
}

/// How the app writes days and months.
enum Dates {
    private static let utc = TimeZone(identifier: "UTC") ?? .current

    /// "2026-10-18" as "Sunday 18 October", with the year when it is not this year's.
    static func dayTitle(_ day: String, now: Date = .now) -> String {
        guard let date = parse(day) else { return day }
        var style = Date.FormatStyle(timeZone: utc).weekday(.wide).day().month(.wide)
        if Calendar.current.component(.year, from: now) != year(day) { style = style.year() }
        return date.formatted(style)
    }

    /// "2026-10" as "October 2026".
    static func monthTitle(_ month: String) -> String {
        guard let date = parse(month + "-01") else { return month }
        return date.formatted(Date.FormatStyle(timeZone: utc).month(.wide).year())
    }

    /// "2026-10" as "Oct 2026", for the scrubber.
    static func monthShort(_ month: String) -> String {
        guard let date = parse(month + "-01") else { return month }
        return date.formatted(Date.FormatStyle(timeZone: utc).month(.abbreviated).year())
    }

    /// A wall-clock "YYYY-MM-DDTHH:MM:SS" (no zone) as a Date in UTC, so that formatting it in UTC
    /// shows the clock time as taken.
    static func wallClock(_ text: String) -> Date? {
        wallClockFormat.date(from: String(text.prefix(19)))
    }

    /// Made once: making a formatter costs more than reading many dates with it.
    private static let wallClockFormat: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = utc
        f.calendar = Calendar(identifier: .gregorian)
        f.calendar.timeZone = utc
        f.dateFormat = "yyyy-MM-dd'T'HH:mm:ss"
        return f
    }()

    /// A UTC "YYYY-MM-DDTHH:MM:SSZ" as a Date.
    static func utcText(_ text: String) -> Date? { try? Date(text, strategy: .iso8601) }

    /// Formats a wall-clock Date (from `wallClock`) with the given style, in UTC.
    static func format(_ date: Date, _ style: Date.FormatStyle) -> String {
        var s = style
        s.timeZone = utc
        return date.formatted(s)
    }

    private static func parse(_ day: String) -> Date? { wallClock(String(day.prefix(10)) + "T00:00:00") }
    private static func year(_ day: String) -> Int { Int(day.prefix(4)) ?? 0 }
}

/// When a collect link, an invitation or an account ends. A choice ends as a day begins on the
/// phone's calendar: the core works out which day (`endDay`), this turns its local midnight into
/// the UTC time the server reads, and an end the server holds is shown as the phone's day of it.
enum Ends {
    /// A day, "YYYY-MM-DD", on the phone's calendar.
    private static func dayFormat() -> DateFormatter {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.calendar = Calendar(identifier: .gregorian)
        f.timeZone = .current
        f.dateFormat = "yyyy-MM-dd"
        return f
    }

    /// The phone's day of a moment, "YYYY-MM-DD".
    static func day(_ date: Date) -> String { dayFormat().string(from: date) }

    /// The phone's midnight that starts a day "YYYY-MM-DD".
    static func start(_ day: String) -> Date? {
        guard let noon = dayFormat().date(from: day) else { return nil }
        return Calendar.current.startOfDay(for: noon)
    }

    /// The UTC time the server reads for a choice, `nil` for never.
    static func time(_ choice: EndChoice, now: Date = .now) throws -> String? {
        guard let ending = try endDay(choice: choice, today: Self.day(now)) else { return nil }
        guard let begins = Self.start(ending) else { throw CoreError.Invalid(message: "That date is out of range.") }
        return begins.formatted(.iso8601)
    }

    /// The phone's day of an end the server holds, "YYYY-MM-DD".
    static func day(_ ends: String) -> String? { Dates.utcText(ends).map(day) }

    /// An end the server holds, written on the phone's calendar ("Jan 20", "Jan 20, 2027").
    static func text(_ ends: String, _ style: Date.FormatStyle) -> String {
        guard let date = Dates.utcText(ends) else { return ends }
        var s = style
        s.timeZone = .current
        return date.formatted(s)
    }
}

/// Text at the design's size, grown or shrunk with the text size chosen in Settings (Dynamic
/// Type), in step with the system text style nearest that size. At the default size it is
/// exactly the size given.
struct ScaledFont: ViewModifier {
    @ScaledMetric private var size: CGFloat
    private let weight: Font.Weight
    private let design: Font.Design

    init(size: CGFloat, weight: Font.Weight, design: Font.Design) {
        _size = ScaledMetric(wrappedValue: size, relativeTo: Self.style(for: size))
        self.weight = weight
        self.design = design
    }

    func body(content: Content) -> some View {
        content.font(.system(size: size, weight: weight, design: design))
    }

    /// The system text style whose default size is nearest at or below `size`.
    static func style(for size: CGFloat) -> Font.TextStyle {
        switch size {
        case ..<12: .caption2
        case ..<13: .caption
        case ..<15: .footnote
        case ..<16: .subheadline
        case ..<17: .callout
        case ..<20: .body
        case ..<22: .title3
        case ..<28: .title2
        case ..<34: .title
        default: .largeTitle
        }
    }
}

extension View {
    /// The system font at `size`, following the text size chosen in Settings; see `ScaledFont`.
    func scaledFont(_ size: CGFloat, weight: Font.Weight = .regular, design: Font.Design = .default) -> some View {
        modifier(ScaledFont(size: size, weight: weight, design: design))
    }
}
