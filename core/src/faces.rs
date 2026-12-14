//! Faces and people (the app contract, the face routes): whether a library finds faces and how
//! far it has got, its named people, the questions to ask next, the faces of one asset, and the
//! addresses of each. The platform asks the server; this builds the addresses and reads the
//! answers. What a person then answers is in `review.rs`.

use crate::CoreError;
use crate::library::{encode, query, read, slug_text};

/// Where a face is in its photo: a rectangle from the top left corner, in whole units of 1/10000
/// of the picture's width and height as shown upright, as the journal writes it. A box the server
/// sends always has some width and height and lies inside the picture; one made here is checked
/// when it becomes an operation (`change_body`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Record)]
pub struct FaceBox {
    pub x: u16,
    pub y: u16,
    pub w: u16,
    pub h: u16,
}

/// One face: its photo and where it is in it. A face is named this way, never by a model's
/// identifier, so that a decision outlives the model that found the face.
#[derive(Debug, Clone, PartialEq, Eq, Hash, uniffi::Record)]
pub struct Face {
    pub asset: String,
    pub face_box: FaceBox,
}

pub(crate) fn key_of(face: &Face) -> String {
    let FaceBox { x, y, w, h } = face.face_box;
    format!("{}:{x},{y},{w},{h}", face.asset)
}

/// One face of one photo as a key: the same face in two answers has the same key.
#[uniffi::export]
pub fn face_key(face: Face) -> String {
    key_of(&face)
}

/// One face model the server knows of, and whether it can be used.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FaceModelInfo {
    pub name: String,
    pub available: bool,
    /// The model may be used for personal, non-commercial ends only.
    pub personal_use_only: bool,
    /// Why it cannot be used, when it cannot.
    pub reason: Option<String>,
}

/// How far finding faces has come. `running` stays true after the last photo until the questions
/// are made from every face found.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct FaceProgress {
    pub done: u64,
    pub total: u64,
    pub running: bool,
}

/// How many people are named, and how many questions each list holds, whole (the queue cuts its
/// lists at `limit`). A face and those alike it count as one suggestion; `skipped` counts the
/// questions about skipped faces, suggestions and groups together.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, serde::Deserialize, uniffi::Record)]
pub struct FaceCounts {
    pub people: u64,
    pub suggestions: u64,
    pub groups: u64,
    pub few: u64,
    pub skipped: u64,
    pub unmatched: u64,
}

/// `GET …/faces`: whether the library finds faces, with which model, how far it has got, and what
/// waits for an answer.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FacesState {
    pub enabled: bool,
    pub model: String,
    pub models: Vec<FaceModelInfo>,
    pub progress: FaceProgress,
    pub counts: FaceCounts,
}

/// The family member a person is linked to. `relation` is what the member is to the asker's own
/// member, absent with none; `gender` is "female" or "male", absent when not said.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct PersonMember {
    pub member_id: String,
    pub name: String,
    pub has_account: bool,
    pub relation: Option<String>,
    pub gender: Option<String>,
}

/// A named person of a library. `cover` is their largest face, absent when they have none left.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct NamedPerson {
    pub person_id: String,
    pub name: String,
    /// Faces assigned to them on photos not in the trash.
    pub faces: u64,
    pub cover: Option<Face>,
    /// The family member this person is linked to, absent when none.
    pub member: Option<PersonMember>,
}

/// `GET …/people`: every named person, the most faces first.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct NamedPeople {
    pub people: Vec<NamedPerson>,
    /// The server answers false: it sends every person.
    pub more: bool,
}

/// A face suggested for a person, and the faces near-identical to it, on other photos, that one
/// answer answers with it.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SuggestedFace {
    pub face: Face,
    pub similarity: f64,
    pub alike: Vec<Face>,
}

/// One person's suggested faces, the most similar first.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct PersonSuggestions {
    pub person_id: String,
    pub name: String,
    pub faces: Vec<SuggestedFace>,
}

/// Faces of one person nobody has named. `faces` holds at most 24 of the `size` it has.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FaceGroup {
    pub group_id: String,
    pub faces: Vec<Face>,
    pub size: u64,
}

