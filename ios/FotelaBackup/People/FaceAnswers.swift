import Foundation

/// What an answer about one face makes of its photo's faces, shown at once, before the server has
/// it: named, no longer named, or gone. A port of the page's `useAnswer`
/// (`screens/viewer/Faces.tsx`). A skip changes nothing on the photo.
func facesAfter(_ answer: Answer, face: AssetFace, in faces: [AssetFace]) -> [AssetFace] {
    faces.flatMap { one -> [AssetFace] in
        guard one.faceBox == face.faceBox else { return [one] }
        switch answer {
        case .yes(let personId, _):
            return [AssetFace(faceBox: one.faceBox, personId: personId, name: one.name, state: .assigned)]
        case .name(let personId, let name, _, _):
            return [AssetFace(faceBox: one.faceBox, personId: personId, name: name, state: .assigned)]
        case .no:
            return [AssetFace(faceBox: one.faceBox, personId: nil, name: nil, state: .unknown)]
        case .notFace:
            return []
        case .skip:
            return [one]
        }
    }
}

/// What the app says about faces and people, as the page says it (`i18n/en/faces.ts`).
enum FaceWords {
    static func photos(_ count: UInt64) -> String {
        count == 1 ? "1 photo" : "\(count.formatted()) photos"
    }

    static func questions(_ count: UInt64) -> String {
        count == 1 ? "1 question" : "\(count.formatted()) questions"
    }

    static func faces(_ count: Int) -> String {
        count == 1 ? "1 face" : "\(count.formatted()) faces"
    }

    static func isThis(_ name: String) -> String { "Is this \(name)?" }

    static let whoIsThis = "Who is this?"

    /// What a face of a photo says: the person named, the person suggested with a question mark, or
    /// that nobody knows yet.
    static func onPhoto(_ face: AssetFace) -> String {
        switch face.state {
        case .assigned: face.name ?? "Unknown"
        case .suggested: "\(face.name ?? "")?"
        case .unknown: whoIsThis
        }
    }

    /// The name of a list of questions, as its chip says it.
    static func list(_ tab: ReviewTab) -> String {
        switch tab {
        case .suggestions: "Is this…?"
        case .groups: "Who is this?"
        case .few: "In a few photos"
        case .unmatched: "To look at"
        case .skipped: "Skipped"
        }
    }

    /// What an answer that matches no face any more said.
    static func unmatched(verdict: String, name: String) -> String {
        switch verdict {
        case "assign": "Named \(name)"
        case "reject": "Marked as not \(name)"
        default: "Answered about \(name)"
        }
    }

    static let removedPerson = "a removed person"
}
