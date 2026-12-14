//! An album's collect link and the guests' photos that wait for a writer (the app contract,
//! "Reading the library"): paths, readers, bodies and what the link counts as.

use crate::CoreError;
use crate::ends::{checked_end, has_passed};
use crate::library::{TimelineItem, encode, read};
use serde::Deserialize;
use serde_json::{Map, Value, json};

/// A collect link. `ends` is UTC text, absent when the link never ends; `changed` is UTC text.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct CollectLink {
    pub link_id: String,
    pub album_id: String,
    pub ends: Option<String>,
    pub on: bool,
    pub review: bool,
    pub guests_see: bool,
    pub changed: String,
    pub files: u64,
}

/// The answer of making a link and of reading it: the token and `share_origin` come only here.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct CollectAnswer {
    pub link: CollectLink,
    pub token: Option<String>,
    pub share_origin: Option<String>,
}

/// A guest's file that waits for a writer. `added` is UTC text.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct WaitingAsset {
    pub id: String,
    pub version: String,
    pub guest_name: String,
    pub added: String,
}

/// How many files wait and from whom (distinct names, in the order first seen).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct WaitingSummary {
    pub count: u64,
    pub guests: Vec<String>,
}

/// What an album's link is now.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum LinkState {
    NoLink,
    On,
    Off,
    Ended,
}

/// One change of a link; each writes one key.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum CollectChange {
    On {
        value: bool,
    },
    /// `None` for never, else the UTC time the link stops (see `ends`).
    Ends {
        ends: Option<String>,
    },
    Review {
        value: bool,
    },
    GuestsSee {
        value: bool,
    },
}

#[derive(Deserialize)]
struct RawLink {
    link_id: String,
    album_id: String,
    #[serde(default)]
    ends: Option<String>,
    #[serde(default)]
    on: bool,
    #[serde(default)]
    review: bool,
    #[serde(default)]
    guests_see: bool,
    #[serde(default)]
    changed: String,
    #[serde(default)]
    files: u64,
}

#[derive(Deserialize)]
struct RawAnswer {
    link: RawLink,
    #[serde(default)]
    token: Option<String>,
    #[serde(default)]
    share_origin: Option<String>,
}

#[derive(Deserialize)]
struct RawLinkAnswer {
    link: RawLink,
}

#[derive(Deserialize)]
struct RawWaitingAsset {
    id: String,
    #[serde(default)]
    version: String,
    #[serde(default)]
    guest_name: String,
    #[serde(default)]
    added: String,
}

#[derive(Deserialize)]
struct RawWaiting {
    #[serde(default)]
    assets: Vec<RawWaitingAsset>,
}

#[derive(Deserialize)]
struct RawIds {
    #[serde(default)]
    assets: Vec<String>,
}

fn link(raw: RawLink) -> CollectLink {
    CollectLink {
        link_id: raw.link_id,
        album_id: raw.album_id,
        ends: raw.ends,
        on: raw.on,
        review: raw.review,
        guests_see: raw.guests_see,
        changed: raw.changed,
        files: raw.files,
    }
}

/// "api/v1/albums/{id}/collect": `POST` makes the link, `GET` reads it (404 when there is none).
#[uniffi::export]
pub fn collect_path(album_id: String) -> String {
    format!("api/v1/albums/{}/collect", encode(&album_id))
}

/// "api/v1/albums/{id}/collect/{link_id}".
#[uniffi::export]
pub fn collect_link_path(album_id: String, link_id: String) -> String {
    format!(
        "api/v1/albums/{}/collect/{}",
        encode(&album_id),
        encode(&link_id)
    )
}

/// "api/v1/albums/{id}/collect/{link_id}/remove".
#[uniffi::export]
pub fn collect_remove_path(album_id: String, link_id: String) -> String {
    format!(
        "api/v1/albums/{}/collect/{}/remove",
        encode(&album_id),
        encode(&link_id)
    )
}

/// "api/v1/albums/{id}/waiting".
#[uniffi::export]
pub fn waiting_path(album_id: String) -> String {
    format!("api/v1/albums/{}/waiting", encode(&album_id))
}

/// "api/v1/albums/{id}/waiting/let-in".
#[uniffi::export]
pub fn let_in_path(album_id: String) -> String {
    format!("api/v1/albums/{}/waiting/let-in", encode(&album_id))
}

/// "api/v1/albums/{id}/waiting/leave-out".
#[uniffi::export]
pub fn leave_out_path(album_id: String) -> String {
    format!("api/v1/albums/{}/waiting/leave-out", encode(&album_id))
}

