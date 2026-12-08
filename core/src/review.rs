//! The review of a visit: the server's questions less what was answered or skipped here, plus
//! what was taken back; the question on screen per list, held as it was shown; and the operations
//! each answer records. A port of the page's `faces/review.ts` and `faces/answers.ts`
//! (`docs/architecture/web-page.md` §32.10 in the server's repository), with its tests.
//!
//! Every function here is pure: the platform holds the [`Review`] and passes it back in, and gets
//! a new one. Sending the operations, and when to send them (one at a time, resent with the same
//! op id), is the platform's; this says only what to send.

use std::collections::{HashMap, HashSet};

use crate::faces::{Face, FaceCounts, FaceGroup, FaceProgress, FaceQueue, PersonSuggestions};
use crate::ops::Change;

/// Which list a question is in. Each is a tab, and each has a place of its own.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum QuestionList {
    /// "Is this …?": one face, with the person the server suggests for it.
    Suggestions,
    /// "Who is this?" about a group of faces of one unknown person, 5 photos or more.
    Groups,
    /// The same question about the smaller groups, mostly strangers, kept apart so that they do
    /// not come between the people being named.
    Few,
    /// The questions about faces skipped (`face.skip`), of either kind, asked apart.
    Skipped,
}

/// Which questions are on screen. The tabs are shown in this order; the questions skipped come
/// last, and are never the first shown.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum ReviewTab {
    Suggestions,
    Groups,
    Few,
    /// Decisions given before the model changed that match no face it finds now.
    Unmatched,
    Skipped,
}

/// Every tab, in the order they are shown.
const TABS: [ReviewTab; 5] = [
    ReviewTab::Suggestions,
    ReviewTab::Groups,
    ReviewTab::Few,
    ReviewTab::Unmatched,
    ReviewTab::Skipped,
];

/// The lists that may be the first shown, in order.
const FIRST: [QuestionList; 3] = [
    QuestionList::Suggestions,
    QuestionList::Groups,
    QuestionList::Few,
];

/// The questions a tab holds, or None for the tab of decisions that match no face.
#[uniffi::export]
pub fn list_of_tab(tab: ReviewTab) -> Option<QuestionList> {
    match tab {
        ReviewTab::Suggestions => Some(QuestionList::Suggestions),
        ReviewTab::Groups => Some(QuestionList::Groups),
        ReviewTab::Few => Some(QuestionList::Few),
        ReviewTab::Skipped => Some(QuestionList::Skipped),
        ReviewTab::Unmatched => None,
    }
}

/// The tab a list is shown in.
#[uniffi::export]
pub fn tab_of_list(list: QuestionList) -> ReviewTab {
    match list {
        QuestionList::Suggestions => ReviewTab::Suggestions,
        QuestionList::Groups => ReviewTab::Groups,
        QuestionList::Few => ReviewTab::Few,
        QuestionList::Skipped => ReviewTab::Skipped,
    }
}

/// One question, carrying the list it is in: a face skipped in one list is asked in another, as
/// another question, so a question's key names its list too.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum Question {
    /// "Is this Mum?" about `face`, and the faces near-identical to it (`alike`), on other
    /// photos, that the same answer answers.
    Suggestion {
        list: QuestionList,
        key: String,
        person_id: String,
        name: String,
        face: Face,
        alike: Vec<Face>,
    },
    /// "Who is this?" about the faces of one unknown person. `faces` are those still open here,
    /// of the at most 24 the server listed; `size` is how many the group has.
    Group {
        list: QuestionList,
        key: String,
        group_id: String,
        faces: Vec<Face>,
        size: u64,
    },
}

/// A decision that matches no face the model finds now, to be looked at and let go of.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct UnmatchedQuestion {
    pub key: String,
    pub person_id: String,
    /// `assign` or `reject`.
    pub verdict: String,
    pub face: Face,
}

/// What a person answers about a question. The faces are the ones the answer is for: the face
/// asked about and those alike it still ticked, or a group's ticked faces. Faces left unticked
/// stay open.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum Answer {
    /// These faces are this person.
    Yes { person_id: String, faces: Vec<Face> },
    /// These faces are not this person.
    No { person_id: String, faces: Vec<Face> },
    /// Not a face, or nobody the family knows.
    NotFace { faces: Vec<Face> },
    /// These faces are this person, named by this answer. `created` when the answer makes the
    /// person: a new person and their first face are two operations.
    Name {
        person_id: String,
        name: String,
        created: bool,
        faces: Vec<Face>,
    },
    /// To be asked again later, apart.
    Skip { faces: Vec<Face> },
}

/// One answer of this visit, and the marks it hid.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct AnswerGiven {
    pub question: Question,
    pub answer: Answer,
    pub hides: Vec<String>,
}

/// The review as this visit sees it. The platform holds it and passes it back in; nothing here is
/// read from it by hand but `tab` and `done`.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Review {
    /// Faces, groups and unmatched decisions answered or skipped in this visit: a reread does not
    /// bring them back.
    pub hidden: HashSet<String>,
    /// The answers given, newest last, for undo.
    pub done: Vec<AnswerGiven>,
    /// The question shown, per list, as it was when it was first shown: a reread does not change
    /// it. Keyed by the list; read it with `question_shown`.
    pub at: HashMap<String, Question>,
    /// The tab on screen. None: the first that has questions (`tab_shown`).
    pub tab: Option<ReviewTab>,
    /// Questions taken back with undo, asked again as they were: a reread made after the answer
    /// reached the server no longer lists them, and the server may not ask them again until it
    /// next proposes.
    pub back: Vec<Question>,
}

/// A review that has answered nothing.
#[uniffi::export]
pub fn start_review() -> Review {
    Review {
        hidden: HashSet::new(),
        done: Vec::new(),
        at: HashMap::new(),
        tab: None,
        back: Vec::new(),
    }
}

/// The list a question is in.
#[uniffi::export]
pub fn question_list(question: Question) -> QuestionList {
    list_in(&question)
}

/// A question's key, which names its list as well as its face or group.
#[uniffi::export]
pub fn question_key(question: Question) -> String {
    key_in(&question).to_string()
}

/// Every face a question is about: the face asked about and those alike it, or a group's faces.
#[uniffi::export]
pub fn question_faces(question: Question) -> Vec<Face> {
    faces_in(&question)
}

fn list_in(question: &Question) -> QuestionList {
    match question {
        Question::Suggestion { list, .. } | Question::Group { list, .. } => *list,
    }
}

fn key_in(question: &Question) -> &str {
    match question {
        Question::Suggestion { key, .. } | Question::Group { key, .. } => key,
    }
}

fn faces_in(question: &Question) -> Vec<Face> {
    match question {
        Question::Suggestion { face, alike, .. } => {
            let mut out = vec![face.clone()];
            out.extend(alike.iter().cloned());
            out
        }
        Question::Group { faces, .. } => faces.clone(),
    }
}

/// The name of a list, in a question's key and in `Review::at`.
fn list_mark(list: QuestionList) -> &'static str {
    match list {
        QuestionList::Suggestions => "suggestions",
        QuestionList::Groups => "groups",
        QuestionList::Few => "few",
        QuestionList::Skipped => "skipped",
    }
}

fn face_mark(face: &Face) -> String {
    format!("f:{}", crate::faces::key_of(face))
}

fn suggestion_key(list: QuestionList, face: &Face) -> String {
    format!("{}|{}", list_mark(list), face_mark(face))
}

fn group_key(list: QuestionList, group_id: &str) -> String {
    format!("{}|g:{group_id}", list_mark(list))
}