/// A decision that matches no face the model finds now: the person it was about, `verdict`
/// (`assign` or `reject`) and the face it was recorded at.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct UnmatchedDecision {
    pub person_id: String,
    pub verdict: String,
    pub face: Face,
}

/// `GET …/faces/queue`: the questions to ask next, from the latest proposal. The answer's
/// `skipped` object comes out as the two lists below: the questions about faces skipped
/// (`face.skip`), asked apart.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct FaceQueue {
    pub suggestions: Vec<PersonSuggestions>,
    /// The groups of 5 photos or more, the largest first.
    pub groups: Vec<FaceGroup>,
    /// The smaller groups, mostly strangers.
    pub few: Vec<FaceGroup>,
    pub skipped_suggestions: Vec<PersonSuggestions>,
    pub skipped_groups: Vec<FaceGroup>,
    pub unmatched: Vec<UnmatchedDecision>,
    /// Of the whole lists, as in `GET …/faces`.
    pub counts: FaceCounts,
    /// A list was cut at `limit`.
    pub more: bool,
    /// False while the server has not yet made its questions again from every answer recorded:
    /// what an answer implies shows once it is true. Read again until it is.
    pub current: bool,
}

/// How a face of an asset stands.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FaceState {
    /// A person said who it is.
    Assigned,
    /// The latest proposal asks whether it is this person.
    Suggested,
    /// Nobody knows yet. A state a later server adds reads as this one.
    Unknown,
}

/// One face of an asset, as its detail shows it. A face nobody decided about that is too small or
/// too uncertain to ask about is not listed at all.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AssetFace {
    pub face_box: FaceBox,
    pub person_id: Option<String>,
    pub name: Option<String>,
    pub state: FaceState,
}

/// The faces of a photo a person may see: a reader sees the named ones, and who may change the
/// library sees the questions too.
#[uniffi::export]
pub fn shown_faces(faces: Vec<AssetFace>, writer: bool) -> Vec<AssetFace> {
    faces
        .into_iter()
        .filter(|one| match one.state {
            FaceState::Assigned => true,
            FaceState::Suggested | FaceState::Unknown => writer,
        })
        .collect()
}

#[derive(serde::Deserialize)]
struct RawFace {
    asset: String,
    #[serde(rename = "box")]
    face_box: [u16; 4],
}

#[derive(serde::Deserialize)]
struct RawModel {
    name: String,
    #[serde(default)]
    available: bool,
    #[serde(default)]
    personal_use_only: bool,
    reason: Option<String>,
}

#[derive(serde::Deserialize)]
struct RawProgress {
    done: u64,
    total: u64,
    #[serde(default)]
    running: bool,
}

#[derive(serde::Deserialize)]
struct RawState {
    #[serde(default)]
    enabled: bool,
    model: String,
    #[serde(default)]
    models: Vec<RawModel>,
    progress: RawProgress,
    counts: FaceCounts,
}

#[derive(serde::Deserialize)]
struct RawMember {
    member_id: String,
    name: String,
    #[serde(default)]
    has_account: bool,
    relation: Option<String>,
    gender: Option<String>,
}

#[derive(serde::Deserialize)]
struct RawPerson {
    person_id: String,
    name: String,
    faces: u64,
    cover: Option<RawFace>,
    member: Option<RawMember>,
}

#[derive(serde::Deserialize)]
struct RawPeople {
    #[serde(default)]
    people: Vec<RawPerson>,
    #[serde(default)]
    more: bool,
}

#[derive(serde::Deserialize)]
struct RawSuggestedFace {
    asset: String,
    #[serde(rename = "box")]
    face_box: [u16; 4],
    #[serde(default)]
    similarity: f64,
    #[serde(default)]
    alike: Vec<RawFace>,
}

#[derive(serde::Deserialize)]
struct RawSuggestions {
    person_id: String,
    name: String,
    #[serde(default)]
    faces: Vec<RawSuggestedFace>,
}

#[derive(serde::Deserialize)]
struct RawGroup {
    group_id: String,
    #[serde(default)]
    faces: Vec<RawFace>,
    #[serde(default)]
    size: u64,
}

