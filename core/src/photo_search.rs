//! Finding photos by describing them (the app contract, feature `search`): the server ranks a
//! library's photos by how near each is to the words, within the filters asked. The platform asks
//! the server; this builds the addresses, reads the answers and says what a failed search means.
//!
//! The words are never written anywhere by the core: the server promises never to log them, and the
//! app keeps them out of its event log too.

use crate::library::{RawItem, TimelineItem, encode, item, query, read, slug_text};

/// The feature word `GET /api/v1` lists when the server can search.
pub const FEATURE: &str = "search";

/// The most characters the server takes in a search's words.
const MAX_WORDS: usize = 1000;

/// How many photos one page of results holds, as the page asks.
const PAGE: u32 = 50;

/// What a search keeps to besides its words. Days are `YYYY-MM-DD` in the photo's own time.
#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct SearchFilters {
    pub from: Option<String>,
    pub to: Option<String>,
    /// A person of the library's faces (`person_id`).
    pub person: Option<String>,
    pub favorite: bool,
}

/// One page of results, the nearest first.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SearchPage {
    pub items: Vec<TimelineItem>,
    pub more: bool,
    /// Pass back as `after` for the next page.
    pub next: Option<String>,
    /// The photos ranked.
    pub searched: u64,
    /// The photos the filters allow that search has not looked at yet, or could not read.
    pub waiting: u64,
    /// How many of the whole search's photos, the first, are likely matches: shown first, the rest
    /// only when asked. `None` from a server older than it: every photo is likely.
    pub likely: Option<u64>,
}

/// How far a library's photos are in being looked at by search.
#[derive(Debug, Clone, PartialEq, Eq, serde::Deserialize, uniffi::Record)]
pub struct SearchProgress {
    pub done: u64,
    pub total: u64,
    #[serde(default)]
    pub passed_over: u64,
    #[serde(default)]
    pub running: bool,
    pub seconds_left: Option<u64>,
}

/// Search moving to another model: an administrator chose one (`why` "chosen"), or an upgrade
/// (`why` "upgrade"). Searches are answered with the model before until it is done.
#[derive(Debug, Clone, PartialEq, Eq, serde::Deserialize, uniffi::Record)]
pub struct SearchSwitch {
    pub model: String,
    pub why: String,
    /// Why the switch waits, when it does.
    pub held: Option<String>,
    pub progress: Option<SearchProgress>,
}

/// Whether search can be used in a library, and why not.
#[derive(Debug, Clone, PartialEq, Eq, serde::Deserialize, uniffi::Record)]
pub struct SearchState {
    pub ready: bool,
    /// Why search cannot be used, in the server's words (English).
    pub reason: Option<String>,
    /// The model is being checked, or is about to be: the answer changes without anyone asking.
    #[serde(default)]
    pub checking: bool,
    pub model: String,
    /// `paused`, `low`, `normal` or `full`.
    pub speed: String,
    pub progress: SearchProgress,
    #[serde(rename = "switch")]
    pub moving: Option<SearchSwitch>,
}

/// What a search that failed means for the app, from its status and code only.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum SearchFailure {
    /// 410: search moved to another model since this search began; ask again from the start.
    StartOver,
    /// 503 `search_off`: search cannot be used now; `search/state` says why.
    Off,
    /// 404: the library, or the person filtered by, is not there.
    NotFound,
    /// 400: the words or a filter were refused.
    Refused,
    /// Anything else.
    Other,
}

#[derive(serde::Deserialize)]
struct RawSearchPage {
    #[serde(default)]
    items: Vec<RawItem>,
    #[serde(default)]
    more: bool,
    next: Option<String>,
    #[serde(default)]
    searched: u64,
    #[serde(default)]
    waiting: u64,
    likely: Option<u64>,
}

#[derive(serde::Deserialize)]
struct RawDiscovery {
    #[serde(default)]
    features: Vec<String>,
}

fn invalid(message: impl Into<String>) -> crate::CoreError {
    crate::CoreError::Invalid {
        message: message.into(),
    }
}

/// Whether `day` is `YYYY-MM-DD` with a month from 01 to 12 and a day from 01 to 31.
fn is_day(day: &str) -> bool {
    let b = day.as_bytes();
    let digits = |s: &[u8]| s.iter().all(u8::is_ascii_digit);
    b.len() == 10
        && b[4] == b'-'
        && b[7] == b'-'
        && digits(&b[0..4])
        && digits(&b[5..7])
        && digits(&b[8..10])
        && matches!(day[5..7].parse::<u8>(), Ok(1..=12))
        && matches!(day[8..10].parse::<u8>(), Ok(1..=31))
}

/// The path of `GET /api/v1`, which lists the server's versions and features.
#[uniffi::export]
pub fn discovery_path() -> String {
    "api/v1".into()
}

/// Whether the answer of `GET /api/v1` lists the feature `search`.
#[uniffi::export]
pub fn server_can_search(json: String) -> Result<bool, crate::CoreError> {
    let raw: RawDiscovery = read(&json)?;
    Ok(raw.features.iter().any(|f| f == FEATURE))
}