/// Whether a question is still to be answered here: neither it nor (for a suggestion) its face
/// was answered.
fn is_open(question: &Question, hidden: &HashSet<String>) -> bool {
    if hidden.contains(key_in(question)) {
        return false;
    }
    match question {
        Question::Group { .. } => true,
        Question::Suggestion { face, .. } => !hidden.contains(&face_mark(face)),
    }
}

fn at_in(review: &Review, list: QuestionList) -> Option<&Question> {
    review.at.get(list_mark(list))
}

fn set_at(at: &mut HashMap<String, Question>, list: QuestionList, question: Option<Question>) {
    match question {
        Some(question) => at.insert(list_mark(list).to_string(), question),
        None => at.remove(list_mark(list)),
    };
}

/// The questions taken back first, as they were asked, then those listed that are not among them.
fn with_back(again: Vec<Question>, listed: Vec<Question>) -> Vec<Question> {
    let keys: HashSet<&str> = again.iter().map(key_in).collect();
    let rest: Vec<Question> = listed
        .into_iter()
        .filter(|one| !keys.contains(key_in(one)))
        .collect();
    let mut out = again;
    out.extend(rest);
    out
}

/// The questions of one list: those taken back first, then those the server lists, less what was
/// answered here. The tab of unmatched decisions has none; read it with `unmatched_of`.
#[uniffi::export]
pub fn questions_of(queue: Option<FaceQueue>, tab: ReviewTab, review: Review) -> Vec<Question> {
    match list_of_tab(tab) {
        Some(list) => questions_in(queue.as_ref(), list, &review.hidden, &review.back),
        None => Vec::new(),
    }
}

/// A face taken back here is asked in the list it was taken back in, and in no other while it is
/// open there: the server may list it elsewhere until it has the undo (a skip taken back, say).
fn questions_in(
    queue: Option<&FaceQueue>,
    list: QuestionList,
    hidden: &HashSet<String>,
    back: &[Question],
) -> Vec<Question> {
    let mine: Vec<&Question> = back.iter().filter(|one| list_in(one) == list).collect();
    let mut listed_hidden = hidden.clone();
    for one in back {
        if list_in(one) != list && is_open(one, hidden) {
            listed_hidden.extend(faces_in(one).iter().map(face_mark));
        }
    }
    let suggested =
        |listed: &[PersonSuggestions]| suggestions_in(listed, list, hidden, &listed_hidden, &mine);
    let grouped = |listed: &[FaceGroup]| groups_in(listed, list, hidden, &listed_hidden, &mine);
    match list {
        QuestionList::Suggestions => suggested(queue.map_or(&[], |q| &q.suggestions)),
        QuestionList::Groups => grouped(queue.map_or(&[], |q| &q.groups)),
        QuestionList::Few => grouped(queue.map_or(&[], |q| &q.few)),
        QuestionList::Skipped => {
            let mut out = suggested(queue.map_or(&[], |q| &q.skipped_suggestions));
            out.extend(grouped(queue.map_or(&[], |q| &q.skipped_groups)));
            out
        }
    }
}

fn suggestions_in(
    listed: &[PersonSuggestions],
    list: QuestionList,
    hidden: &HashSet<String>,
    listed_hidden: &HashSet<String>,
    back: &[&Question],
) -> Vec<Question> {
    let again: Vec<Question> = back
        .iter()
        .filter(|one| matches!(one, Question::Suggestion { .. }) && is_open(one, hidden))
        .map(|one| (*one).clone())
        .collect();
    let mut fresh = Vec::new();
    for person in listed {
        for one in &person.faces {
            let key = suggestion_key(list, &one.face);
            if listed_hidden.contains(&key) || listed_hidden.contains(&face_mark(&one.face)) {
                continue;
            }
            fresh.push(Question::Suggestion {
                list,
                key,
                person_id: person.person_id.clone(),
                name: person.name.clone(),
                face: one.face.clone(),
                alike: one
                    .alike
                    .iter()
                    .filter(|other| !listed_hidden.contains(&face_mark(other)))
                    .cloned()
                    .collect(),
            });
        }
    }
    with_back(again, fresh)
}

/// A group keeps the faces of it not answered here; a group with none left, or skipped, is gone.
fn open_group(
    list: QuestionList,
    group_id: &str,
    faces: &[Face],
    size: u64,
    hiding: &HashSet<String>,
) -> Option<Question> {
    let key = group_key(list, group_id);
    let faces: Vec<Face> = faces
        .iter()
        .filter(|face| !hiding.contains(&face_mark(face)))
        .cloned()
        .collect();
    if hiding.contains(&key) || faces.is_empty() {
        return None;
    }
    Some(Question::Group {
        list,
        key,
        group_id: group_id.to_string(),
        faces,
        size,
    })
}

fn groups_in(
    listed: &[FaceGroup],
    list: QuestionList,
    hidden: &HashSet<String>,
    listed_hidden: &HashSet<String>,
    back: &[&Question],
) -> Vec<Question> {
    let again: Vec<Question> = back
        .iter()
        .filter_map(|one| match one {
            Question::Group {
                group_id,
                faces,
                size,
                ..
            } => open_group(list, group_id, faces, *size, hidden),
            Question::Suggestion { .. } => None,
        })
        .collect();
    let fresh: Vec<Question> = listed
        .iter()
        .filter_map(|group| {
            open_group(
                list,
                &group.group_id,
                &group.faces,
                group.size,
                listed_hidden,
            )
        })
        .collect();
    with_back(again, fresh)
}

/// The decisions that match no face any more, less those let go of here.
#[uniffi::export]
pub fn unmatched_of(queue: Option<FaceQueue>, review: Review) -> Vec<UnmatchedQuestion> {
    unmatched_in(queue.as_ref(), &review.hidden)
}

fn unmatched_in(queue: Option<&FaceQueue>, hidden: &HashSet<String>) -> Vec<UnmatchedQuestion> {
    queue
        .map_or(&[][..], |q| &q.unmatched)
        .iter()
        .filter_map(|one| {
            let key = format!("u:{}:{}", one.person_id, crate::faces::key_of(&one.face));
            (!hidden.contains(&key)).then(|| UnmatchedQuestion {
                key,
                person_id: one.person_id.clone(),
                verdict: one.verdict.clone(),
                face: one.face.clone(),
            })
        })
        .collect()
}

fn count_in(counts: &FaceCounts, tab: ReviewTab) -> u64 {
    match tab {
        ReviewTab::Suggestions => counts.suggestions,
        ReviewTab::Groups => counts.groups,
        ReviewTab::Few => counts.few,
        ReviewTab::Unmatched => counts.unmatched,
        ReviewTab::Skipped => counts.skipped,
    }
}

/// How many questions a tab has left: the server's count of its whole list, less those it listed
/// that were answered here, plus those taken back here that it no longer lists. 0 when the list
/// is empty here, unless the server cut it at `limit` and has more to send. Before the queue is
/// read, the count the library's face state gives (`counts`).
#[uniffi::export]
pub fn count_of(
    queue: Option<FaceQueue>,
    tab: ReviewTab,
    review: Review,
    counts: FaceCounts,
) -> u64 {
    let Some(queue) = queue.as_ref() else {
        return count_in(&counts, tab);
    };
    let whole = count_in(&queue.counts, tab);
    let nothing = HashSet::new();
    let (all, open) = match list_of_tab(tab) {
        Some(list) => (
            questions_in(Some(queue), list, &nothing, &[]).len(),
            questions_in(Some(queue), list, &review.hidden, &review.back).len(),
        ),
        None => (
            unmatched_in(Some(queue), &nothing).len(),
            unmatched_in(Some(queue), &review.hidden).len(),
        ),
    };
    (whole + open as u64).saturating_sub(all as u64)
}

