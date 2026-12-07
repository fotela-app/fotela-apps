import SwiftUI

/// What one face of a photo asks of who may change the library: "Is this {name}?" with Yes and No, or
/// "Who is this?" with the names offered, a new person, and "Not a face". The answer is given back
/// to the screen, which sends it and changes the photo's faces at once.
struct FaceQuestionSheet: View {
    let asset: String
    let face: AssetFace
    let people: [NamedPerson]
    let thumbnails: Thumbnails?
    let answer: (Answer) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var name = ""

    private var it: Face { Face(asset: asset, faceBox: face.faceBox) }
    private var suggestion: (personId: String, name: String)? {
        guard face.state == .suggested, let personId = face.personId else { return nil }
        return (personId, face.name ?? "")
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    FaceCrop(face: it, thumbnails: thumbnails, size: 160, corner: 24)
                    if let suggestion {
                        HStack(spacing: 12) {
                            Button("No") { give(.no(personId: suggestion.personId, faces: [it])) }
                                .buttonStyle(.wideSoft)
                            Button("Yes") { give(.yes(personId: suggestion.personId, faces: [it])) }
                                .buttonStyle(.wideFill)
                        }
                    } else {
                        PersonPickerField(people: people, thumbnails: thumbnails, text: $name) { pick in
                            switch pick {
                            case .person(let one):
                                give(.name(personId: one.personId, name: one.name, created: false, faces: [it]))
                            case .name(let typed):
                                guard let personId = try? Changes.newId() else { return }
                                give(.name(personId: personId, name: typed, created: true, faces: [it]))
                            }
                        }
                        Button("Not a face") { give(.notFace(faces: [it])) }
                            .buttonStyle(.wideSoft)
                    }
                }
                .padding(16)
            }
            .background(Palette.bg)
            .navigationTitle(suggestion.map { FaceWords.isThis($0.name) } ?? FaceWords.whoIsThis)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func give(_ given: Answer) {
        answer(given)
        dismiss()
    }
}