/// Reads `{"link": {...}, "token"?, "share_origin"?}`.
#[uniffi::export]
pub fn read_collect_answer(json: String) -> Result<CollectAnswer, CoreError> {
    let raw: RawAnswer = read(&json)?;
    Ok(CollectAnswer {
        link: link(raw.link),
        token: raw.token,
        share_origin: raw.share_origin,
    })
}

/// Reads `{"link": {...}}`, the answer of a change.
#[uniffi::export]
pub fn read_collect_link_answer(json: String) -> Result<CollectLink, CoreError> {
    let raw: RawLinkAnswer = read(&json)?;
    Ok(link(raw.link))
}

/// Reads `{"assets": [...]}` of the waiting files.
#[uniffi::export]
pub fn read_waiting(json: String) -> Result<Vec<WaitingAsset>, CoreError> {
    let raw: RawWaiting = read(&json)?;
    Ok(raw
        .assets
        .into_iter()
        .map(|a| WaitingAsset {
            id: a.id,
            version: a.version,
            guest_name: a.guest_name,
            added: a.added,
        })
        .collect())
}

/// Reads `{"assets": [ids]}`.
#[uniffi::export]
pub fn read_assets_answer(json: String) -> Result<Vec<String>, CoreError> {
    let raw: RawIds = read(&json)?;
    Ok(raw.assets)
}

fn text(value: Value) -> Result<String, CoreError> {
    serde_json::to_string(&value).map_err(|e| CoreError::Invalid {
        message: e.to_string(),
    })
}

/// The body of making a link; `ends` (a UTC time, or `None` for never) is always written,
/// `null` for never.
#[uniffi::export]
pub fn make_collect_body(
    ends: Option<String>,
    review: bool,
    guests_see: bool,
) -> Result<String, CoreError> {
    text(json!({
        "ends": checked_end(ends)?,
        "review": review,
        "guests_see": guests_see,
    }))
}

/// The body of one change of a link: one key.
#[uniffi::export]
pub fn collect_change_body(change: CollectChange) -> Result<String, CoreError> {
    let mut body = Map::new();
    match change {
        CollectChange::On { value } => body.insert("on".into(), json!(value)),
        CollectChange::Ends { ends } => body.insert("ends".into(), json!(checked_end(ends)?)),
        CollectChange::Review { value } => body.insert("review".into(), json!(value)),
        CollectChange::GuestsSee { value } => body.insert("guests_see".into(), json!(value)),
    };
    text(Value::Object(body))
}

/// `{"assets": [ids]}` for letting files in or leaving them out: one to 1,000 ids.
#[uniffi::export]
pub fn assets_body(ids: Vec<String>) -> Result<String, CoreError> {
    if ids.is_empty() {
        return Err(CoreError::Invalid {
            message: "Choose at least one photo.".to_string(),
        });
    }
    if ids.len() > 1000 {
        return Err(CoreError::Invalid {
            message: "Choose at most 1,000 photos at a time.".to_string(),
        });
    }
    text(json!({ "assets": ids }))
}

/// None without a link; Ended once its end has passed (even when off); Off when switched off.
#[uniffi::export]
pub fn link_state(link: Option<CollectLink>, now: i64) -> LinkState {
    match link {
        None => LinkState::NoLink,
        Some(l) if has_passed(l.ends.clone(), now) => LinkState::Ended,
        Some(l) if !l.on => LinkState::Off,
        Some(_) => LinkState::On,
    }
}

/// What guests open: the origin (`share_origin`, else the server's, no trailing "/"), "/c#" and
/// the token. None when the answer has no token.
#[uniffi::export]
pub fn collect_address(server: String, answer: CollectAnswer) -> Option<String> {
    let token = answer.token?;
    let origin = answer.share_origin.unwrap_or(server);
    Some(format!("{}/c#{token}", origin.trim_end_matches('/')))
}

/// The count of waiting files and the distinct guest names in the order first seen.
#[uniffi::export]
pub fn waiting_summary(assets: Vec<WaitingAsset>) -> WaitingSummary {
    let mut guests: Vec<String> = Vec::new();
    for a in &assets {
        if !guests.contains(&a.guest_name) {
            guests.push(a.guest_name.clone());
        }
    }
    WaitingSummary {
        count: assets.len() as u64,
        guests,
    }
}