/// A tab with questions left and how many: what to offer when the tab on screen has nothing to
/// ask.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct QuestionsElsewhere {
    pub tab: ReviewTab,
    pub count: u64,
}

/// The first other tab with questions left, in the order the tabs are shown.
#[uniffi::export]
pub fn elsewhere_of(
    queue: Option<FaceQueue>,
    review: Review,
    counts: FaceCounts,
    tab: ReviewTab,
) -> Option<QuestionsElsewhere> {
    TABS.into_iter().filter(|one| *one != tab).find_map(|one| {
        let count = count_of(queue.clone(), one, review.clone(), counts);
        (count > 0).then_some(QuestionsElsewhere { tab: one, count })
    })
}

/// The tab on screen: the one chosen, else the first list with questions, else the unmatched
/// decisions when there are any, else the suggestions. The questions skipped are never the first.
#[uniffi::export]
pub fn tab_shown(queue: Option<FaceQueue>, review: Review) -> ReviewTab {
    if let Some(tab) = review.tab {
        return tab;
    }
    let queue = queue.as_ref();
    for list in FIRST {
        if !questions_in(queue, list, &review.hidden, &review.back).is_empty() {
            return tab_of_list(list);
        }
    }
    if unmatched_in(queue, &review.hidden).is_empty() {
        ReviewTab::Suggestions
    } else {
        ReviewTab::Unmatched
    }
}

/// The question shown in a tab: the one on screen as it was first shown, while it is not
/// answered (a reread neither moves nor changes it), less the faces answered since; else the
/// first of `questions`. A group whose every face was answered since (in another list) is gone.
/// None for the tab of unmatched decisions.
#[uniffi::export]
pub fn question_shown(
    review: Review,
    questions: Vec<Question>,
    tab: ReviewTab,
) -> Option<Question> {
    let list = list_of_tab(tab)?;
    shown_in(&questions, at_in(&review, list), &review.hidden)
}

fn shown_in(
    questions: &[Question],
    at: Option<&Question>,
    hidden: &HashSet<String>,
) -> Option<Question> {
    let Some(at) = at.filter(|one| is_open(one, hidden)) else {
        return questions.first().cloned();
    };
    let kept = |faces: &[Face]| -> Vec<Face> {
        faces
            .iter()
            .filter(|face| !hidden.contains(&face_mark(face)))
            .cloned()
            .collect()
    };
    match at {
        Question::Suggestion {
            list,
            key,
            person_id,
            name,
            face,
            alike,
        } => Some(Question::Suggestion {
            list: *list,
            key: key.clone(),
            person_id: person_id.clone(),
            name: name.clone(),
            face: face.clone(),
            alike: kept(alike),
        }),
        Question::Group {
            list,
            key,
            group_id,
            faces,
            size,
        } => {
            let faces = kept(faces);
            if faces.is_empty() {
                return questions.first().cloned();
            }
            Some(Question::Group {
                list: *list,
                key: key.clone(),
                group_id: group_id.clone(),
                faces,
                size: *size,
            })
        }
    }
}

/// Where `question` is in `questions`: None when a reread no longer lists it.
#[uniffi::export]
pub fn place_of(questions: Vec<Question>, question: Question) -> Option<u32> {
    place_in(&questions, &question).map(|at| at as u32)
}

fn place_in(questions: &[Question], question: &Question) -> Option<usize> {
    questions
        .iter()
        .position(|one| key_in(one) == key_in(question))
}

/// What an answer hides: the question, and the faces it answered for (faces unticked stay open).
/// A skip hides the question in its list only: its faces are asked in the list of those skipped.
fn hides_of(question: &Question, answer: &Answer) -> Vec<String> {
    let mut out = vec![key_in(question).to_string()];
    if !matches!(answer, Answer::Skip { .. }) {
        out.extend(answer_faces(answer).iter().map(face_mark));
    }
    out
}

fn answer_faces(answer: &Answer) -> &[Face] {
    match answer {
        Answer::Yes { faces, .. }
        | Answer::No { faces, .. }
        | Answer::NotFace { faces }
        | Answer::Name { faces, .. }
        | Answer::Skip { faces } => faces,
    }
}

/// The answer recorded, the question hidden, and the place moved to the next question still open
/// (from the first after the last).
#[uniffi::export]
pub fn answered(
    review: Review,
    questions: Vec<Question>,
    question: Question,
    answer: Answer,
) -> Review {
    let hides = hides_of(&question, &answer);
    let mut hidden = review.hidden;
    hidden.extend(hides.iter().cloned());
    let place = place_in(&questions, &question);
    let onward = questions[place.map_or(0, |at| at + 1)..]
        .iter()
        .chain(questions[..place.unwrap_or(0)].iter())
        .find(|one| is_open(one, &hidden))
        .cloned();
    let mut at = review.at;
    set_at(&mut at, list_in(&question), onward);
    let mut done = review.done;
    done.push(AnswerGiven {
        question,
        answer,
        hides,
    });
    Review {
        hidden,
        done,
        at,
        tab: review.tab,
        back: review.back,
    }
}

/// The last answer taken back: its question open again and shown, in the list it was answered in.
/// Send `undo_of_last` before this. A face is asked in one list: a question taken back earlier in
/// another list about the same faces (a skipped question answered, then the answer and the skip
/// taken back) is dropped.
#[uniffi::export]
pub fn undone(review: Review) -> Review {
    let Some(last) = review.done.last().cloned() else {
        return review;
    };
    let mut hidden = review.hidden;
    for mark in &last.hides {
        hidden.remove(mark);
    }
    let list = list_in(&last.question);
    let these: HashSet<String> = faces_in(&last.question).iter().map(face_mark).collect();
    let elsewhere = |one: &Question| {
        list_in(one) != list
            && faces_in(one)
                .iter()
                .any(|face| these.contains(&face_mark(face)))
    };
    let mut back: Vec<Question> = review
        .back
        .into_iter()
        .filter(|one| key_in(one) != key_in(&last.question) && !elsewhere(one))
        .collect();
    back.push(last.question.clone());
    let mut done = review.done;
    done.pop();
    let mut at = review.at;
    set_at(&mut at, list, Some(last.question));
    Review {
        hidden,
        done,
        at,
        tab: Some(tab_of_list(list)),
        back,
    }
}

/// The place moved by one question, staying at the ends; from a question no longer listed, to the
/// first.
#[uniffi::export]
pub fn moved(review: Review, questions: Vec<Question>, tab: ReviewTab, forward: bool) -> Review {
    let Some(list) = list_of_tab(tab) else {
        return review;
    };
    let Some(shown) = shown_in(&questions, at_in(&review, list), &review.hidden) else {
        return review;
    };
    let to = match place_in(&questions, &shown) {
        None => questions.first(),
        Some(at) => {
            let last = questions.len() - 1;
            let step = if forward {
                at + 1
            } else {
                at.saturating_sub(1)
            };
            questions.get(step.min(last))
        }
    };
    match to {
        None => review,
        Some(to) => {
            let mut at = review.at;
            set_at(&mut at, list, Some(to.clone()));
            Review { at, ..review }
        }
    }
}

/// The place on the next question, after the last on the first: a question asked again later in
/// this visit, recording nothing.
#[uniffi::export]
pub fn passed(review: Review, questions: Vec<Question>, tab: ReviewTab) -> Review {
    let Some(list) = list_of_tab(tab) else {
        return review;
    };
    let Some(shown) = shown_in(&questions, at_in(&review, list), &review.hidden) else {
        return review;
    };
    if questions.is_empty() {
        // The question shown is the one held from before, which a reread no longer lists: there
        // is nothing to pass on to.
        return review;
    }
    let onward = place_in(&questions, &shown).map_or(0, |at| at + 1) % questions.len();
    let to = &questions[onward];
    if key_in(to) == key_in(&shown) {
        return review;
    }
    let to = to.clone();
    let mut at = review.at;
    set_at(&mut at, list, Some(to));
    Review { at, ..review }
}