#[derive(serde::Deserialize, Default)]
struct RawSkipped {
    #[serde(default)]
    suggestions: Vec<RawSuggestions>,
    #[serde(default)]
    groups: Vec<RawGroup>,
}

#[derive(serde::Deserialize)]
struct RawUnmatched {
    person_id: String,
    verdict: String,
    asset: String,
    #[serde(rename = "box")]
    face_box: [u16; 4],
}

#[derive(serde::Deserialize)]
struct RawQueue {
    #[serde(default)]
    suggestions: Vec<RawSuggestions>,
    #[serde(default)]
    groups: Vec<RawGroup>,
    #[serde(default)]
    few: Vec<RawGroup>,
    #[serde(default)]
    skipped: RawSkipped,
    #[serde(default)]
    unmatched: Vec<RawUnmatched>,
    counts: FaceCounts,
    #[serde(default)]
    more: bool,
    #[serde(default)]
    current: bool,
}

#[derive(serde::Deserialize)]
pub(crate) struct RawAssetFace {
    #[serde(rename = "box")]
    face_box: [u16; 4],
    person_id: Option<String>,
    name: Option<String>,
    #[serde(default)]
    state: String,
}

fn face_box([x, y, w, h]: [u16; 4]) -> FaceBox {
    FaceBox { x, y, w, h }
}

fn face(raw: RawFace) -> Face {
    Face {
        asset: raw.asset,
        face_box: face_box(raw.face_box),
    }
}

fn person_member(raw: RawMember) -> PersonMember {
    PersonMember {
        member_id: raw.member_id,
        name: raw.name,
        has_account: raw.has_account,
        relation: raw.relation,
        gender: raw.gender,
    }
}

fn group(raw: RawGroup) -> FaceGroup {
    FaceGroup {
        group_id: raw.group_id,
        faces: raw.faces.into_iter().map(face).collect(),
        size: raw.size,
    }
}

fn suggestions(raw: RawSuggestions) -> PersonSuggestions {
    PersonSuggestions {
        person_id: raw.person_id,
        name: raw.name,
        faces: raw
            .faces
            .into_iter()
            .map(|f| SuggestedFace {
                face: Face {
                    asset: f.asset,
                    face_box: face_box(f.face_box),
                },
                similarity: f.similarity,
                alike: f.alike.into_iter().map(face).collect(),
            })
            .collect(),
    }
}

pub(crate) fn asset_face(raw: RawAssetFace) -> AssetFace {
    AssetFace {
        face_box: face_box(raw.face_box),
        person_id: raw.person_id,
        name: raw.name,
        state: match raw.state.as_str() {
            "assigned" => FaceState::Assigned,
            "suggested" => FaceState::Suggested,
            _ => FaceState::Unknown,
        },
    }
}

/// "api/v1/libraries/{slug}/faces": whether this library finds faces. 404 means faces are not for
/// this account, and the app then shows nothing of them.
#[uniffi::export]
pub fn faces_path(slug: String) -> Result<String, CoreError> {
    Ok(format!("api/v1/libraries/{}/faces", slug_text(&slug)?))
}

/// "api/v1/libraries/{slug}/people": the library's named people. Not `people_path`, which is the
/// accounts an album can be shown to.
#[uniffi::export]
pub fn library_people_path(slug: String) -> Result<String, CoreError> {
    Ok(format!("api/v1/libraries/{}/people", slug_text(&slug)?))
}

/// "api/v1/libraries/{slug}/faces/queue" plus "?limit=.." when given. The server takes 1 to 500
/// and asks 50 when it is left out.
#[uniffi::export]
pub fn face_queue_path(slug: String, limit: Option<u32>) -> Result<String, CoreError> {
    let slug = slug_text(&slug)?;
    let parts: Vec<String> = limit.map(|l| format!("limit={l}")).into_iter().collect();
    Ok(format!(
        "api/v1/libraries/{slug}/faces/queue{}",
        query(&parts)
    ))
}