/// Whether the filters' days are the wrong way round: `from` after `to`. The server would answer
/// nothing, so the app says so instead of asking.
#[uniffi::export]
pub fn search_dates_backwards(filters: SearchFilters) -> bool {
    matches!((&filters.from, &filters.to), (Some(from), Some(to)) if from > to)
}

/// `api/v1/libraries/{slug}/search?q=…` with the filters set and a page of 50; `after` for the
/// pages after the first. The words are trimmed; empty words, more than 1,000 characters, or a day
/// not written `YYYY-MM-DD` are an error.
#[uniffi::export]
pub fn photo_search_path(
    slug: String,
    words: String,
    filters: SearchFilters,
    after: Option<String>,
) -> Result<String, crate::CoreError> {
    let slug = slug_text(&slug)?;
    let words = words.trim();
    if words.is_empty() {
        return Err(invalid("there are no words to search for"));
    }
    if words.chars().count() > MAX_WORDS {
        return Err(invalid(format!(
            "a search is at most {MAX_WORDS} characters"
        )));
    }
    let mut parts = vec![format!("q={}", encode(words))];
    for (name, day) in [("from", &filters.from), ("to", &filters.to)] {
        if let Some(day) = day {
            if !is_day(day) {
                return Err(invalid(format!("{day:?} is not a day written YYYY-MM-DD")));
            }
            parts.push(format!("{name}={day}"));
        }
    }
    if let Some(person) = filters.person.as_deref().filter(|p| !p.is_empty()) {
        parts.push(format!("person={}", encode(person)));
    }
    if filters.favorite {
        parts.push("favorite=1".into());
    }
    parts.push(format!("size={PAGE}"));
    if let Some(after) = after.filter(|a| !a.is_empty()) {
        parts.push(format!("after={}", encode(&after)));
    }
    Ok(format!("api/v1/libraries/{slug}/search{}", query(&parts)))
}

/// Reads a page of results: `{"items", "more", "next"?, "searched", "waiting", "likely"?}`.
#[uniffi::export]
pub fn read_search_page(json: String) -> Result<SearchPage, crate::CoreError> {
    let raw: RawSearchPage = read(&json)?;
    Ok(SearchPage {
        items: raw.items.into_iter().map(item).collect(),
        more: raw.more,
        next: raw.next,
        searched: raw.searched,
        waiting: raw.waiting,
        likely: raw.likely,
    })
}

/// `api/v1/libraries/{slug}/search/state`.
#[uniffi::export]
pub fn search_state_path(slug: String) -> Result<String, crate::CoreError> {
    Ok(format!(
        "api/v1/libraries/{}/search/state",
        slug_text(&slug)?
    ))
}

/// Reads the answer of `…/search/state`. Fields this version does not know are ignored.
#[uniffi::export]
pub fn read_search_state(json: String) -> Result<SearchState, crate::CoreError> {
    read(&json)
}

/// Whether the state is worth reading again soon: the model is being checked, photos are being
/// looked at, or a switch goes.
#[uniffi::export]
pub fn search_state_changing(state: SearchState) -> bool {
    state.checking || state.progress.running || state.moving.is_some()
}

