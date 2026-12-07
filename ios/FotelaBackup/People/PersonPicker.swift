import SwiftUI

/// What a typed name picks: a person of the library, or a new person of that name.
enum PersonPick: Identifiable {
    case person(NamedPerson)
    case name(String)

    var id: String {
        switch self {
        case .person(let one): one.personId
        case .name: "new"
        }
    }
}

/// Which people a typed name offers, as the page offers them (`faces/PersonPicker.tsx`).
enum PersonOffers {
    /// How many people are offered at most.
    static let shown = 6

    /// The people whose name holds the text, those whose name starts with it first; with no text,
    /// the first few (the most photos first, as the server lists them).
    static func matching(_ people: [NamedPerson], _ text: String) -> [NamedPerson] {
        let wanted = text.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if wanted.isEmpty { return Array(people.prefix(shown)) }
        let named = people.filter { $0.name.lowercased().contains(wanted) }
        let starts = named.filter { $0.name.lowercased().hasPrefix(wanted) }
        let rest = named.filter { !starts.contains($0) }
        return Array((starts + rest).prefix(shown))
    }

    /// In order: a person of exactly that name first (a name someone has is that person, not a
    /// second one), then the others it matches, then a new person where one may be made.
    static func offered(_ people: [NamedPerson], text: String, allowNew: Bool) -> [PersonPick] {
        let typed = checkPersonName(name: text)
        let exact = typed.flatMap { name in people.first { $0.name.lowercased() == name.lowercased() } }
        var out: [PersonPick] = []
        if let exact { out.append(.person(exact)) }
        out += matching(people, text).filter { $0 != exact }.map { PersonPick.person($0) }
        if allowNew, let typed, exact == nil { out.append(.name(typed)) }
        return out
    }
}

/// A name field with the people it offers under it: an existing person by name, or "New person: …".
/// The text belongs to the screen, so that another question starts with an empty field.
struct PersonPickerField: View {
    let people: [NamedPerson]
    let thumbnails: Thumbnails?
    @Binding var text: String
    var label = "Name"
    var allowNew = true
    let onPick: (PersonPick) -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Text(label).font(.system(size: 15)).foregroundStyle(Palette.muted)
                TextField("", text: $text)
                    .font(.system(size: 17)).foregroundStyle(Palette.ink)
                    .textInputAutocapitalization(.words).autocorrectionDisabled()
                    .submitLabel(.done)
                    .accessibilityLabel(label)
                    .onSubmit { if let first = offers.first { onPick(first) } }
            }
            .padding(.horizontal, 16).frame(minHeight: 48)
            ForEach(offers) { pick in
                Divider().padding(.leading, 60)
                Button { onPick(pick) } label: { row(pick) }
                    .buttonStyle(.plain)
            }
        }
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private var offers: [PersonPick] { PersonOffers.offered(people, text: text, allowNew: allowNew) }

    @ViewBuilder private func row(_ pick: PersonPick) -> some View {
        HStack(spacing: 12) {
            switch pick {
            case .person(let one):
                FaceCrop(face: one.cover, thumbnails: thumbnails, size: 32)
                Text(one.name).font(.system(size: 17)).foregroundStyle(Palette.ink).lineLimit(1)
                Spacer(minLength: 8)
                Text(FaceWords.photos(one.faces)).font(.system(size: 13)).foregroundStyle(Palette.muted).monospacedDigit()
            case .name(let name):
                Image(systemName: "plus")
                    .font(.system(size: 15, weight: .semibold)).foregroundStyle(Palette.tintInk)
                    .frame(width: 32, height: 32).background(Palette.tint, in: Circle())
                Text("New person: \(name)").font(.system(size: 17)).foregroundStyle(Palette.ink).lineLimit(2)
                Spacer(minLength: 0)
            }
        }
        .padding(.horizontal, 16).frame(minHeight: 48)
        .contentShape(Rectangle())
    }
}
