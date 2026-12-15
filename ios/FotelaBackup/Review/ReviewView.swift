import SwiftUI

/// Naming the people of a library by answering questions, one at a time: "Is this {name}?" Yes or No,
/// "Who is this?" a name. Each answer goes into the outbox and the next question shows at once.
/// What is shown, counted, taken back and sent is the core's (`review.rs`); this screen holds the
/// question on screen, the ticks and the field.
struct ReviewView: View {
    let state: LibraryState

    @State private var feed = ReviewFeed()
    @State private var review: Review = startReview()
    /// The faces of the question shown that are not the same person; another question starts with
    /// every face of it ticked.
    @State private var unticked = Unticked()
    @State private var problem: String?
    /// The name typed for the group shown.
    @State private var name = ""
    @State private var photo: OpenedPhoto?

    private struct Unticked { var key = ""; var faces: Set<String> = [] }
    private struct OpenedPhoto: Identifiable { let id = UUID(); let item: TimelineItem }

    private var outbox: FaceOutbox { state.outbox }

    var body: some View {
        let tab = tabShown(queue: feed.queue, review: review)
        let questions = questionsOf(queue: feed.queue, tab: tab, review: review)
        let shown = questionShown(review: review, questions: questions, tab: tab)
        let unmatched = unmatchedOf(queue: feed.queue, review: review)
        VStack(spacing: 10) {
            chips(tab: tab, unmatched: unmatched.count)
            UnsavedBanner(outbox: outbox)
                .padding(.horizontal, 16)
            if shown != nil || tab == .unmatched {
                FindingLine(progress: feed.progress).padding(.horizontal, 16)
            }
            ScrollView {
                content(tab: tab, questions: questions, shown: shown, unmatched: unmatched)
                    .padding(.horizontal, 16).padding(.top, 10).padding(.bottom, 16)
            }
        }
        .background(Palette.bg)
        .navigationTitle("Review faces")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.hidden, for: .tabBar)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { undo() } label: { Image(systemName: "arrow.uturn.backward") }
                    .buttonStyle(.glass).buttonBorderShape(.circle)
                    .disabled(review.done.isEmpty)
                    .accessibilityLabel("Undo the last answer")
            }
        }
        .safeAreaInset(edge: .bottom) {
            if let shown { answerBar(shown, questions: questions, tab: tab) }
        }
        .fullScreenCover(item: $photo) { open in
            if let viewer = ViewerView(items: [open.item], start: 0, state: state) { viewer }
        }
        // Not keyed on the generation: an answer that reaches the server raises it, and the feed
        // reads again by itself; starting the loop over would cancel the read under way.
        .task(id: state.slug ?? "") {
            guard let client = state.client, let slug = state.slug else { return }
            await feed.run(client: client, slug: slug, outbox: outbox)
        }
        .onChange(of: key(of: shown, tab: tab), initial: true) {
            // The question on screen is held as it was first shown: a reread neither moves nor
            // changes it.
            if let shown { review = pinned(review: review, question: shown) }
            name = ""
            problem = nil
        }
    }

    // MARK: The lists

    private func chips(tab: ReviewTab, unmatched: Int) -> some View {
        // The lists do not fit across a phone: the one open is brought into view, since an answer
        // can move the review to another list by itself.
        ScrollViewReader { chips in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(shownTabs(tab: tab, unmatched: unmatched), id: \.self) { one in
                        chip(one, current: one == tab).id(one)
                    }
                }
                .padding(.horizontal, 16)
            }
            .scrollBounceBehavior(.basedOnSize)
            .onChange(of: tab, initial: true) { chips.scrollTo(tab, anchor: .center) }
        }
    }

    /// The three lists always; the decisions that match no face and the questions skipped only
    /// while they have any, or while one of them is the list open.
    private func shownTabs(tab: ReviewTab, unmatched: Int) -> [ReviewTab] {
        var out: [ReviewTab] = [.suggestions, .groups, .few]
        if count(.unmatched) > 0 || unmatched > 0 || tab == .unmatched { out.append(.unmatched) }
        if count(.skipped) > 0 || !questionsOf(queue: feed.queue, tab: .skipped, review: review).isEmpty || tab == .skipped {
            out.append(.skipped)
        }
        return out
    }

    private func chip(_ one: ReviewTab, current: Bool) -> some View {
        Button {
            review.tab = one
            problem = nil
        } label: {
            HStack(spacing: 6) {
                Text(FaceWords.list(one))
                Text(count(one).formatted()).monospacedDigit().opacity(0.8)
            }
            .scaledFont(15, weight: current ? .semibold : .regular)
            .foregroundStyle(current ? Palette.onAccent : Palette.ink)
            .padding(.horizontal, 14).frame(minHeight: 44)
            .background(current ? Palette.accent : Palette.field, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(FaceWords.list(one)), \(FaceWords.questions(count(one)))")
        .accessibilityAddTraits(current ? [.isSelected] : [])
    }

    /// How many questions a list has left, from the server's count of the whole list less what this
    /// visit answered.
    private func count(_ tab: ReviewTab) -> UInt64 {
        countOf(queue: feed.queue, tab: tab, review: review, counts: feed.counts)
    }

    // MARK: What is on screen

    @ViewBuilder
    private func content(tab: ReviewTab, questions: [Question], shown: Question?, unmatched: [UnmatchedQuestion]) -> some View {
        if feed.facesOff {
            Text("This library does not find faces.")
                .scaledFont(15).foregroundStyle(Palette.muted)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else if feed.queue == nil {
            if let why = feed.problem {
                VStack(alignment: .leading, spacing: 12) {
                    Text(why).scaledFont(15).foregroundStyle(Palette.danger)
                    Button("Try again") { tryAgain() }.buttonStyle(.wideSoft)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                ProgressView().frame(maxWidth: .infinity).padding(.top, 32)
            }
        } else if tab == .unmatched {
            UnmatchedListView(entries: unmatched, people: feed.people, thumbnails: state.thumbnails,
                              openPhoto: openPhoto) { entry in
                forget(entry)
            }
        } else if let shown {
            question(shown, questions: questions)
        } else {
            ReviewStatusView(status: status, elsewhere: elsewhere(tab: tab), canUndo: !review.done.isEmpty,
                             goTo: { review.tab = $0 }, undo: undo)
        }
    }

    @ViewBuilder
    private func question(_ shown: Question, questions: [Question]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            switch shown {
            case .suggestion(_, let key, let personId, let personName, let face, let alike):
                SuggestionQuestionView(
                    name: personName, face: face, alike: alike,
                    person: feed.people.first { $0.personId == personId },
                    thumbnails: state.thumbnails, unticked: untickedHere(key),
                    toggle: { toggle($0, key: key) },
                    openPhoto: { openPhoto(face.asset) })
            case .group(_, let key, _, let faces, let size):
                GroupQuestionView(
                    faces: faces, size: size, people: feed.people, thumbnails: state.thumbnails,
                    unticked: untickedHere(key), name: $name,
                    toggle: { toggle($0, key: key) },
                    pick: { nameGroup(shown, pick: $0, questions: questions) })
            }
            if let problem {
                Text(problem).scaledFont(14).foregroundStyle(Palette.danger)
                    .frame(maxWidth: .infinity, alignment: .center)
            }
        }
    }

    /// Skip and Not a face, then the answers: No and Yes for a suggestion, Name them for a group.
    @ViewBuilder
    private func answerBar(_ shown: Question, questions: [Question], tab: ReviewTab) -> some View {
        VStack(spacing: 10) {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) {
                    small("Skip") { skip(shown, tab: tab, questions: questions) }
                    switch shown {
                    case .suggestion:
                        small("Not a face") { notAFace(shown, questions: questions) }
                    case .group:
                        small("Not a face / don’t know them") { notAFace(shown, questions: questions) }
                    }
                }
                VStack(spacing: 8) {
                    small("Skip") { skip(shown, tab: tab, questions: questions) }
                    switch shown {
                    case .suggestion:
                        small("Not a face") { notAFace(shown, questions: questions) }
                    case .group:
                        small("Not a face / don’t know them") { notAFace(shown, questions: questions) }
                    }
                }
            }
            switch shown {
            case .suggestion(_, _, let personId, _, _, _):
                HStack(spacing: 12) {
                    Button("No") { give(shown, .no(personId: personId, faces: ticked(shown)), questions: questions) }
                        .buttonStyle(.wideSoft)
                    Button("Yes") { give(shown, .yes(personId: personId, faces: ticked(shown)), questions: questions) }
                        .buttonStyle(.wideFill)
                }
            case .group:
                Button("Name them") { nameTyped(shown, questions: questions) }
                    .buttonStyle(.wideFill)
                    .disabled(checkPersonName(name: name) == nil)
            }
        }
        .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 8)
        .background(.bar)
    }

    private func small(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .scaledFont(15).foregroundStyle(Palette.ink)
                .minimumScaleFactor(0.85)
                .padding(.horizontal, 18).frame(minHeight: 44)
                .background(Palette.field, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }

    // MARK: What the review is doing

    private var status: ReviewStatus {
        statusOf(progress: feed.progress, current: feed.queue?.current, sending: outbox.sending,
                 sentAtMs: outbox.sentAtMs, readAtMs: feed.readAtMs)
    }

    private func elsewhere(tab: ReviewTab) -> QuestionsElsewhere? {
        elsewhereOf(queue: feed.queue, review: review, counts: feed.counts, tab: tab)
    }

    // MARK: Answers

    private func key(of shown: Question?, tab: ReviewTab) -> String {
        "\(tab)|\(shown.map { questionKey(question: $0) } ?? "")"
    }

    private func untickedHere(_ key: String) -> Set<String> { unticked.key == key ? unticked.faces : [] }

    private func toggle(_ face: String, key: String) {
        var faces = untickedHere(key)
        if faces.contains(face) { faces.remove(face) } else { faces.insert(face) }
        unticked = Unticked(key: key, faces: faces)
    }

    /// The faces an answer is for: the face asked about and those alike it still ticked, or a
    /// group's ticked faces.
    private func ticked(_ question: Question) -> [Face] {
        let out = untickedHere(questionKey(question: question))
        switch question {
        case .suggestion(_, _, _, _, let face, let alike):
            return [face] + alike.filter { !out.contains(faceKey(face: $0)) }
        case .group(_, _, _, let faces, _):
            return faces.filter { !out.contains(faceKey(face: $0)) }
        }
    }

    private func give(_ question: Question, _ answer: Answer, questions: [Question]) {
        // Answered already: a second tap before the next question was drawn.
        guard !review.hidden.contains(questionKey(question: question)) else { return }
        guard let client = state.client, let slug = state.slug else { return }
        problem = nil
        outbox.send(answerChanges(answer: answer), slug: slug, client: client)
        review = answered(review: review, questions: questions, question: question, answer: answer)
    }

    private func undo() {
        guard let client = state.client, let slug = state.slug, !review.done.isEmpty else { return }
        problem = nil
        // What takes the answer back is read before it is dropped.
        outbox.send(undoOfLast(review: review), slug: slug, client: client)
        review = undone(review: review)
    }

    /// Skip: asked again later, apart. Among the questions skipped it records nothing and shows the
    /// next one.
    private func skip(_ question: Question, tab: ReviewTab, questions: [Question]) {
        if tab == .skipped {
            review = passed(review: review, questions: questions, tab: tab)
            return
        }
        let faces = ticked(question)
        guard !faces.isEmpty else { problem = "Tick at least one face."; return }
        give(question, .skip(faces: faces), questions: questions)
    }

    private func notAFace(_ question: Question, questions: [Question]) {
        let faces = ticked(question)
        guard !faces.isEmpty else { problem = "Tick at least one face."; return }
        give(question, .notFace(faces: faces), questions: questions)
    }

    private func nameGroup(_ question: Question, pick: PersonPick, questions: [Question]) {
        let faces = ticked(question)
        guard !faces.isEmpty else { problem = "Tick at least one face."; return }
        switch pick {
        case .person(let one):
            give(question, .name(personId: one.personId, name: one.name, created: false, faces: faces), questions: questions)
        case .name(let typed):
            // A new person's id is made with the answer; its resends carry it unchanged.
            guard let personId = try? Changes.newId() else {
                problem = "The answer could not be prepared. Try again."
                return
            }
            give(question, .name(personId: personId, name: typed, created: true, faces: faces), questions: questions)
        }
    }

    /// "Name them": the first name offered for what was typed, as Enter takes it on the page.
    private func nameTyped(_ question: Question, questions: [Question]) {
        guard !ticked(question).isEmpty else { problem = "Tick at least one face."; return }
        // Nothing typed names no one: the first person offered for an empty field is only the one
        // with the most photos.
        guard let typed = checkPersonName(name: name),
              let first = PersonOffers.offered(feed.people, text: typed, allowNew: true).first else {
            problem = "Type a name."
            return
        }
        nameGroup(question, pick: first, questions: questions)
    }

    private func forget(_ entry: UnmatchedQuestion) {
        guard let client = state.client, let slug = state.slug else { return }
        outbox.send(forgetChanges(personId: entry.personId, face: entry.face), slug: slug, client: client)
        review = dismissed(review: review, key: entry.key)
    }

    private func openPhoto(_ asset: String) {
        guard let client = state.client else { return }
        Task {
            do {
                photo = OpenedPhoto(item: try await client.asset(asset).item)
            } catch {
                problem = LibraryState.message(error)
            }
        }
    }

    private func tryAgain() {
        guard let client = state.client, let slug = state.slug else { return }
        Task { await feed.tryAgain(client: client, slug: slug) }
    }
}