/// The question shown held as it is, so that a reread neither moves it nor changes it.
#[uniffi::export]
pub fn pinned(review: Review, question: Question) -> Review {
    let list = list_in(&question);
    if at_in(&review, list).map(key_in) == Some(key_in(&question)) {
        return review;
    }
    let mut at = review.at;
    set_at(&mut at, list, Some(question));
    Review { at, ..review }
}

/// An unmatched decision looked at and let go of: hidden here. Send `forget_changes` for it.
#[uniffi::export]
pub fn dismissed(review: Review, key: String) -> Review {
    let mut hidden = review.hidden;
    hidden.insert(key);
    Review { hidden, ..review }
}

/// What the review is doing while a list has nothing to ask.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ReviewStatus {
    /// Faces are still being found, `done` of `total` photos.
    Finding { done: u64, total: u64 },
    /// Answers are on their way, or the server has not asked again from every answer yet.
    Updating,
    /// Nothing is running. `checked` is how many photos were checked, once finding has run to the
    /// end; None while it has not.
    Finished { checked: Option<u64> },
}

/// Finding while faces are still being found; updating while answers are on their way
/// (`sending`), or were answered after the queue was last read (`sent_at_ms` after
/// `read_at_ms`), or while the server has not yet asked again from every answer (`current` not
/// true, which covers an answer that does not say); else finished. Never from a read being under
/// way: the queue is read every 400 ms while the server catches up, and the status would blink
/// with it.
#[uniffi::export]
pub fn status_of(
    progress: FaceProgress,
    current: Option<bool>,
    sending: bool,
    sent_at_ms: u64,
    read_at_ms: u64,
) -> ReviewStatus {
    if progress.running {
        return ReviewStatus::Finding {
            done: progress.done,
            total: progress.total,
        };
    }
    if sending || sent_at_ms > read_at_ms || current != Some(true) {
        return ReviewStatus::Updating;
    }
    ReviewStatus::Finished {
        checked: (progress.total > 0 && progress.done >= progress.total).then_some(progress.total),
    }
}

/// What recording an answer sends, in order: a new person is made before faces are given to them.
/// Each change needs its own op id, made once, and a resend carries the same one.
#[uniffi::export]
pub fn answer_changes(answer: Answer) -> Vec<Change> {
    match answer {
        Answer::Yes { person_id, faces } => vec![Change::FaceAssign { person_id, faces }],
        Answer::No { person_id, faces } => vec![Change::FaceReject { person_id, faces }],
        Answer::NotFace { faces } => vec![Change::FaceIgnore { faces, value: true }],
        Answer::Name {
            person_id,
            name,
            created,
            faces,
        } => {
            let mut out = Vec::new();
            if created {
                out.push(Change::PersonCreate {
                    person_id: person_id.clone(),
                    name,
                });
            }
            out.push(Change::FaceAssign { person_id, faces });
            out
        }
        Answer::Skip { faces } => vec![Change::FaceSkip { faces, value: true }],
    }
}

/// What takes an answer back, sent after it: the decision cleared, and a person the answer made
/// removed; a skip taken back. An answer about faces that were `skipped` ended their skip (the
/// journal's rule), so taking it back skips them again.
#[uniffi::export]
pub fn undo_changes(answer: Answer, skipped: bool) -> Vec<Change> {
    let again = skipped && !matches!(answer, Answer::Skip { .. });
    let faces = answer_faces(&answer).to_vec();
    let mut out = taken_back(answer);
    if again {
        out.push(Change::FaceSkip { faces, value: true });
    }
    out
}

fn taken_back(answer: Answer) -> Vec<Change> {
    match answer {
        Answer::Yes { person_id, faces } | Answer::No { person_id, faces } => {
            vec![Change::FaceClear { person_id, faces }]
        }
        Answer::NotFace { faces } => vec![Change::FaceIgnore {
            faces,
            value: false,
        }],
        Answer::Name {
            person_id,
            created,
            faces,
            ..
        } => {
            let mut out = vec![Change::FaceClear {
                person_id: person_id.clone(),
                faces,
            }];
            if created {
                out.push(Change::PersonDelete { person_id });
            }
            out
        }
        Answer::Skip { faces } => vec![Change::FaceSkip {
            faces,
            value: false,
        }],
    }
}

/// What takes the last answer of this visit back. Empty when nothing was answered here. Whether
/// the faces are skipped again is read from the list the question was answered in, so that the
/// platform does not have to know the rule. Call this before `undone`, which drops that answer.
#[uniffi::export]
pub fn undo_of_last(review: Review) -> Vec<Change> {
    match review.done.last() {
        None => Vec::new(),
        Some(last) => undo_changes(
            last.answer.clone(),
            list_in(&last.question) == QuestionList::Skipped,
        ),
    }
}