/// "t/{asset}/face?box=x,y,w,h&size=..": a square JPEG of one face, cut from the preview with a
/// margin. `size` is held to the 96 to 320 the server takes, as the page holds it.
#[uniffi::export]
pub fn face_crop_path(asset: String, face_box: FaceBox, size: u32) -> String {
    let FaceBox { x, y, w, h } = face_box;
    format!(
        "t/{}/face?box={x},{y},{w},{h}&size={}",
        encode(&asset),
        size.clamp(96, 320)
    )
}

/// Reads `GET …/faces`.
#[uniffi::export]
pub fn read_faces_state(json: String) -> Result<FacesState, CoreError> {
    let raw: RawState = read(&json)?;
    Ok(FacesState {
        enabled: raw.enabled,
        model: raw.model,
        models: raw
            .models
            .into_iter()
            .map(|m| FaceModelInfo {
                name: m.name,
                available: m.available,
                personal_use_only: m.personal_use_only,
                reason: m.reason,
            })
            .collect(),
        progress: FaceProgress {
            done: raw.progress.done,
            total: raw.progress.total,
            running: raw.progress.running,
        },
        counts: raw.counts,
    })
}

/// Reads `GET …/people`, the most faces first as given.
#[uniffi::export]
pub fn read_named_people(json: String) -> Result<NamedPeople, CoreError> {
    let raw: RawPeople = read(&json)?;
    Ok(NamedPeople {
        people: raw
            .people
            .into_iter()
            .map(|p| NamedPerson {
                person_id: p.person_id,
                name: p.name,
                faces: p.faces,
                cover: p.cover.map(face),
                member: p.member.map(person_member),
            })
            .collect(),
        more: raw.more,
    })
}

/// Whether to ask which face is the account's own: `people` are the named people of every library
/// the account can write to. True when there are people and none of them is linked to `me`, the
/// account's family member. With no `me`, no person can be theirs.
#[uniffi::export]
pub fn asks_who_you_are(me: Option<String>, people: Vec<NamedPerson>) -> bool {
    !people.is_empty()
        && !people.iter().any(|p| {
            p.member
                .as_ref()
                .is_some_and(|m| Some(&m.member_id) == me.as_ref())
        })
}

/// The people to offer as the account's own: those linked to no member, the most faces first (ties
/// by name), at most `limit`.
#[uniffi::export]
pub fn who_you_might_be(people: Vec<NamedPerson>, limit: u32) -> Vec<NamedPerson> {
    let mut open: Vec<NamedPerson> = people.into_iter().filter(|p| p.member.is_none()).collect();
    open.sort_by(|a, b| b.faces.cmp(&a.faces).then_with(|| a.name.cmp(&b.name)));
    open.truncate(limit as usize);
    open
}

