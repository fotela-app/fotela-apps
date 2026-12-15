import SwiftUI

/// While faces are being found: how far, in words and as a bar. Nothing when nothing is running.
struct FindingLine: View {
    let progress: FaceProgress

    static func words(_ progress: FaceProgress) -> String {
        "Finding faces: \(progress.done.formatted()) of \(progress.total.formatted()) photos"
    }

    var body: some View {
        if progress.running {
            VStack(alignment: .leading, spacing: 6) {
                Text(Self.words(progress))
                    .monospacedDigit().scaledFont(14).foregroundStyle(Palette.muted)
                ProgressView(value: Double(min(progress.done, progress.total)), total: Double(max(progress.total, 1)))
                    .tint(Palette.accent)
                    .accessibilityLabel(Self.words(progress))
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// The named people of the library viewed, the most photos first, with the way into the review
/// above them. Opened from the People strip of Albums.
struct PeopleView: View {
    let state: LibraryState

    @State private var feed = PeopleFeed()

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    /// Three across; two at the accessibility text sizes, so a name has room.
    private var columns: [GridItem] {
        Array(repeating: GridItem(.flexible(), spacing: 10, alignment: .top),
              count: dynamicTypeSize.isAccessibilitySize ? 2 : 3)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if let problem = feed.problem {
                    Text(problem).scaledFont(14).foregroundStyle(Palette.danger)
                }
                FindingLine(progress: feed.state?.progress ?? FaceProgress(done: 0, total: 0, running: false))
                if state.canWrite, feed.anyQuestions { reviewRow }
                if !feed.loaded {
                    ProgressView().frame(maxWidth: .infinity).padding(.top, 24)
                } else if feed.people.isEmpty {
                    empty
                } else {
                    grid
                }
            }
            .padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 24)
        }
        .background(Palette.bg)
        .navigationTitle("People")
        // Large below the bar, whatever the screen that opened it uses.
        .navigationBarTitleDisplayMode(.large)
        .task(id: [state.generation.description, state.slug ?? ""]) {
            guard let client = state.client, let slug = state.slug else { return }
            await feed.watch(client: client, slug: slug)
        }
        .refreshable { await state.refresh() }
    }

    private var reviewRow: some View {
        NavigationLink {
            ReviewView(state: state)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "person.crop.circle.badge.questionmark")
                    .font(.system(size: 20)).foregroundStyle(Palette.tintInk) // fixed: drawn inside the 40-pt circle
                    .frame(width: 40, height: 40).background(Palette.tint, in: Circle())
                VStack(alignment: .leading, spacing: 1) {
                    Text("Review faces").scaledFont(17, weight: .semibold).foregroundStyle(Palette.ink)
                    if feed.open > 0 {
                        Text(FaceWords.questions(feed.open))
                            .monospacedDigit().scaledFont(14).foregroundStyle(Palette.muted)
                    }
                }
                Spacer(minLength: 8)
                Image(systemName: "chevron.right").font(.footnote).foregroundStyle(Palette.muted)
            }
            .padding(.horizontal, 16).padding(.vertical, 14)
            .frame(maxWidth: .infinity)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(feed.open > 0 ? "Review faces, \(FaceWords.questions(feed.open))" : "Review faces")
    }

    private var empty: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("No one is named yet.").scaledFont(16).foregroundStyle(Palette.ink)
            Text(state.canWrite && feed.open > 0
                 ? "Review faces to name the people in your photos."
                 : "People appear here once faces are found and named.")
                .scaledFont(14).foregroundStyle(Palette.muted)
        }
        .padding(.top, 8)
    }

    private var grid: some View {
        LazyVGrid(columns: columns, spacing: 18) {
            ForEach(feed.people, id: \.personId) { person in
                NavigationLink {
                    PersonView(state: state, personId: person.personId)
                } label: {
                    PersonFace(person: person, thumbnails: state.thumbnails, size: 104)
                }
                .buttonStyle(.plain)
            }
        }
    }
}

/// One person: their round face, name and count, as People and the Albums strip show them.
struct PersonFace: View {
    let person: NamedPerson
    let thumbnails: Thumbnails?
    let size: CGFloat
    var withCount = true

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        VStack(spacing: 6) {
            FaceCrop(face: person.cover, thumbnails: thumbnails, size: size)
            VStack(spacing: 1) {
                Text(person.name)
                    .scaledFont(withCount ? 16 : 13, weight: .semibold).foregroundStyle(Palette.ink)
                    // A third line on People at the accessibility sizes; the strip's tiles stay at two.
                    .lineLimit(withCount && dynamicTypeSize.isAccessibilitySize ? 3 : 2)
                    .multilineTextAlignment(.center)
                if withCount {
                    Text(FaceWords.photos(person.faces))
                        .monospacedDigit().scaledFont(13).foregroundStyle(Palette.muted)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(person.name), \(FaceWords.photos(person.faces))")
        .accessibilityAddTraits(.isButton)
    }
}