/// A decision that matches no face any more, let go of: the face is then neither this person nor
/// not.
#[uniffi::export]
pub fn forget_changes(person_id: String, face: Face) -> Vec<Change> {
    vec![Change::FaceClear {
        person_id,
        faces: vec![face],
    }]
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::faces::{FaceBox, SuggestedFace, UnmatchedDecision};

    fn boxed(n: u16) -> FaceBox {
        FaceBox {
            x: n,
            y: n,
            w: 100,
            h: 100,
        }
    }

    /// The face of photo `a{n}`.
    fn at(n: u16) -> Face {
        Face {
            asset: format!("a{n}"),
            face_box: boxed(n),
        }
    }

    fn groups_of(groups: &[&[u16]], prefix: &str) -> Vec<FaceGroup> {
        groups
            .iter()
            .enumerate()
            .map(|(i, members)| FaceGroup {
                group_id: format!("{prefix}{i}"),
                faces: members.iter().map(|n| at(*n)).collect(),
                size: members.len() as u64,
            })
            .collect()
    }

    fn counts(suggestions: u64, groups: u64, few: u64) -> FaceCounts {
        FaceCounts {
            people: 1,
            suggestions,
            groups,
            few,
            skipped: 0,
            unmatched: 0,
        }
    }

    /// Mum's faces `faces`, each with the faces `alike` lists for it; groups of many photos;
    /// groups of a few.
    fn queue_of(
        faces: &[u16],
        groups: &[&[u16]],
        few: &[&[u16]],
        alike: &[(u16, &[u16])],
    ) -> FaceQueue {
        FaceQueue {
            suggestions: vec![PersonSuggestions {
                person_id: "P".into(),
                name: "Mum".into(),
                faces: faces
                    .iter()
                    .map(|n| SuggestedFace {
                        face: at(*n),
                        similarity: 0.7,
                        alike: alike
                            .iter()
                            .find(|(which, _)| which == n)
                            .map_or(Vec::new(), |(_, these)| {
                                these.iter().map(|m| at(*m)).collect()
                            }),
                    })
                    .collect(),
            }],
            groups: groups_of(groups, "g"),
            few: groups_of(few, "f"),
            skipped_suggestions: Vec::new(),
            skipped_groups: Vec::new(),
            unmatched: Vec::new(),
            counts: counts(faces.len() as u64, groups.len() as u64, few.len() as u64),
            more: false,
            current: true,
        }
    }

    fn queue(faces: &[u16]) -> FaceQueue {
        queue_of(faces, &[], &[], &[])
    }

    /// Mum's faces `skipped` and the groups `skipped_groups` asked apart.
    fn with_skipped(mut q: FaceQueue, skipped: &[u16], skipped_groups: &[&[u16]]) -> FaceQueue {
        q.skipped_suggestions = if skipped.is_empty() {
            Vec::new()
        } else {
            vec![PersonSuggestions {
                person_id: "P".into(),
                name: "Mum".into(),
                faces: skipped
                    .iter()
                    .map(|n| SuggestedFace {
                        face: at(*n),
                        similarity: 0.6,
                        alike: Vec::new(),
                    })
                    .collect(),
            }]
        };
        q.skipped_groups = groups_of(skipped_groups, "g");
        q
    }

    fn list_of(q: &FaceQueue, tab: ReviewTab, review: &Review) -> Vec<Question> {
        questions_of(Some(q.clone()), tab, review.clone())
    }

    fn suggestions_of(q: &FaceQueue, review: &Review) -> Vec<Question> {
        list_of(q, ReviewTab::Suggestions, review)
    }

    /// The photo a suggestion asks about, or the photos of a group.
    fn asset_of(one: Option<&Question>) -> Option<String> {
        one.map(|one| match one {
            Question::Suggestion { face, .. } => face.asset.clone(),
            Question::Group { faces, .. } => faces
                .iter()
                .map(|face| face.asset.clone())
                .collect::<Vec<_>>()
                .join(","),
        })
    }

    fn assets(list: &[Question]) -> Vec<String> {
        list.iter()
            .map(|one| asset_of(Some(one)).unwrap())
            .collect()
    }

    fn alike_of(one: Option<&Question>) -> Option<Vec<String>> {
        match one {
            Some(Question::Suggestion { alike, .. }) => {
                Some(alike.iter().map(|face| face.asset.clone()).collect())
            }
            _ => None,
        }
    }

    /// The question the tab shows, by the photos it asks about.
    fn shown(q: &FaceQueue, tab: ReviewTab, review: &Review) -> Option<String> {
        let list = list_of(q, tab, review);
        let one = question_shown(review.clone(), list, tab);
        asset_of(one.as_ref())
    }

    #[test]
    fn the_next_question_is_shown_after_an_answer_and_a_reread_does_not_bring_the_answered_one_back()
     {
        let mut review = start_review();
        let q = queue(&[1, 2, 3]);
        let list = suggestions_of(&q, &review);
        let first = list[0].clone();
        let faces = question_faces(first.clone());
        review = answered(
            review,
            list,
            first,
            Answer::Yes {
                person_id: "P".into(),
                faces,
            },
        );
        let reread = suggestions_of(&q, &review);
        assert_eq!(assets(&reread), ["a2", "a3"]);
        assert_eq!(
            shown(&q, ReviewTab::Suggestions, &review).as_deref(),
            Some("a2")
        );
    }

    #[test]
    fn after_the_last_question_it_goes_back_to_the_first_still_open() {
        let mut review = start_review();
        let q = queue(&[1, 2, 3]);
        let list = suggestions_of(&q, &review);
        review = moved(review, list.clone(), ReviewTab::Suggestions, true);
        review = moved(review, list.clone(), ReviewTab::Suggestions, true);
        let third = list[2].clone();
        let faces = question_faces(third.clone());
        review = answered(review, list, third, Answer::Skip { faces });
        assert_eq!(
            shown(&q, ReviewTab::Suggestions, &review).as_deref(),
            Some("a1")
        );
    }

    #[test]
    fn undo_opens_the_last_question_again_and_shows_it_in_its_own_list() {
        let mut review = start_review();
        let q = queue(&[1, 2]);
        let list = suggestions_of(&q, &review);
        let first = list[0].clone();
        let faces = question_faces(first.clone());
        review = answered(
            review,
            list,
            first,
            Answer::No {
                person_id: "P".into(),
                faces,
            },
        );
        review.tab = Some(ReviewTab::Groups);
        assert_eq!(
            undo_of_last(review.clone()),
            vec![Change::FaceClear {
                person_id: "P".into(),
                faces: vec![at(1)]
            }]
        );
        review = undone(review);
        assert_eq!(review.tab, Some(ReviewTab::Suggestions));
        assert!(review.done.is_empty());
        assert_eq!(
            shown(&q, ReviewTab::Suggestions, &review).as_deref(),
            Some("a1")
        );
    }

    #[test]
    fn the_question_shown_keeps_its_place_when_a_reread_puts_others_before_it() {
        let mut review = start_review();
        let two = queue(&[2, 3]);
        let list = suggestions_of(&two, &review);
        let first = question_shown(review.clone(), list, ReviewTab::Suggestions).unwrap();
        review = pinned(review, first);
        assert_eq!(
            shown(&queue(&[1, 2, 3]), ReviewTab::Suggestions, &review).as_deref(),
            Some("a2")
        );
    }

    #[test]
    fn a_named_group_and_the_faces_it_named_are_hidden_and_its_unticked_faces_asked_again_elsewhere()
     {
        let mut review = start_review();
        let q = queue_of(&[], &[&[1, 2, 3]], &[], &[]);
        let list = list_of(&q, ReviewTab::Groups, &review);
        let group = list[0].clone();
        let named = question_faces(group.clone())[..2].to_vec();
        review = answered(
            review,
            list,
            group,
            Answer::Name {
                person_id: "N".into(),
                name: "Ann".into(),
                created: true,
                faces: named,
            },
        );
        assert!(list_of(&q, ReviewTab::Groups, &review).is_empty());
        // The unticked face, proposed again in another group, is asked; the named ones are not.
        let again = queue_of(&[], &[&[], &[2, 3]], &[], &[]);
        assert_eq!(assets(&list_of(&again, ReviewTab::Groups, &review)), ["a3"]);
    }

    #[test]
    fn a_suggestion_carries_its_near_identical_faces_and_answering_with_some_leaves_the_others_open()
     {
        let mut review = start_review();
        let q = queue_of(&[1, 5], &[], &[], &[(1, &[2, 3, 4])]);
        let list = suggestions_of(&q, &review);
        assert_eq!(
            alike_of(list.first()),
            Some(vec!["a2".into(), "a3".into(), "a4".into()])
        );
        // Yes to the face and two of those alike; the third was unticked.
        let first = list[0].clone();
        review = answered(
            review,
            list,
            first,
            Answer::Yes {
                person_id: "P".into(),
                faces: vec![at(1), at(2), at(3)],
            },
        );
        // Read again before the server proposes again, it asks about the one left out on its own.
        assert_eq!(
            assets(&suggestions_of(&queue(&[4, 5]), &review)),
            ["a4", "a5"]
        );
        // Listed alike another face, those answered are not shown again.
        let other = queue_of(&[5], &[], &[], &[(5, &[2, 4])]);
        assert_eq!(
            alike_of(suggestions_of(&other, &review).first()),
            Some(vec!["a4".into()])
        );
        // Undo takes the whole answer back.
        review = undone(review);
        assert!(review.hidden.is_empty());
        let back = suggestions_of(&q, &review);
        let one = question_shown(review.clone(), back, ReviewTab::Suggestions);
        assert_eq!(
            alike_of(one.as_ref()),
            Some(vec!["a2".into(), "a3".into(), "a4".into()])
        );
    }

    #[test]
    fn the_question_on_screen_does_not_change_when_the_queue_is_read_again_until_it_is_answered_or_moved_from()
     {
        let mut review = start_review();
        let q = queue_of(&[1, 2], &[], &[], &[(1, &[3])]);
        let first = suggestions_of(&q, &review);
        let one = question_shown(review.clone(), first.clone(), ReviewTab::Suggestions).unwrap();
        review = pinned(review, one);
        // Read again: no longer listed, or listed after another with other faces alike.
        for reread in [queue(&[2, 6]), queue_of(&[2, 1], &[], &[], &[(1, &[4, 5])])] {
            let list = suggestions_of(&reread, &review);
            let one = question_shown(review.clone(), list, ReviewTab::Suggestions);
            assert_eq!(asset_of(one.as_ref()).as_deref(), Some("a1"));
            assert_eq!(alike_of(one.as_ref()), Some(vec!["a3".into()]));
        }
        // Moved from: from a question no longer listed, to the first listed.
        let gone = suggestions_of(&queue(&[2, 6]), &review);
        let onward = moved(review.clone(), gone.clone(), ReviewTab::Suggestions, true);
        let one = question_shown(onward.clone(), gone.clone(), ReviewTab::Suggestions);
        assert_eq!(asset_of(one.as_ref()).as_deref(), Some("a2"));
        // Answered: the first question still open is shown.
        review = answered(
            review,
            gone.clone(),
            first[0].clone(),
            Answer::No {
                person_id: "P".into(),
                faces: vec![at(1), at(3)],
            },
        );
        let one = question_shown(review.clone(), gone, ReviewTab::Suggestions);
        assert_eq!(asset_of(one.as_ref()).as_deref(), Some("a2"));
    }

    #[test]
    fn a_group_is_not_held_on_screen_once_every_face_of_it_was_answered_in_another_list() {
        let mut review = start_review();
        let q = queue_of(&[2], &[&[1, 2], &[3, 4]], &[], &[]);
        let groups = list_of(&q, ReviewTab::Groups, &review);
        review = pinned(review, groups[0].clone());
        // Face a2 is asked about as "Is this Mum?" too, and a1 was answered with it as a face alike.
        let asked = suggestions_of(&q, &review);
        let one = asked[0].clone();
        review = answered(
            review,
            asked,
            one,
            Answer::Yes {
                person_id: "P".into(),
                faces: vec![at(2), at(1)],
            },
        );
        assert_eq!(
            shown(&q, ReviewTab::Groups, &review).as_deref(),
            Some("a3,a4")
        );
    }

    #[test]
    fn the_groups_of_a_few_photos_are_a_list_apart_with_its_own_place_and_undo_goes_back_to_it() {
        let mut review = start_review();
        let q = queue_of(&[1], &[&[2, 3, 4, 5, 6]], &[&[7, 8], &[9, 10]], &[]);
        assert_eq!(
            assets(&list_of(&q, ReviewTab::Groups, &review)),
            ["a2,a3,a4,a5,a6"]
        );
        let few = list_of(&q, ReviewTab::Few, &review);
        assert_eq!(assets(&few), ["a7,a8", "a9,a10"]);
        review = moved(review, few.clone(), ReviewTab::Few, true);
        assert_eq!(
            shown(&q, ReviewTab::Few, &review).as_deref(),
            Some("a9,a10")
        );
        assert_eq!(
            shown(&q, ReviewTab::Groups, &review).as_deref(),
            Some("a2,a3,a4,a5,a6")
        );
        let second = few[1].clone();
        review = answered(
            review,
            few,
            second,
            Answer::NotFace {
                faces: vec![at(9), at(10)],
            },
        );
        review.tab = Some(ReviewTab::Suggestions);
        review = undone(review);
        assert_eq!(review.tab, Some(ReviewTab::Few));
        assert_eq!(
            shown(&q, ReviewTab::Few, &review).as_deref(),
            Some("a9,a10")
        );
    }

    #[test]
    fn skipped_questions_are_a_list_of_their_own_and_a_skip_hides_a_question_only_where_it_was_skipped()
     {
        let mut review = start_review();
        let list = suggestions_of(&queue(&[1, 2]), &review);
        let first = list[0].clone();
        let faces = question_faces(first.clone());
        review = answered(review, list, first, Answer::Skip { faces });
        // The server has the skip: it lists the face among the skipped, with a group of skipped faces.
        let reread = with_skipped(queue(&[2]), &[1], &[&[7, 8]]);
        assert_eq!(
            assets(&list_of(&reread, ReviewTab::Suggestions, &review)),
            ["a2"]
        );
        assert_eq!(
            assets(&list_of(&reread, ReviewTab::Skipped, &review)),
            ["a1", "a7,a8"]
        );
        // Answered there, a face is gone from every list.
        let skipped = list_of(&reread, ReviewTab::Skipped, &review);
        let one = skipped[0].clone();
        review = answered(
            review,
            skipped,
            one,
            Answer::Yes {
                person_id: "P".into(),
                faces: vec![at(1)],
            },
        );
        let both = with_skipped(queue(&[1, 2]), &[1], &[]);
        assert_eq!(
            assets(&list_of(&both, ReviewTab::Suggestions, &review)),
            ["a2"]
        );
        assert_eq!(
            assets(&list_of(&reread, ReviewTab::Skipped, &review)),
            ["a7,a8"]
        );
    }

    #[test]
    fn a_skip_taken_back_is_asked_where_it_was_skipped_and_not_among_the_skipped_still_listed() {
        let mut review = start_review();
        let list = suggestions_of(&queue(&[1, 2]), &review);
        let first = list[0].clone();
        let faces = question_faces(first.clone());
        review = answered(review, list, first, Answer::Skip { faces });
        assert_eq!(
            undo_of_last(review.clone()),
            vec![Change::FaceSkip {
                faces: vec![at(1)],
                value: false
            }]
        );
        review = undone(review);
        // A reread made before the server had the undo still lists the face among the skipped.
        let reread = with_skipped(queue(&[2]), &[1], &[]);
        assert_eq!(
            assets(&list_of(&reread, ReviewTab::Suggestions, &review)),
            ["a1", "a2"]
        );
        assert!(list_of(&reread, ReviewTab::Skipped, &review).is_empty());
        // Skipped again, it is among the skipped once more.
        let again = list_of(&reread, ReviewTab::Suggestions, &review);
        let one = again[0].clone();
        review = answered(review, again, one, Answer::Skip { faces: vec![at(1)] });
        assert_eq!(
            assets(&list_of(&reread, ReviewTab::Skipped, &review)),
            ["a1"]
        );
    }

    #[test]
    fn a_skipped_question_answered_and_then_taken_back_twice_is_asked_in_its_first_list_only() {
        let mut review = start_review();
        let list = suggestions_of(&queue(&[1, 2]), &review);
        let first = list[0].clone();
        review = answered(review, list, first, Answer::Skip { faces: vec![at(1)] });
        let reread = with_skipped(queue(&[2]), &[1], &[]);
        let skipped = list_of(&reread, ReviewTab::Skipped, &review);
        let one = skipped[0].clone();
        review = answered(
            review,
            skipped,
            one,
            Answer::Yes {
                person_id: "P".into(),
                faces: vec![at(1)],
            },
        );
        // The answer was given among the skipped, so taking it back skips the face again.
        assert_eq!(
            undo_of_last(review.clone()),
            vec![
                Change::FaceClear {
                    person_id: "P".into(),
                    faces: vec![at(1)]
                },
                Change::FaceSkip {
                    faces: vec![at(1)],
                    value: true
                }
            ]
        );
        review = undone(review);
        review = undone(review);
        // The server has both undos: the face is asked in the list of questions again.
        let now = queue(&[1, 2]);
        assert_eq!(
            assets(&list_of(&now, ReviewTab::Suggestions, &review)),
            ["a1", "a2"]
        );
        assert!(list_of(&now, ReviewTab::Skipped, &review).is_empty());
    }

    #[test]
    fn a_skipped_question_is_passed_on_from_after_the_last_to_the_first_recording_nothing() {
        let q = with_skipped(queue(&[]), &[1, 2], &[&[7, 8]]);
        let mut review = start_review();
        review.tab = Some(ReviewTab::Skipped);
        let list = list_of(&q, ReviewTab::Skipped, &review);
        assert_eq!(assets(&list), ["a1", "a2", "a7,a8"]);
        assert_eq!(
            shown(&q, ReviewTab::Skipped, &review).as_deref(),
            Some("a1")
        );
        review = passed(review, list.clone(), ReviewTab::Skipped);
        review = passed(review, list.clone(), ReviewTab::Skipped);
        assert_eq!(
            shown(&q, ReviewTab::Skipped, &review).as_deref(),
            Some("a7,a8")
        );
        review = passed(review, list, ReviewTab::Skipped);
        assert_eq!(
            shown(&q, ReviewTab::Skipped, &review).as_deref(),
            Some("a1")
        );
        assert!(review.done.is_empty());
    }

    #[test]
    fn the_place_stays_where_it_is_when_a_reread_lists_no_question_of_the_list_at_all() {
        let mut review = start_review();
        let q = queue(&[1, 2]);
        let list = suggestions_of(&q, &review);
        review = pinned(review, list[0].clone());
        // The server now lists nothing of this list, and the question held is still open here.
        let gone = Vec::new();
        let after = passed(review.clone(), gone.clone(), ReviewTab::Suggestions);
        assert_eq!(after, review, "nothing to pass on to");
        let onward = moved(review.clone(), gone, ReviewTab::Suggestions, true);
        assert_eq!(onward, review);
    }

    #[test]
    fn a_tab_counts_the_questions_the_server_holds_less_those_answered_here() {
        let mut review = start_review();
        // The server cut its list: 5 suggestions in all, 2 listed.
        let mut q = queue(&[1, 2]);
        q.counts.suggestions = 5;
        q.more = true;
        let state = counts(5, 0, 0);
        assert_eq!(
            count_of(
                Some(q.clone()),
                ReviewTab::Suggestions,
                review.clone(),
                state
            ),
            5
        );
        let list = suggestions_of(&q, &review);
        let first = list[0].clone();
        let faces = question_faces(first.clone());
        review = answered(
            review,
            list,
            first,
            Answer::Yes {
                person_id: "P".into(),
                faces,
            },
        );
        assert_eq!(
            count_of(
                Some(q.clone()),
                ReviewTab::Suggestions,
                review.clone(),
                state
            ),
            4
        );
        // Before the queue is read, the library's own count.
        assert_eq!(
            count_of(None, ReviewTab::Suggestions, review.clone(), state),
            5
        );
        // An empty list reads 0, and a count cannot go below it.
        let empty = queue(&[]);
        assert_eq!(
            count_of(Some(empty), ReviewTab::Suggestions, review, counts(0, 0, 0)),
            0
        );
    }

    #[test]
    fn the_first_list_with_questions_is_the_one_shown_and_the_skipped_are_never_the_first() {
        let review = start_review();
        let q = with_skipped(queue_of(&[], &[], &[&[7, 8]], &[]), &[1], &[]);
        assert_eq!(tab_shown(Some(q.clone()), review.clone()), ReviewTab::Few);
        let nothing = with_skipped(queue(&[]), &[1], &[]);
        assert_eq!(
            tab_shown(Some(nothing.clone()), review.clone()),
            ReviewTab::Suggestions,
            "the skipped are never the first shown"
        );
        let mut unmatched = queue(&[]);
        unmatched.unmatched = vec![UnmatchedDecision {
            person_id: "P".into(),
            verdict: "assign".into(),
            face: at(1),
        }];
        assert_eq!(
            tab_shown(Some(unmatched.clone()), review.clone()),
            ReviewTab::Unmatched
        );
        let mut chosen = review.clone();
        chosen.tab = Some(ReviewTab::Groups);
        assert_eq!(tab_shown(Some(q), chosen), ReviewTab::Groups);
        assert_eq!(tab_shown(None, review), ReviewTab::Suggestions);
    }

    #[test]
    fn the_first_other_tab_with_questions_is_offered_in_the_order_the_tabs_are_shown() {
        let review = start_review();
        let q = with_skipped(
            queue_of(&[], &[&[1, 2, 3, 4, 5]], &[&[7, 8]], &[]),
            &[9],
            &[],
        );
        let state = FaceCounts {
            people: 1,
            suggestions: 0,
            groups: 1,
            few: 1,
            skipped: 1,
            unmatched: 0,
        };
        let mut with_counts = q.clone();
        with_counts.counts = state;
        assert_eq!(
            elsewhere_of(
                Some(with_counts.clone()),
                review.clone(),
                state,
                ReviewTab::Suggestions
            ),
            Some(QuestionsElsewhere {
                tab: ReviewTab::Groups,
                count: 1
            })
        );
        assert_eq!(
            elsewhere_of(
                Some(with_counts.clone()),
                review.clone(),
                state,
                ReviewTab::Groups
            ),
            Some(QuestionsElsewhere {
                tab: ReviewTab::Few,
                count: 1
            })
        );
        // Nothing anywhere else: nothing is offered.
        let mut alone = queue(&[1]);
        alone.counts = counts(1, 0, 0);
        assert_eq!(
            elsewhere_of(Some(alone), review, counts(1, 0, 0), ReviewTab::Suggestions),
            None
        );
    }

    #[test]
    fn an_unmatched_decision_is_let_go_of_here_and_not_asked_again() {
        let mut review = start_review();
        let mut q = queue(&[]);
        q.unmatched = vec![
            UnmatchedDecision {
                person_id: "P".into(),
                verdict: "assign".into(),
                face: at(1),
            },
            UnmatchedDecision {
                person_id: "P".into(),
                verdict: "reject".into(),
                face: at(2),
            },
        ];
        q.counts.unmatched = 2;
        let list = unmatched_of(Some(q.clone()), review.clone());
        assert_eq!(list.len(), 2);
        assert_eq!(list[0].key, "u:P:a1:1,1,100,100");
        assert_eq!(list[0].verdict, "assign");
        assert_eq!(
            forget_changes("P".into(), list[0].face.clone()),
            vec![Change::FaceClear {
                person_id: "P".into(),
                faces: vec![at(1)]
            }]
        );
        review = dismissed(review, list[0].key.clone());
        let left = unmatched_of(Some(q.clone()), review.clone());
        assert_eq!(left.len(), 1);
        assert_eq!(left[0].face.asset, "a2");
        assert_eq!(
            count_of(
                Some(q.clone()),
                ReviewTab::Unmatched,
                review.clone(),
                counts(0, 0, 0)
            ),
            1
        );
        assert!(questions_of(Some(q), ReviewTab::Unmatched, review.clone()).is_empty());
        assert_eq!(
            question_shown(review, Vec::new(), ReviewTab::Unmatched),
            None
        );
    }

    #[test]
    fn a_question_knows_its_list_its_key_and_the_faces_it_is_about() {
        let review = start_review();
        let q = queue_of(&[1], &[&[2, 3]], &[], &[(1, &[4])]);
        let one = suggestions_of(&q, &review)[0].clone();
        assert_eq!(question_list(one.clone()), QuestionList::Suggestions);
        assert_eq!(question_key(one.clone()), "suggestions|f:a1:1,1,100,100");
        assert_eq!(question_faces(one), vec![at(1), at(4)]);
        let group = list_of(&q, ReviewTab::Groups, &review)[0].clone();
        assert_eq!(question_list(group.clone()), QuestionList::Groups);
        assert_eq!(question_key(group.clone()), "groups|g:g0");
        assert_eq!(question_faces(group), vec![at(2), at(3)]);
        assert_eq!(list_of_tab(ReviewTab::Unmatched), None);
        assert_eq!(list_of_tab(ReviewTab::Skipped), Some(QuestionList::Skipped));
        assert_eq!(tab_of_list(QuestionList::Few), ReviewTab::Few);
    }

    #[test]
    fn the_place_of_a_question_is_none_once_a_reread_no_longer_lists_it() {
        let review = start_review();
        let list = suggestions_of(&queue(&[1, 2, 3]), &review);
        assert_eq!(place_of(list.clone(), list[1].clone()), Some(1));
        let gone = suggestions_of(&queue(&[2, 3]), &review);
        assert_eq!(place_of(gone, list[0].clone()), None);
    }

    mod what_the_review_is_doing {
        use super::*;

        const IDLE: (FaceProgress, Option<bool>, bool, u64, u64) = (
            FaceProgress {
                done: 917,
                total: 917,
                running: false,
            },
            Some(true),
            false,
            100,
            200,
        );

        #[test]
        fn faces_are_being_found_with_how_far_it_has_got() {
            let (_, current, sending, sent, read) = IDLE;
            assert_eq!(
                status_of(
                    FaceProgress {
                        done: 412,
                        total: 917,
                        running: true
                    },
                    current,
                    sending,
                    sent,
                    read
                ),
                ReviewStatus::Finding {
                    done: 412,
                    total: 917
                }
            );
        }

        #[test]
        fn the_questions_are_updating_while_answers_are_on_their_way_or_not_all_taken_in_yet() {
            let (progress, current, _, sent, read) = IDLE;
            assert_eq!(
                status_of(progress, current, true, sent, read),
                ReviewStatus::Updating
            );
            assert_eq!(
                status_of(progress, current, false, 300, read),
                ReviewStatus::Updating,
                "answered after the queue was last read"
            );
            assert_eq!(
                status_of(progress, Some(false), false, sent, read),
                ReviewStatus::Updating
            );
            assert_eq!(
                status_of(progress, None, false, sent, read),
                ReviewStatus::Updating,
                "an answer that does not say whether it is current"
            );
        }

        #[test]
        fn it_is_finished_when_nothing_runs_saying_how_many_photos_were_checked_once_finding_ended()
        {
            let (progress, current, sending, sent, read) = IDLE;
            assert_eq!(
                status_of(progress, current, sending, sent, read),
                ReviewStatus::Finished { checked: Some(917) }
            );
            assert_eq!(
                status_of(
                    FaceProgress {
                        done: 0,
                        total: 0,
                        running: false
                    },
                    current,
                    sending,
                    sent,
                    read
                ),
                ReviewStatus::Finished { checked: None }
            );
            assert_eq!(
                status_of(
                    FaceProgress {
                        done: 900,
                        total: 917,
                        running: false
                    },
                    current,
                    sending,
                    sent,
                    read
                ),
                ReviewStatus::Finished { checked: None }
            );
        }
    }

    mod what_an_answer_records {
        use super::*;

        fn face() -> Face {
            Face {
                asset: "A1".into(),
                face_box: FaceBox {
                    x: 100,
                    y: 200,
                    w: 300,
                    h: 400,
                },
            }
        }

        #[test]
        fn a_new_person_is_made_before_the_groups_faces_are_given_to_them() {
            let changes = answer_changes(Answer::Name {
                person_id: "P".into(),
                name: "Mum".into(),
                created: true,
                faces: vec![face(), face()],
            });
            assert_eq!(
                changes,
                vec![
                    Change::PersonCreate {
                        person_id: "P".into(),
                        name: "Mum".into()
                    },
                    Change::FaceAssign {
                        person_id: "P".into(),
                        faces: vec![face(), face()]
                    }
                ]
            );
        }

        #[test]
        fn a_person_who_exists_is_given_faces_without_one_being_made() {
            assert_eq!(
                answer_changes(Answer::Name {
                    person_id: "P".into(),
                    name: "Mum".into(),
                    created: false,
                    faces: vec![face()]
                }),
                vec![Change::FaceAssign {
                    person_id: "P".into(),
                    faces: vec![face()]
                }]
            );
        }

        #[test]
        fn yes_assigns_no_rejects_not_a_face_ignores_and_a_skip_is_recorded() {
            let faces = vec![face()];
            assert_eq!(
                answer_changes(Answer::Yes {
                    person_id: "P".into(),
                    faces: faces.clone()
                }),
                vec![Change::FaceAssign {
                    person_id: "P".into(),
                    faces: faces.clone()
                }]
            );
            assert_eq!(
                answer_changes(Answer::No {
                    person_id: "P".into(),
                    faces: faces.clone()
                }),
                vec![Change::FaceReject {
                    person_id: "P".into(),
                    faces: faces.clone()
                }]
            );
            assert_eq!(
                answer_changes(Answer::NotFace {
                    faces: faces.clone()
                }),
                vec![Change::FaceIgnore {
                    faces: faces.clone(),
                    value: true
                }]
            );
            assert_eq!(
                answer_changes(Answer::Skip {
                    faces: faces.clone()
                }),
                vec![Change::FaceSkip { faces, value: true }]
            );
        }

        #[test]
        fn an_answer_is_taken_back_by_clearing_unignoring_unskipping_or_removing_the_person_it_made()
         {
            let faces = vec![face()];
            let clear = vec![Change::FaceClear {
                person_id: "P".into(),
                faces: faces.clone(),
            }];
            assert_eq!(
                undo_changes(
                    Answer::Yes {
                        person_id: "P".into(),
                        faces: faces.clone()
                    },
                    false
                ),
                clear
            );
            assert_eq!(
                undo_changes(
                    Answer::No {
                        person_id: "P".into(),
                        faces: faces.clone()
                    },
                    false
                ),
                clear
            );
            assert_eq!(
                undo_changes(
                    Answer::NotFace {
                        faces: faces.clone()
                    },
                    false
                ),
                vec![Change::FaceIgnore {
                    faces: faces.clone(),
                    value: false
                }]
            );
            assert_eq!(
                undo_changes(
                    Answer::Name {
                        person_id: "P".into(),
                        name: "Mum".into(),
                        created: true,
                        faces: faces.clone()
                    },
                    false
                ),
                vec![
                    Change::FaceClear {
                        person_id: "P".into(),
                        faces: faces.clone()
                    },
                    Change::PersonDelete {
                        person_id: "P".into()
                    }
                ]
            );
            assert_eq!(
                undo_changes(
                    Answer::Skip {
                        faces: faces.clone()
                    },
                    false
                ),
                vec![Change::FaceSkip {
                    faces,
                    value: false
                }]
            );
        }

        #[test]
        fn an_answer_given_to_a_skipped_question_ended_its_skip_so_taking_it_back_skips_it_again() {
            let faces = vec![face()];
            assert_eq!(
                undo_changes(
                    Answer::Yes {
                        person_id: "P".into(),
                        faces: faces.clone()
                    },
                    true
                ),
                vec![
                    Change::FaceClear {
                        person_id: "P".into(),
                        faces: faces.clone()
                    },
                    Change::FaceSkip {
                        faces: faces.clone(),
                        value: true
                    }
                ]
            );
            assert_eq!(
                undo_changes(
                    Answer::Skip {
                        faces: faces.clone()
                    },
                    true
                ),
                vec![Change::FaceSkip {
                    faces: faces.clone(),
                    value: false
                }],
                "a skip taken back is not skipped again"
            );
            assert_eq!(
                undo_changes(
                    Answer::NotFace {
                        faces: faces.clone()
                    },
                    true
                ),
                vec![
                    Change::FaceIgnore {
                        faces: faces.clone(),
                        value: false
                    },
                    Change::FaceSkip { faces, value: true }
                ]
            );
            assert_eq!(undo_of_last(start_review()), Vec::new());
        }
    }
}