/// Reads `GET …/faces/queue`.
#[uniffi::export]
pub fn read_face_queue(json: String) -> Result<FaceQueue, CoreError> {
    let raw: RawQueue = read(&json)?;
    Ok(FaceQueue {
        suggestions: raw.suggestions.into_iter().map(suggestions).collect(),
        groups: raw.groups.into_iter().map(group).collect(),
        few: raw.few.into_iter().map(group).collect(),
        skipped_suggestions: raw
            .skipped
            .suggestions
            .into_iter()
            .map(suggestions)
            .collect(),
        skipped_groups: raw.skipped.groups.into_iter().map(group).collect(),
        unmatched: raw
            .unmatched
            .into_iter()
            .map(|u| UnmatchedDecision {
                person_id: u.person_id,
                verdict: u.verdict,
                face: Face {
                    asset: u.asset,
                    face_box: face_box(u.face_box),
                },
            })
            .collect(),
        counts: raw.counts,
        more: raw.more,
        current: raw.current,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const ID: &str = "01JDXK3M8Q4T7W2N5R9B6C0FHZ";
    const PERSON: &str = "01JDXR00000000000000000001";

    /// The example of the contract's face state, every "…" filled in.
    const STATE: &str = r#"{"enabled":true,"model":"sface","models":[{"name":"sface","available":true},
      {"name":"edgeface","available":false,"personal_use_only":true,"reason":"the model file is not beside the program"}],
      "progress":{"done":1200,"total":5300,"running":true},
      "counts":{"people":12,"suggestions":340,"groups":27,"few":15,"skipped":4,"unmatched":0}}"#;

    #[test]
    fn the_face_state_reads_the_models_the_progress_and_the_counts_of_the_contracts_example() {
        let state = read_faces_state(STATE.into()).unwrap();
        assert!(state.enabled);
        assert_eq!(state.model, "sface");
        assert_eq!(state.models.len(), 2);
        assert!(state.models[0].available && !state.models[0].personal_use_only);
        assert_eq!(state.models[0].reason, None);
        assert!(!state.models[1].available && state.models[1].personal_use_only);
        assert_eq!(
            state.models[1].reason.as_deref(),
            Some("the model file is not beside the program")
        );
        assert_eq!(
            state.progress,
            FaceProgress {
                done: 1200,
                total: 5300,
                running: true
            }
        );
        assert_eq!(
            state.counts,
            FaceCounts {
                people: 12,
                suggestions: 340,
                groups: 27,
                few: 15,
                skipped: 4,
                unmatched: 0
            }
        );
    }

    #[test]
    fn a_library_whose_faces_are_off_reads_as_off_with_a_model_a_later_server_may_add() {
        let state = read_faces_state(
            r#"{"enabled":false,"model":"arcface","models":[{"name":"arcface","available":true,"what":1}],"progress":{"done":0,"total":0},"counts":{"people":0,"suggestions":0,"groups":0,"few":0,"skipped":0,"unmatched":0}}"#
                .into(),
        )
        .unwrap();
        assert!(!state.enabled && !state.progress.running);
        assert_eq!(state.model, "arcface");
        assert!(state.models[0].available);
    }

    #[test]
    fn the_people_read_their_faces_and_cover_and_a_person_with_no_face_left_has_none() {
        let people = read_named_people(
            format!(
                r#"{{"people":[{{"person_id":"{PERSON}","name":"Mum","faces":412,"cover":{{"asset":"{ID}","box":[1200,800,900,1100]}}}},
                   {{"person_id":"P2","name":"Nobody","faces":0}}],"more":false}}"#
            ),
        )
        .unwrap();
        assert!(!people.more);
        assert_eq!(people.people.len(), 2);
        assert_eq!(people.people[0].person_id, PERSON);
        assert_eq!(people.people[0].faces, 412);
        assert_eq!(
            people.people[0].cover,
            Some(Face {
                asset: ID.into(),
                face_box: FaceBox {
                    x: 1200,
                    y: 800,
                    w: 900,
                    h: 1100
                }
            })
        );
        assert_eq!(people.people[1].cover, None);
    }

    #[test]
    fn a_person_linked_to_a_member_reads_the_member_with_or_without_its_relation_and_gender() {
        let people = read_named_people(
            format!(
                r#"{{"people":[{{"person_id":"P1","name":"Mum","faces":3,"member":{{"member_id":"{PERSON}","name":"Ines","has_account":true,"relation":"parent","gender":"female"}}}},
                   {{"person_id":"P2","name":"Kid","faces":2,"member":{{"member_id":"{PERSON}","name":"Kit"}}}},
                   {{"person_id":"P3","name":"Dad","faces":1}}],"more":false}}"#
            ),
        )
        .unwrap();
        assert_eq!(
            people.people[0].member,
            Some(PersonMember {
                member_id: PERSON.into(),
                name: "Ines".into(),
                has_account: true,
                relation: Some("parent".into()),
                gender: Some("female".into()),
            })
        );
        assert_eq!(
            people.people[1].member,
            Some(PersonMember {
                member_id: PERSON.into(),
                name: "Kit".into(),
                has_account: false,
                relation: None,
                gender: None,
            })
        );
        assert_eq!(people.people[2].member, None);
    }

    fn named(person_id: &str, faces: u64, member: Option<&str>) -> NamedPerson {
        NamedPerson {
            person_id: person_id.into(),
            name: person_id.into(),
            faces,
            cover: None,
            member: member.map(|id| PersonMember {
                member_id: id.into(),
                name: "M".into(),
                has_account: false,
                relation: None,
                gender: None,
            }),
        }
    }

    #[test]
    fn the_account_is_asked_who_it_is_when_people_exist_and_none_of_them_is_its_member() {
        assert!(!asks_who_you_are(Some(PERSON.into()), vec![]));
        assert!(!asks_who_you_are(None, vec![]));
        let linked = vec![named("A", 1, Some(PERSON)), named("B", 1, None)];
        assert!(!asks_who_you_are(Some(PERSON.into()), linked.clone()));
        assert!(asks_who_you_are(Some(ID.into()), linked));
        assert!(asks_who_you_are(None, vec![named("B", 1, None)]));
        assert!(asks_who_you_are(None, vec![named("A", 1, Some(PERSON))]));
    }

    #[test]
    fn who_you_might_be_leaves_out_the_linked_people_orders_by_faces_and_keeps_to_the_limit() {
        let people = vec![
            named("few", 1, None),
            named("linked", 99, Some(PERSON)),
            named("many", 7, None),
            named("tie-b", 3, None),
            named("tie-a", 3, None),
        ];
        let offered: Vec<String> = who_you_might_be(people.clone(), 3)
            .into_iter()
            .map(|p| p.person_id)
            .collect();
        assert_eq!(offered, vec!["many", "tie-a", "tie-b"]);
        assert_eq!(who_you_might_be(people.clone(), 0).len(), 0);
        assert_eq!(who_you_might_be(people, 50).len(), 4);
    }

    /// The example of the contract's queue, every "…" filled in.
    fn queue_json() -> String {
        format!(
            r#"{{"suggestions":[{{"person_id":"{PERSON}","name":"Mum","faces":[
                 {{"asset":"{ID}","box":[1200,800,900,1100],"similarity":0.71,"alike":[{{"asset":"{ID}","box":[3000,800,900,1100]}}]}}]}}],
               "groups":[{{"group_id":"{ID}:1200,800,900,1100","faces":[{{"asset":"{ID}","box":[1200,800,900,1100]}}],"size":14}}],
               "few":[{{"group_id":"{ID}:5000,800,900,1100","faces":[{{"asset":"{ID}","box":[5000,800,900,1100]}}],"size":3}}],
               "skipped":{{"suggestions":[{{"person_id":"{PERSON}","name":"Mum","faces":[{{"asset":"{ID}","box":[7000,800,900,1100],"similarity":0.64,"alike":[]}}]}}],
                 "groups":[{{"group_id":"{ID}:1200,800,900,1100","faces":[{{"asset":"{ID}","box":[9000,800,900,1100]}}],"size":1}}]}},
               "unmatched":[{{"person_id":"{PERSON}","verdict":"assign","asset":"{ID}","box":[1200,800,900,1100]}}],
               "counts":{{"people":12,"suggestions":1,"groups":1,"few":1,"skipped":2,"unmatched":1}},"more":false,"current":true}}"#
        )
    }

    #[test]
    fn the_queue_reads_the_contracts_example_with_the_skipped_questions_as_two_lists_of_their_own()
    {
        let q = read_face_queue(queue_json()).unwrap();
        assert_eq!(q.suggestions.len(), 1);
        assert_eq!(q.suggestions[0].name, "Mum");
        let first = &q.suggestions[0].faces[0];
        assert_eq!(first.face.face_box.x, 1200);
        assert_eq!(first.similarity, 0.71);
        assert_eq!(first.alike.len(), 1);
        assert_eq!(first.alike[0].face_box.x, 3000);
        assert_eq!(q.groups[0].group_id, format!("{ID}:1200,800,900,1100"));
        assert_eq!(q.groups[0].size, 14);
        assert_eq!(q.few[0].size, 3);
        assert_eq!(q.skipped_suggestions[0].faces[0].face.face_box.x, 7000);
        assert!(q.skipped_suggestions[0].faces[0].alike.is_empty());
        assert_eq!(q.skipped_groups[0].faces[0].face_box.x, 9000);
        assert_eq!(q.unmatched[0].verdict, "assign");
        assert_eq!(q.unmatched[0].face.asset, ID);
        assert_eq!(q.counts.skipped, 2);
        assert!(!q.more && q.current);
    }

    #[test]
    fn a_queue_with_nothing_skipped_and_no_word_on_being_current_reads_as_empty_and_not_current() {
        let q = read_face_queue(
            r#"{"suggestions":[],"groups":[],"few":[],"skipped":{"suggestions":[],"groups":[]},"unmatched":[],
               "counts":{"people":0,"suggestions":0,"groups":0,"few":0,"skipped":0,"unmatched":0},"more":false}"#
                .into(),
        )
        .unwrap();
        assert!(q.skipped_suggestions.is_empty() && q.skipped_groups.is_empty());
        assert!(
            !q.current,
            "an answer that does not say is read as not current"
        );
        let bare = read_face_queue(
            r#"{"counts":{"people":0,"suggestions":0,"groups":0,"few":0,"skipped":0,"unmatched":0}}"#.into(),
        )
        .unwrap();
        assert!(bare.suggestions.is_empty() && bare.unmatched.is_empty());
        assert!(read_face_queue(r#"{"suggestions":[]}"#.into()).is_err());
    }

    #[test]
    fn a_face_key_names_the_photo_and_the_box_as_the_page_does() {
        assert_eq!(
            face_key(Face {
                asset: "A1".into(),
                face_box: FaceBox {
                    x: 100,
                    y: 200,
                    w: 300,
                    h: 400
                }
            }),
            "A1:100,200,300,400"
        );
    }

    #[test]
    fn a_face_crop_address_carries_the_box_and_a_size_the_server_takes() {
        let one = FaceBox {
            x: 1200,
            y: 800,
            w: 900,
            h: 1100,
        };
        assert_eq!(
            face_crop_path("a b".into(), one, 160),
            "t/a%20b/face?box=1200,800,900,1100&size=160"
        );
        assert_eq!(
            face_crop_path(ID.into(), one, 2000),
            format!("t/{ID}/face?box=1200,800,900,1100&size=320")
        );
        assert_eq!(
            face_crop_path(ID.into(), one, 1),
            format!("t/{ID}/face?box=1200,800,900,1100&size=96")
        );
    }

    #[test]
    fn the_face_routes_are_asked_by_the_servers_slug_rule_and_the_queue_carries_its_limit() {
        assert_eq!(
            faces_path("family".into()).unwrap(),
            "api/v1/libraries/family/faces"
        );
        assert_eq!(
            library_people_path("family".into()).unwrap(),
            "api/v1/libraries/family/people"
        );
        assert_eq!(
            face_queue_path("family".into(), Some(24)).unwrap(),
            "api/v1/libraries/family/faces/queue?limit=24"
        );
        assert_eq!(
            face_queue_path("family".into(), None).unwrap(),
            "api/v1/libraries/family/faces/queue"
        );
        for path in [
            faces_path("Family".into()),
            library_people_path("Family".into()),
            face_queue_path("Family".into(), None),
        ] {
            assert!(path.is_err());
        }
    }

    #[test]
    fn a_reader_is_shown_the_named_faces_of_a_photo_and_nothing_it_would_be_asked_about() {
        let faces = vec![
            AssetFace {
                face_box: FaceBox {
                    x: 1,
                    y: 1,
                    w: 1,
                    h: 1,
                },
                person_id: Some("P".into()),
                name: Some("Mum".into()),
                state: FaceState::Assigned,
            },
            AssetFace {
                face_box: FaceBox {
                    x: 2,
                    y: 2,
                    w: 1,
                    h: 1,
                },
                person_id: Some("P".into()),
                name: Some("Dad".into()),
                state: FaceState::Suggested,
            },
            AssetFace {
                face_box: FaceBox {
                    x: 3,
                    y: 3,
                    w: 1,
                    h: 1,
                },
                person_id: None,
                name: None,
                state: FaceState::Unknown,
            },
        ];
        assert_eq!(shown_faces(faces.clone(), true).len(), 3);
        let read = shown_faces(faces, false);
        assert_eq!(read.len(), 1);
        assert_eq!(read[0].name.as_deref(), Some("Mum"));
    }
}
