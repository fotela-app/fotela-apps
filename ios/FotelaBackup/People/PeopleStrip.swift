import SwiftUI

/// Above the albums: "People", the four people with the most photos, and, for who may change the
/// library, the way into the review with the number of questions. The Albums tab reads the face
/// state and shows this only while faces are on, so nothing of it is laid out otherwise.
struct PeopleStrip: View {
    let state: LibraryState
    let feed: PeopleFeed

    var body: some View {
        VStack(spacing: 10) {
            heading
            if !feed.people.isEmpty { faces }
        }
    }

    private var heading: some View {
        HStack(spacing: 8) {
            NavigationLink {
                PeopleView(state: state)
            } label: {
                HStack(spacing: 4) {
                    Text("People").font(.system(size: 22, weight: .bold)).foregroundStyle(Palette.ink)
                    Image(systemName: "chevron.right").font(.system(size: 13, weight: .bold)).foregroundStyle(Palette.muted)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("People")
            Spacer(minLength: 0)
            if state.canWrite, feed.anyQuestions { reviewChip }
        }
    }

    private var reviewChip: some View {
        NavigationLink {
            ReviewView(state: state)
        } label: {
            HStack(spacing: 6) {
                Text("Review")
                if feed.open > 0 { Text(feed.open.formatted()).monospacedDigit() }
            }
            .font(.system(size: 15, weight: .semibold))
            .foregroundStyle(Palette.tintInk)
            .padding(.horizontal, 14).frame(minHeight: 44)
            .background(Palette.tint, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(feed.open > 0 ? "Review faces, \(FaceWords.questions(feed.open))" : "Review faces")
    }

    private var faces: some View {
        HStack(alignment: .top, spacing: 10) {
            ForEach(feed.people.prefix(4), id: \.personId) { person in
                NavigationLink {
                    PersonView(state: state, personId: person.personId)
                } label: {
                    PersonFace(person: person, thumbnails: state.thumbnails, size: 72, withCount: false)
                }
                .buttonStyle(.plain)
            }
            if feed.people.count < 4 {
                ForEach(feed.people.count..<4, id: \.self) { _ in
                    Color.clear.frame(maxWidth: .infinity).frame(height: 0)
                }
            }
        }
    }
}