/// One timeline item per waiting file, for the thumbnail grid.
#[uniffi::export]
pub fn waiting_items(assets: Vec<WaitingAsset>) -> Vec<TimelineItem> {
    assets
        .into_iter()
        .map(|a| TimelineItem {
            id: a.id,
            mime: String::new(),
            version: a.version,
            thumb: true,
            aspect: None,
            captured: None,
            name: None,
            duration_ms: None,
            live_video: false,
            favorite: false,
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn a_link(ends: Option<&str>, on: bool) -> CollectLink {
        CollectLink {
            link_id: "l1".into(),
            album_id: "a1".into(),
            ends: ends.map(str::to_string),
            on,
            review: true,
            guests_see: false,
            changed: "2026-12-14T10:00:00Z".into(),
            files: 0,
        }
    }

    fn waiting(id: &str, guest: &str) -> WaitingAsset {
        WaitingAsset {
            id: id.into(),
            version: "v1".into(),
            guest_name: guest.into(),
            added: "2026-12-14T10:00:00Z".into(),
        }
    }

    #[test]
    fn paths_encode_the_ids() {
        assert_eq!(
            collect_path("a/b c".into()),
            "api/v1/albums/a%2Fb%20c/collect"
        );
        assert_eq!(
            collect_link_path("a b".into(), "l/1".into()),
            "api/v1/albums/a%20b/collect/l%2F1"
        );
        assert_eq!(
            collect_remove_path("a b".into(), "l/1".into()),
            "api/v1/albums/a%20b/collect/l%2F1/remove"
        );
        assert_eq!(waiting_path("a b".into()), "api/v1/albums/a%20b/waiting");
        assert_eq!(
            let_in_path("a b".into()),
            "api/v1/albums/a%20b/waiting/let-in"
        );
        assert_eq!(
            leave_out_path("a b".into()),
            "api/v1/albums/a%20b/waiting/leave-out"
        );
    }

    #[test]
    fn an_answer_with_everything_is_read() {
        let json = r#"{"link":{"link_id":"l1","album_id":"a1","ends":"2027-01-31T00:00:00Z","on":true,"review":true,"guests_see":true,"changed":"2026-12-14T10:00:00Z","files":3,"future":1},"token":"fc1_x","share_origin":"https://share.example"}"#;
        let answer = read_collect_answer(json.into()).unwrap();
        assert_eq!(answer.link.ends.as_deref(), Some("2027-01-31T00:00:00Z"));
        assert_eq!(answer.link.files, 3);
        assert!(answer.link.guests_see);
        assert_eq!(answer.token.as_deref(), Some("fc1_x"));
        assert_eq!(
            answer.share_origin.as_deref(),
            Some("https://share.example")
        );
    }

    #[test]
    fn an_answer_without_ends_files_and_share_origin_is_read() {
        let json = r#"{"link":{"link_id":"l1","album_id":"a1","on":true,"changed":"2026-12-14T10:00:00Z"},"token":"fc1_x"}"#;
        let answer = read_collect_answer(json.into()).unwrap();
        assert_eq!(answer.link.ends, None);
        assert_eq!(answer.link.files, 0);
        assert!(!answer.link.review);
        assert_eq!(answer.share_origin, None);
    }

    #[test]
    fn the_answer_of_a_change_is_a_link() {
        let json = r#"{"link":{"link_id":"l1","album_id":"a1","on":false,"changed":"c"}}"#;
        let l = read_collect_link_answer(json.into()).unwrap();
        assert_eq!(l.link_id, "l1");
        assert!(!l.on);
    }

    #[test]
    fn waiting_files_and_ids_are_read() {
        let json = r#"{"assets":[{"id":"x","version":"v","guest_name":"Ana","added":"2026-12-14T10:00:00Z"}]}"#;
        assert_eq!(
            read_waiting(json.into()).unwrap(),
            vec![waiting_with("x", "v", "Ana")]
        );
        assert_eq!(
            read_assets_answer(r#"{"assets":["a","b"]}"#.into()).unwrap(),
            vec!["a".to_string(), "b".to_string()]
        );
        assert!(read_waiting("{}".into()).unwrap().is_empty());
    }

    fn waiting_with(id: &str, version: &str, guest: &str) -> WaitingAsset {
        WaitingAsset {
            id: id.into(),
            version: version.into(),
            guest_name: guest.into(),
            added: "2026-12-14T10:00:00Z".into(),
        }
    }

    #[test]
    fn the_address_uses_the_share_origin_or_the_server_without_a_trailing_slash() {
        let mut answer = CollectAnswer {
            link: a_link(None, true),
            token: Some("fc1_x".into()),
            share_origin: Some("https://share.example/".into()),
        };
        assert_eq!(
            collect_address("https://home.example".into(), answer.clone()).as_deref(),
            Some("https://share.example/c#fc1_x")
        );
        answer.share_origin = None;
        assert_eq!(
            collect_address("https://home.example/".into(), answer.clone()).as_deref(),
            Some("https://home.example/c#fc1_x")
        );
        answer.token = None;
        assert_eq!(collect_address("https://home.example".into(), answer), None);
    }

    #[test]
    fn making_a_link_always_writes_ends() {
        let never = make_collect_body(None, true, false).unwrap();
        assert!(never.contains(r#""ends":null"#), "{never}");
        let week = make_collect_body(Some("2026-12-22T08:00:00Z".into()), false, true).unwrap();
        let v: Value = serde_json::from_str(&week).unwrap();
        assert_eq!(v["ends"], "2026-12-22T08:00:00Z");
        assert_eq!(v["review"], false);
        assert_eq!(v["guests_see"], true);
    }

    #[test]
    fn each_change_writes_exactly_one_key() {
        let one = |c: CollectChange| -> Map<String, Value> {
            match serde_json::from_str(&collect_change_body(c).unwrap()).unwrap() {
                Value::Object(m) => m,
                _ => panic!("not an object"),
            }
        };
        let on = one(CollectChange::On { value: false });
        assert_eq!(on.len(), 1);
        assert_eq!(on["on"], false);
        let ends = one(CollectChange::Ends { ends: None });
        assert_eq!(ends.len(), 1);
        assert_eq!(ends["ends"], Value::Null);
        let dated = one(CollectChange::Ends {
            ends: Some("2026-12-16T08:00:00Z".into()),
        });
        assert_eq!(dated.len(), 1);
        assert!(dated["ends"].is_string());
        let review = one(CollectChange::Review { value: true });
        assert_eq!(review.len(), 1);
        assert_eq!(review["review"], true);
        let see = one(CollectChange::GuestsSee { value: true });
        assert_eq!(see.len(), 1);
        assert_eq!(see["guests_see"], true);
    }

    #[test]
    fn an_end_that_is_not_a_time_is_refused() {
        for ends in ["2027-01-14", "soon"] {
            let change = CollectChange::Ends {
                ends: Some(ends.into()),
            };
            assert!(collect_change_body(change).is_err(), "{ends}");
            assert!(
                make_collect_body(Some(ends.into()), true, false).is_err(),
                "{ends}"
            );
        }
    }

    #[test]
    fn the_files_to_let_in_are_one_to_a_thousand() {
        assert!(assets_body(vec![]).is_err());
        let ids = |n: usize| (0..n).map(|i| format!("a{i}")).collect::<Vec<_>>();
        assert!(assets_body(ids(1)).is_ok());
        assert!(assets_body(ids(1000)).is_ok());
        assert!(assets_body(ids(1001)).is_err());
        assert_eq!(
            assets_body(vec!["x".into()]).unwrap(),
            r#"{"assets":["x"]}"#
        );
    }

    #[test]
    fn a_link_is_in_one_of_four_states() {
        let ends = "2026-12-14T15:00:00Z";
        let at = ends.parse::<jiff::Timestamp>().unwrap().as_second();
        assert_eq!(link_state(None, at), LinkState::NoLink);
        assert_eq!(link_state(Some(a_link(None, true)), at), LinkState::On);
        assert_eq!(
            link_state(Some(a_link(Some(ends), true)), at - 1),
            LinkState::On
        );
        assert_eq!(link_state(Some(a_link(None, false)), at), LinkState::Off);
        assert_eq!(
            link_state(Some(a_link(Some(ends), true)), at),
            LinkState::Ended
        );
        assert_eq!(
            link_state(Some(a_link(Some(ends), false)), at),
            LinkState::Ended
        );
    }

    #[test]
    fn the_summary_counts_files_and_keeps_guest_names_distinct_in_order() {
        let s = waiting_summary(vec![
            waiting("1", "Ana"),
            waiting("2", "Ben"),
            waiting("3", "Ana"),
        ]);
        assert_eq!(s.count, 3);
        assert_eq!(s.guests, vec!["Ana".to_string(), "Ben".to_string()]);
        assert_eq!(waiting_summary(vec![]).count, 0);
    }

    #[test]
    fn waiting_files_become_thumbnail_items() {
        let items = waiting_items(vec![waiting("1", "Ana")]);
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].id, "1");
        assert_eq!(items[0].version, "v1");
        assert_eq!(items[0].mime, "");
        assert!(items[0].thumb);
        assert!(!items[0].favorite && !items[0].live_video);
        assert_eq!(items[0].captured, None);
    }
}