/// What a failed search's status and error code mean.
#[uniffi::export]
pub fn search_failure(status: u16, code: Option<String>) -> SearchFailure {
    match (status, code.as_deref()) {
        (410, _) => SearchFailure::StartOver,
        (503, Some("search_off")) => SearchFailure::Off,
        (404, _) => SearchFailure::NotFound,
        (400, _) => SearchFailure::Refused,
        _ => SearchFailure::Other,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn filters() -> SearchFilters {
        SearchFilters::default()
    }

    #[test]
    fn a_search_asks_for_a_page_of_fifty_with_the_words_trimmed_and_encoded() {
        let path = photo_search_path(
            "family".into(),
            "  a birthday cake ".into(),
            filters(),
            None,
        )
        .unwrap();
        assert_eq!(
            path,
            "api/v1/libraries/family/search?q=a%20birthday%20cake&size=50"
        );
    }

    #[test]
    fn chinese_words_are_sent_as_their_utf8_bytes_percent_encoded() {
        let path = photo_search_path("family".into(), "海边日落".into(), filters(), None).unwrap();
        assert_eq!(
            path,
            "api/v1/libraries/family/search?q=%E6%B5%B7%E8%BE%B9%E6%97%A5%E8%90%BD&size=50"
        );
    }

    #[test]
    fn every_filter_set_is_sent_and_the_cursor_comes_last() {
        let path = photo_search_path(
            "family".into(),
            "snow".into(),
            SearchFilters {
                from: Some("2024-01-01".into()),
                to: Some("2024-12-31".into()),
                person: Some("p_1".into()),
                favorite: true,
            },
            Some("eg2.abc=".into()),
        )
        .unwrap();
        assert_eq!(
            path,
            "api/v1/libraries/family/search?q=snow&from=2024-01-01&to=2024-12-31&person=p_1&favorite=1&size=50&after=eg2.abc%3D"
        );
    }

    #[test]
    fn empty_words_a_malformed_day_and_words_over_a_thousand_characters_are_refused_before_asking()
    {
        assert!(photo_search_path("family".into(), "   ".into(), filters(), None).is_err());
        let bad_day = SearchFilters {
            from: Some("2024-13-01".into()),
            ..filters()
        };
        assert!(photo_search_path("family".into(), "x".into(), bad_day, None).is_err());
        assert!(photo_search_path("family".into(), "雪".repeat(1001), filters(), None).is_err());
        assert!(photo_search_path("family".into(), "雪".repeat(1000), filters(), None).is_ok());
        assert!(photo_search_path("Family".into(), "x".into(), filters(), None).is_err());
    }

    #[test]
    fn dates_the_wrong_way_round_are_noticed_and_one_date_alone_is_not() {
        let both = |from: &str, to: &str| SearchFilters {
            from: Some(from.into()),
            to: Some(to.into()),
            ..filters()
        };
        assert!(search_dates_backwards(both("2024-02-01", "2024-01-31")));
        assert!(!search_dates_backwards(both("2024-01-31", "2024-01-31")));
        let one = SearchFilters {
            from: Some("2024-02-01".into()),
            ..filters()
        };
        assert!(!search_dates_backwards(one));
    }

    #[test]
    fn a_page_of_results_is_read_with_its_counts_and_cursor() {
        let page = read_search_page(
            r#"{"items":[{"id":"a1","mime":"image/jpeg","version":"v","thumb":true,"aspect":1.5,
                "captured":"2024-05-01T10:00:00","favorite":true}],
                "more":true,"next":"eg2.x","searched":120,"waiting":3}"#
                .into(),
        )
        .unwrap();
        assert_eq!(page.items.len(), 1);
        assert_eq!(page.items[0].id, "a1");
        assert!(page.items[0].favorite);
        assert!(page.more);
        assert_eq!(page.next.as_deref(), Some("eg2.x"));
        assert_eq!((page.searched, page.waiting), (120, 3));
        assert_eq!(
            page.likely, None,
            "a server older than `likely` leaves it out"
        );
        let page = read_search_page(
            r#"{"items":[],"more":false,"searched":120,"waiting":0,"likely":31}"#.into(),
        )
        .unwrap();
        assert_eq!(page.likely, Some(31));
    }

    #[test]
    fn the_state_is_read_with_a_switch_and_unknown_fields_are_ignored() {
        let state = read_search_state(
            r#"{"ready":true,"model":"eg2","speed":"low","later":1,
                "progress":{"done":10,"total":12,"passed_over":1,"running":true,"seconds_left":30},
                "switch":{"model":"eg3","why":"chosen","progress":{"done":2,"total":12,"passed_over":0}}}"#
                .into(),
        )
        .unwrap();
        assert!(state.ready);
        assert!(!state.checking);
        assert_eq!(state.progress.seconds_left, Some(30));
        let moving = state.moving.clone().unwrap();
        assert_eq!(
            (moving.model.as_str(), moving.why.as_str()),
            ("eg3", "chosen")
        );
        assert!(search_state_changing(state));
    }

    #[test]
    fn a_state_that_cannot_be_used_says_why_and_is_read_again_only_while_checking() {
        let off = read_search_state(
            r#"{"ready":false,"reason":"No search model is installed.","model":"eg2","speed":"low",
                "progress":{"done":0,"total":5,"passed_over":0}}"#
                .into(),
        )
        .unwrap();
        assert!(!off.ready);
        assert_eq!(off.reason.as_deref(), Some("No search model is installed."));
        assert!(!search_state_changing(off.clone()));
        let checking = SearchState {
            checking: true,
            ..off
        };
        assert!(search_state_changing(checking));
    }

    #[test]
    fn a_failure_is_told_by_its_status_and_code_not_its_text() {
        assert_eq!(
            search_failure(410, Some("start_over".into())),
            SearchFailure::StartOver
        );
        assert_eq!(search_failure(410, None), SearchFailure::StartOver);
        assert_eq!(
            search_failure(503, Some("search_off".into())),
            SearchFailure::Off
        );
        assert_eq!(
            search_failure(503, Some("busy".into())),
            SearchFailure::Other
        );
        assert_eq!(search_failure(404, None), SearchFailure::NotFound);
        assert_eq!(search_failure(400, None), SearchFailure::Refused);
        assert_eq!(search_failure(500, None), SearchFailure::Other);
    }

    #[test]
    fn the_server_can_search_only_when_it_lists_the_feature() {
        let with = r#"{"versions":[1],"features":["timeline","search"]}"#;
        let without = r#"{"versions":[1],"features":["timeline","faces"]}"#;
        assert!(server_can_search(with.into()).unwrap());
        assert!(!server_can_search(without.into()).unwrap());
        assert_eq!(discovery_path(), "api/v1");
    }
}
