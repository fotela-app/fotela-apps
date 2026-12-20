//! The event log and what it says. Every thing that happens to a backup is one line of JSON in
//! a file both the app and its background part append to; the state of the backup (what is on
//! the server, what failed, when the last photo arrived) is read back from the lines, never
//! kept anywhere else. This is the record the status screen shows (D23 S6).

use std::collections::{HashMap, HashSet};
use std::fs::OpenOptions;
use std::io::Write;
use std::sync::Arc;
use std::time::SystemTime;

use serde::{Deserialize, Serialize};

use crate::CoreError;
use crate::upload::{Outcome, outcome, outcome_is_on_server, outcome_is_refused};

/// What happened.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "lowercase")]
pub enum EventKind {
    /// The system started the background part.
    Wake,
    /// The system is about to end the background part.
    Terminate,
    /// The background part returned to the system; `detail` says what it returned.
    Slept,
    /// An upload was handed to the system for one resource.
    Queued,
    /// An upload finished and the platform calls it a success.
    Sent,
    /// An upload failed. `is_final` is false when it is tried again.
    Failed,
    /// Background backup was switched on or off.
    Enabled,
    Disabled,
    /// Anything else, such as a login or an error outside an upload.
    Note,
    /// The person asked for a file that was given up to be tried again: its failures are
    /// forgotten. A file fotela refused stays refused.
    Reset,
    /// The server answered a check after not answering, or for the first time.
    Reachable,
    /// The server did not answer a check; `detail` says how it failed.
    Unreachable,
    /// The server asked this phone to log in again: a failed upload with `Fotela-Code: log_in`,
    /// or the app's own check answered 401.
    LogIn,
    /// The phone logged in (first time or again) and has a new token.
    LoggedIn,
    /// The server's `has` said it already has this file. Carries `asset` and `resource`, as a
    /// `sent` does.
    Present,
    /// An upload of the app's own was cancelled before any answer: by a pause, or by the system.
    /// It ends the wait for an answer and says nothing about the file, which stays wanted.
    Cancelled,
}

/// One line of the log. The field names on disk are those the first (Swift-only) prototype
/// wrote, so a log it left behind still reads.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct Event {
    #[serde(with = "rfc3339")]
    pub t: SystemTime,
    /// `app` or `ext` (or another name for another background part).
    pub who: String,
    pub kind: EventKind,
    /// The photo's identifier on the phone, and which of its files.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub asset: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub resource: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub name: Option<String>,
    /// `Fotela-Outcome` and `Fotela-Asset`, when the answer could be read.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub outcome: Option<String>,
    #[serde(default, rename = "assetID", skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub asset_id: Option<String>,
    #[serde(default, rename = "final", skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub is_final: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub count: Option<u32>,
    /// When the photo was taken (on `queued`).
    #[serde(default, with = "rfc3339_opt", skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub taken: Option<SystemTime>,
    /// The server's `Date` header (on `sent` and `failed`): the event's own `t` is when the
    /// platform reported the upload, which can be hours after it reached the server.
    #[serde(
        default,
        rename = "serverDate",
        skip_serializing_if = "Option::is_none"
    )]
    #[uniffi(default = None)]
    pub server_date: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub detail: Option<String>,
    /// The platform's identifier of the upload job (on `queued`, `sent` and `failed`), so a
    /// finished job is matched to its file through the log rather than by asking the platform.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub job: Option<String>,
    /// `Fotela-Code` of a failed upload's answer, when the server sent one.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    #[uniffi(default = None)]
    pub code: Option<String>,
}

/// The key one file of one photo is known by.
#[uniffi::export]
pub fn resource_key(asset: String, resource: String) -> String {
    format!("{asset}#{resource}")
}

/// Appends one event as one line. The app and its background part may write at once: the file
/// is locked for the length of the write.
#[uniffi::export]
pub fn append_event(path: String, event: Event) -> Result<(), CoreError> {
    let mut line = serde_json::to_vec(&event).map_err(|e| CoreError::Invalid {
        message: e.to_string(),
    })?;
    line.push(b'\n');
    let mut options = OpenOptions::new();
    options.append(true).create(true);
    #[cfg(unix)]
    std::os::unix::fs::OpenOptionsExt::mode(&mut options, 0o600);
    let mut file = options.open(&path)?;
    file.lock()?;
    file.write_all(&line)?;
    file.unlock()?;
    Ok(())
}

/// Every event in the log, oldest first. A line that does not parse (cut short by a crash, or
/// of a kind a later version wrote) is skipped. No file is no events.
#[uniffi::export]
pub fn read_events(path: String) -> Vec<Event> {
    let Ok(text) = std::fs::read_to_string(&path) else {
        return Vec::new();
    };
    text.lines()
        .filter_map(|line| serde_json::from_str(line).ok())
        .collect()
}

/// What the log says about each file: on the server, refused for good, or failed so many times.
#[derive(Debug, Default, uniffi::Object)]
pub struct Ledger {
    done: HashSet<String>,
    /// Files the server has: sent and not refused, or found there by `has`.
    on_server: HashSet<String>,
    /// The server's asset id of each file the server has, when its answer named one.
    server_assets: HashMap<String, String>,
    failed_times: HashMap<String, u32>,
    last_reached: Option<SystemTime>,
    failures: HashMap<String, Event>,
    /// The `queued` event of each job.
    jobs: HashMap<String, Event>,
    /// The last reachability event, if the last one says the server did not answer.
    unreachable: Option<Event>,
    /// The first `login` event of the current run, when the phone has not logged in since.
    needs_login: Option<Event>,
    /// The last `queued` event of each file that has had no final answer since.
    awaiting: HashMap<String, Event>,
}

/// After how long an upload still waiting with the system, while the server answers, counts as
/// held back rather than being sent.
pub const HELD_AFTER_SECS: u64 = 30 * 60;

/// The uploads the system has not finished, split by what the app can say about them.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct InFlight {
    /// Made less than `HELD_AFTER_SECS` ago, or not known to the log, or the server is not
    /// answering (then the screen says so on its own line).
    pub sending: u32,
    /// Made at least `HELD_AFTER_SECS` ago while the server answers.
    pub held_back: u32,
    /// When the oldest held-back upload was made (its `queued` event's `t`).
    pub oldest_held: Option<SystemTime>,
}

/// How many failed uploads one file may have before no new one is made for it.
pub const ATTEMPTS: u32 = 3;

#[uniffi::export]
impl Ledger {
    #[uniffi::constructor]
    pub fn new(events: Vec<Event>) -> Arc<Self> {
        Arc::new(Self::fold(&events))
    }

    /// Whether to make an upload for this file: not on the server, not refused, and not failed
    /// `ATTEMPTS` times.
    pub fn wanted(&self, key: String) -> bool {
        !self.done.contains(&key) && self.failed_times.get(&key).copied().unwrap_or(0) < ATTEMPTS
    }

    /// Those of these files an upload is to be made for, in the order given. One call for a whole
    /// library: a call for each file is slow through the Kotlin bindings.
    pub fn wanted_among(&self, keys: Vec<String>) -> Vec<String> {
        keys.into_iter()
            .filter(|k| self.wanted(k.clone()))
            .collect()
    }

    /// The key of every file the server has, as far as the log knows: sent and not refused, or
    /// found there already. A file sent from another phone, or before this log began, is not in it.
    pub fn files_on_server(&self) -> Vec<String> {
        self.on_server.iter().cloned().collect()
    }

    /// The server's asset id of each file it has, by the file's key, where an answer named it: an
    /// upload's `Fotela-Asset`, or the id `has` gave. A file found some other way is not in it.
    pub fn server_assets(&self) -> HashMap<String, String> {
        self.server_assets.clone()
    }

    /// When the last file reached the server, by the server's clock when it said so.
    pub fn last_reached(&self) -> Option<SystemTime> {
        self.last_reached
    }

    /// The last failure of each file that has not reached the server since, newest first.
    pub fn failures(&self) -> Vec<Event> {
        let mut out: Vec<Event> = self.failures.values().cloned().collect();
        out.sort_by_key(|e| std::cmp::Reverse(e.t));
        out
    }

    /// The `queued` event of a job: which file it is for, and when it was made. None for a job
    /// this log never saw made.
    pub fn queued(&self, job: String) -> Option<Event> {
        self.jobs.get(&job).cloned()
    }

    /// The first failed check of the current run of failed checks: since when, and how, the
    /// server has not answered. None when the last check was answered or there was none.
    pub fn unreachable(&self) -> Option<Event> {
        self.unreachable.clone()
    }

    /// The first request of the current run that the server refused with `log_in`, when the phone
    /// has not logged in since. None when it has, or never was refused.
    pub fn needs_login(&self) -> Option<Event> {
        self.needs_login.clone()
    }

    /// The `queued` event of each file handed to the system within the last `within_secs` that
    /// has had no final answer since, oldest first. Where the platform cannot list its unfinished
    /// jobs (iOS before 26.5), this is what is in flight.
    pub fn awaiting_answer(&self, now: SystemTime, within_secs: u64) -> Vec<Event> {
        let mut out: Vec<Event> = self
            .awaiting
            .values()
            .filter(|e| now.duration_since(e.t).unwrap_or_default().as_secs() < within_secs)
            .cloned()
            .collect();
        out.sort_by_key(|e| e.t);
        out
    }

    /// Splits the platform's unfinished jobs (their identifiers) into sending and held back.
    pub fn in_flight(&self, jobs: Vec<String>, now: SystemTime, server_answers: bool) -> InFlight {
        let mut out = InFlight {
            sending: 0,
            held_back: 0,
            oldest_held: None,
        };
        for job in jobs {
            let held_since = self.jobs.get(&job).map(|e| e.t).filter(|made| {
                server_answers
                    && now.duration_since(*made).unwrap_or_default().as_secs() >= HELD_AFTER_SECS
            });
            match held_since {
                Some(made) => {
                    out.held_back += 1;
                    out.oldest_held = Some(out.oldest_held.map_or(made, |was| was.min(made)));
                }
                None => out.sending += 1,
            }
        }
        out
    }
}

fn key_of(e: &Event) -> Option<String> {
    Some(resource_key(e.asset.clone()?, e.resource.clone()?))
}

impl Ledger {
    fn fold(events: &[Event]) -> Self {
        let mut l = Self::default();
        for e in events {
            match e.kind {
                EventKind::Reachable => l.unreachable = None,
                EventKind::Unreachable if l.unreachable.is_none() => {
                    l.unreachable = Some(e.clone())
                }
                EventKind::LogIn if l.needs_login.is_none() => l.needs_login = Some(e.clone()),
                EventKind::LoggedIn => l.needs_login = None,
                EventKind::Queued => {
                    if let Some(job) = &e.job {
                        l.jobs.insert(job.clone(), e.clone());
                    }
                }
                _ => {}
            }
            let Some(key) = key_of(e) else { continue };
            match e.kind {
                EventKind::Queued => {
                    l.awaiting.insert(key.clone(), e.clone());
                }
                EventKind::Sent | EventKind::Present | EventKind::Cancelled => {
                    l.awaiting.remove(&key);
                }
                EventKind::Failed if e.is_final != Some(false) => {
                    l.awaiting.remove(&key);
                }
                _ => {}
            }
            let word = e
                .outcome
                .as_deref()
                .map(outcome)
                .unwrap_or(Outcome::Missing);
            match e.kind {
                EventKind::Sent | EventKind::Failed if outcome_is_refused(word.clone()) => {
                    l.done.insert(key.clone());
                    l.failures.insert(key, e.clone());
                }
                // A success the platform reports is on the server, also when its answer could
                // not be read: sending it again would only be answered `duplicate`.
                EventKind::Sent => {
                    l.done.insert(key.clone());
                    l.failures.remove(&key);
                    if word == Outcome::Missing || outcome_is_on_server(word) {
                        l.on_server.insert(key.clone());
                        if let Some(id) = &e.asset_id {
                            l.server_assets.insert(key.clone(), id.clone());
                        }
                        let at = e.server_date.as_deref().and_then(http_date).unwrap_or(e.t);
                        l.last_reached = Some(l.last_reached.map_or(at, |was| was.max(at)));
                    }
                }
                // The server has the file, but nothing arrived: `last_reached` stays.
                EventKind::Present => {
                    l.on_server.insert(key.clone());
                    if let Some(id) = &e.asset_id {
                        l.server_assets.insert(key.clone(), id.clone());
                    }
                    l.done.insert(key.clone());
                    l.failures.remove(&key);
                }
                // Only fotela's own answer counts against the file. A failure without one (a
                // proxy's 502 while fotela restarts, a network that is down) says nothing about the
                // file, and counting it would give files up during an outage.
                EventKind::Reset => {
                    l.failed_times.remove(&key);
                }
                EventKind::Failed if e.is_final != Some(false) => {
                    // A refusal to log in says nothing about the file either.
                    if word != Outcome::Missing && e.code.as_deref() != Some("log_in") {
                        *l.failed_times.entry(key.clone()).or_default() += 1;
                    }
                    l.failures.insert(key, e.clone());
                }
                _ => {}
            }
        }
        l
    }
}

/// An HTTP `Date` header, such as `Thu, 03 Dec 2026 06:21:20 GMT`.
fn http_date(text: &str) -> Option<SystemTime> {
    let ts = jiff::fmt::rfc2822::DateTimeParser::new()
        .parse_timestamp(text)
        .ok()?;
    SystemTime::try_from(ts).ok()
}

mod rfc3339 {
    use std::time::SystemTime;

    use serde::{Deserialize, Deserializer, Serializer};

    pub fn serialize<S: Serializer>(t: &SystemTime, s: S) -> Result<S::Ok, S::Error> {
        let ts = jiff::Timestamp::try_from(*t).map_err(serde::ser::Error::custom)?;
        s.collect_str(&ts)
    }

    pub fn deserialize<'de, D: Deserializer<'de>>(d: D) -> Result<SystemTime, D::Error> {
        let text = String::deserialize(d)?;
        let ts: jiff::Timestamp = text.parse().map_err(serde::de::Error::custom)?;
        SystemTime::try_from(ts).map_err(serde::de::Error::custom)
    }
}

mod rfc3339_opt {
    use std::time::SystemTime;

    use serde::{Deserialize, Deserializer, Serializer};

    pub fn serialize<S: Serializer>(t: &Option<SystemTime>, s: S) -> Result<S::Ok, S::Error> {
        match t {
            Some(t) => super::rfc3339::serialize(t, s),
            None => s.serialize_none(),
        }
    }

    pub fn deserialize<'de, D: Deserializer<'de>>(d: D) -> Result<Option<SystemTime>, D::Error> {
        let text = Option::<String>::deserialize(d)?;
        text.map(|text| {
            let ts: jiff::Timestamp = text.parse().map_err(serde::de::Error::custom)?;
            SystemTime::try_from(ts).map_err(serde::de::Error::custom)
        })
        .transpose()
    }
}

#[cfg(test)]
mod tests {
    use std::time::Duration;

    use super::*;

    fn at(secs: u64) -> SystemTime {
        SystemTime::UNIX_EPOCH + Duration::from_secs(1_796_000_000 + secs)
    }

    fn job(
        kind: EventKind,
        secs: u64,
        asset: &str,
        outcome: Option<&str>,
        is_final: Option<bool>,
    ) -> Event {
        Event {
            t: at(secs),
            who: "ext".into(),
            kind,
            asset: Some(asset.into()),
            resource: Some("1".into()),
            name: Some(format!("{asset}.HEIC")),
            outcome: outcome.map(Into::into),
            asset_id: None,
            is_final,
            count: None,
            taken: None,
            server_date: None,
            detail: None,
            job: None,
            code: None,
        }
    }

    fn key(asset: &str) -> String {
        resource_key(asset.into(), "1".into())
    }

    #[test]
    fn a_line_the_swift_prototype_wrote_still_reads() {
        let line = r#"{"asset":"1C975BB0-269A-4776-9D41-5FB7A8623416/L0/001","assetID":"01M8X912CFQ49BC9DH5TVAE6HB","final":true,"id":"6F1E8A0B-1F0B-4C38-9C55-1D2B3E4F5A6B","kind":"sent","name":"IMG_0441.HEIC","outcome":"imported","resource":"1","serverDate":"Thu, 03 Dec 2026 06:21:20 GMT","t":"2026-12-03T06:25:01Z","who":"ext"}"#;
        let e: Event = serde_json::from_str(line).unwrap();
        assert_eq!(e.kind, EventKind::Sent);
        assert_eq!(e.asset_id.as_deref(), Some("01M8X912CFQ49BC9DH5TVAE6HB"));
        assert_eq!(e.is_final, Some(true));
        assert_eq!(
            e.t,
            SystemTime::try_from("2026-12-03T06:25:01Z".parse::<jiff::Timestamp>().unwrap())
                .unwrap()
        );
    }

    #[test]
    fn an_event_written_reads_back_the_same_and_leaves_out_what_is_not_known() {
        let mut e = job(EventKind::Queued, 1, "A", None, None);
        e.taken = Some(at(0));
        let text = serde_json::to_string(&e).unwrap();
        assert!(
            !text.contains("null") && !text.contains("outcome"),
            "{text}"
        );
        assert_eq!(serde_json::from_str::<Event>(&text).unwrap(), e);
    }

    #[test]
    fn a_file_the_platform_calls_sent_is_on_the_server_also_without_an_answer() {
        let l = Ledger::fold(&[job(EventKind::Sent, 1, "A", None, Some(true))]);
        assert!(!l.wanted(key("A")));
        assert_eq!(l.last_reached(), Some(at(1)));
    }

    #[test]
    fn what_is_wanted_among_many_files_is_what_is_wanted_of_each_in_the_order_given() {
        let l = Ledger::fold(&[
            job(EventKind::Sent, 1, "A", Some("imported"), Some(true)),
            job(EventKind::Failed, 2, "B", Some("skipped"), Some(true)),
            job(EventKind::Failed, 3, "C", None, Some(true)),
        ]);
        let asked = vec![key("D"), key("A"), key("C"), key("B")];
        assert_eq!(l.wanted_among(asked), vec![key("D"), key("C")]);
    }

    #[test]
    fn a_refused_file_is_never_sent_again_and_stays_listed_as_a_failure() {
        let l = Ledger::fold(&[job(EventKind::Failed, 1, "A", Some("skipped"), Some(true))]);
        assert!(!l.wanted(key("A")));
        assert_eq!(l.failures().len(), 1);
        assert_eq!(l.last_reached(), None);
    }

    #[test]
    fn a_file_is_given_up_after_three_final_failures_and_a_retried_one_does_not_count() {
        let mut events = vec![job(EventKind::Failed, 1, "A", None, Some(false))];
        for i in 0..ATTEMPTS - 1 {
            events.push(job(
                EventKind::Failed,
                2 + u64::from(i),
                "A",
                Some("failed"),
                Some(true),
            ));
        }
        assert!(Ledger::fold(&events).wanted(key("A")));
        events.push(job(EventKind::Failed, 10, "A", Some("failed"), Some(true)));
        assert!(!Ledger::fold(&events).wanted(key("A")));
    }

    #[test]
    fn a_reset_gives_a_given_up_file_its_attempts_back_but_not_a_refused_one() {
        let mut events: Vec<Event> = (0..ATTEMPTS)
            .map(|i| {
                job(
                    EventKind::Failed,
                    u64::from(i),
                    "A",
                    Some("failed"),
                    Some(true),
                )
            })
            .collect();
        events.push(job(EventKind::Failed, 9, "B", Some("skipped"), Some(true)));
        assert!(!Ledger::fold(&events).wanted(key("A")));
        events.push(job(EventKind::Reset, 10, "A", None, None));
        events.push(job(EventKind::Reset, 10, "B", None, None));
        let l = Ledger::fold(&events);
        assert!(l.wanted(key("A")));
        assert!(!l.wanted(key("B")));
    }

    #[test]
    fn a_failure_without_fotelas_answer_never_gives_the_file_up() {
        let events: Vec<Event> = (0..10)
            .map(|i| job(EventKind::Failed, i, "A", None, Some(true)))
            .collect();
        let l = Ledger::fold(&events);
        assert!(l.wanted(key("A")));
        assert_eq!(l.failures().len(), 1);
    }

    #[test]
    fn a_failure_is_cleared_when_the_file_reaches_the_server_later() {
        let l = Ledger::fold(&[
            job(EventKind::Failed, 1, "A", None, Some(true)),
            job(EventKind::Sent, 2, "A", Some("imported"), Some(true)),
        ]);
        assert!(l.failures().is_empty());
        assert!(!l.wanted(key("A")));
    }

    #[test]
    fn the_last_arrival_is_the_servers_date_and_not_when_the_platform_reported_it() {
        let mut e = job(EventKind::Sent, 5000, "A", Some("held"), Some(true));
        e.server_date = Some("Thu, 03 Dec 2026 06:21:20 GMT".into());
        let l = Ledger::fold(&[e]);
        assert_eq!(
            l.last_reached(),
            Some(
                SystemTime::try_from("2026-12-03T06:21:20Z".parse::<jiff::Timestamp>().unwrap())
                    .unwrap()
            )
        );
    }

    #[test]
    fn events_without_a_file_change_nothing_and_unknown_files_are_wanted() {
        let note = Event {
            asset: None,
            resource: None,
            ..job(EventKind::Note, 1, "A", None, None)
        };
        let l = Ledger::fold(&[note, job(EventKind::Queued, 2, "A", None, None)]);
        assert!(l.wanted(key("A")) && l.wanted(key("B")));
        assert_eq!(l.last_reached(), None);
    }

    #[test]
    fn lines_appended_from_many_threads_at_once_all_read_back_whole() {
        let dir = std::env::temp_dir().join(format!("fotela-core-log-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("events.jsonl").to_string_lossy().into_owned();
        let _ = std::fs::remove_file(&path);
        let threads: Vec<_> = (0..8)
            .map(|n| {
                let path = path.clone();
                std::thread::spawn(move || {
                    for i in 0..50 {
                        let mut e =
                            job(EventKind::Queued, i, &format!("asset-{n}-{i}"), None, None);
                        e.detail = Some("x".repeat(3000));
                        append_event(path.clone(), e).unwrap();
                    }
                })
            })
            .collect();
        for t in threads {
            t.join().unwrap();
        }
        assert_eq!(read_events(path.clone()).len(), 400);
        std::fs::write(&path, "{\"cut short").unwrap();
        assert!(read_events(path.clone()).is_empty());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn a_finished_job_is_matched_to_its_file_by_the_queued_event() {
        let mut queued = job(EventKind::Queued, 1, "A", None, None);
        queued.job = Some("job-1".into());
        queued.taken = Some(at(0));
        let l = Ledger::fold(&[queued.clone()]);
        assert_eq!(l.queued("job-1".into()), Some(queued));
        assert_eq!(l.queued("job-2".into()), None);
    }

    #[test]
    fn the_server_is_unreachable_since_the_first_failed_check_until_one_is_answered() {
        let check = |kind, secs| Event {
            asset: None,
            resource: None,
            detail: Some("timed out".into()),
            ..job(kind, secs, "-", None, None)
        };
        let l = Ledger::fold(&[
            check(EventKind::Unreachable, 1),
            check(EventKind::Unreachable, 2),
        ]);
        assert_eq!(l.unreachable().map(|e| e.t), Some(at(1)));
        let l = Ledger::fold(&[
            check(EventKind::Unreachable, 1),
            check(EventKind::Reachable, 2),
        ]);
        assert_eq!(l.unreachable(), None);
        let l = Ledger::fold(&[
            check(EventKind::Reachable, 1),
            check(EventKind::Unreachable, 5),
        ]);
        assert_eq!(l.unreachable().map(|e| e.t), Some(at(5)));
    }

    #[test]
    fn a_file_the_server_already_has_is_not_wanted_and_does_not_move_the_last_arrival() {
        let l = Ledger::fold(&[
            job(EventKind::Failed, 1, "A", Some("failed"), Some(true)),
            job(EventKind::Present, 2, "A", None, None),
        ]);
        assert!(!l.wanted(key("A")));
        assert!(l.failures().is_empty());
        assert_eq!(l.last_reached(), None);
        let l = Ledger::fold(&[
            job(EventKind::Sent, 5, "B", Some("imported"), Some(true)),
            job(EventKind::Present, 9, "A", None, None),
        ]);
        assert_eq!(l.last_reached(), Some(at(5)));
    }

    #[test]
    fn a_files_server_asset_is_the_one_its_last_answer_named_and_a_refused_file_has_none() {
        let named = |kind, secs, asset: &str, outcome, id: &str| Event {
            asset_id: Some(id.into()),
            ..job(kind, secs, asset, outcome, Some(true))
        };
        let l = Ledger::fold(&[
            named(EventKind::Sent, 1, "A", Some("imported"), "01A"),
            named(EventKind::Present, 2, "B", None, "01B"),
            named(EventKind::Present, 3, "B", None, "01C"),
            named(EventKind::Failed, 4, "C", Some("skipped"), "01D"),
            job(EventKind::Sent, 5, "D", None, Some(true)),
        ]);
        let assets = l.server_assets();
        assert_eq!(assets.len(), 2);
        assert_eq!(assets.get(&key("A")).map(String::as_str), Some("01A"));
        assert_eq!(assets.get(&key("B")).map(String::as_str), Some("01C"));
    }

    #[test]
    fn the_files_on_the_server_are_those_sent_or_found_there_and_never_a_refused_or_failed_one() {
        let l = Ledger::fold(&[
            job(EventKind::Sent, 1, "A", None, Some(true)),
            job(EventKind::Sent, 2, "B", Some("imported"), Some(true)),
            job(EventKind::Present, 3, "C", None, None),
            job(EventKind::Failed, 4, "D", Some("skipped"), Some(true)),
            job(EventKind::Failed, 5, "E", Some("failed"), Some(true)),
            job(EventKind::Queued, 6, "F", None, None),
        ]);
        let mut found = l.files_on_server();
        found.sort();
        assert_eq!(found, vec![key("A"), key("B"), key("C")]);
    }

    #[test]
    fn a_refusal_to_log_in_never_gives_a_file_up_but_is_listed() {
        let events: Vec<Event> = (0..10)
            .map(|i| Event {
                code: Some("log_in".into()),
                ..job(EventKind::Failed, i, "A", Some("failed"), Some(true))
            })
            .collect();
        let l = Ledger::fold(&events);
        assert!(l.wanted(key("A")));
        assert_eq!(l.failures().len(), 1);
    }

    #[test]
    fn logging_in_again_clears_the_need_to_log_in_and_the_first_refusal_of_a_run_is_kept() {
        let ev = |kind, secs| Event {
            asset: None,
            resource: None,
            ..job(kind, secs, "-", None, None)
        };
        let l = Ledger::fold(&[ev(EventKind::LogIn, 1), ev(EventKind::LogIn, 2)]);
        assert_eq!(l.needs_login().map(|e| e.t), Some(at(1)));
        let l = Ledger::fold(&[ev(EventKind::LogIn, 1), ev(EventKind::LoggedIn, 2)]);
        assert_eq!(l.needs_login(), None);
        let l = Ledger::fold(&[
            ev(EventKind::LogIn, 1),
            ev(EventKind::LoggedIn, 2),
            ev(EventKind::LogIn, 5),
            ev(EventKind::LogIn, 6),
        ]);
        assert_eq!(l.needs_login().map(|e| e.t), Some(at(5)));
        assert_eq!(Ledger::fold(&[]).needs_login(), None);
    }

    #[test]
    fn an_upload_is_held_back_only_after_thirty_minutes_while_the_server_answers() {
        let queued = |name: &str, secs| Event {
            job: Some(name.into()),
            ..job(EventKind::Queued, secs, name, None, None)
        };
        let l = Ledger::fold(&[queued("old", 0), queued("older", 0), queued("new", 100)]);
        let jobs = vec!["old".to_owned(), "new".to_owned()];
        let just_before = at(HELD_AFTER_SECS - 1);
        let on_time = at(HELD_AFTER_SECS);
        let r = l.in_flight(jobs.clone(), just_before, true);
        assert_eq!((r.sending, r.held_back, r.oldest_held), (2, 0, None));
        let r = l.in_flight(jobs.clone(), on_time, true);
        assert_eq!((r.sending, r.held_back, r.oldest_held), (1, 1, Some(at(0))));
        let r = l.in_flight(jobs.clone(), on_time, false);
        assert_eq!((r.sending, r.held_back, r.oldest_held), (2, 0, None));
        let r = l.in_flight(vec!["older".into(), "old".into()], at(99_999), true);
        assert_eq!((r.sending, r.held_back), (0, 2));
        // A clock set back is sending, not a panic.
        let r = l.in_flight(jobs, at(0) - Duration::from_secs(60), true);
        assert_eq!((r.sending, r.held_back), (2, 0));
    }

    #[test]
    fn an_upload_the_log_never_saw_made_counts_as_sending() {
        let l = Ledger::fold(&[]);
        let r = l.in_flight(vec!["x".into(), "y".into()], at(999_999), true);
        assert_eq!((r.sending, r.held_back, r.oldest_held), (2, 0, None));
    }

    #[test]
    fn an_event_with_a_code_reads_back_the_same_and_a_line_without_one_still_reads() {
        let e = Event {
            code: Some("log_in".into()),
            ..job(EventKind::Failed, 1, "A", None, Some(true))
        };
        let text = serde_json::to_string(&e).unwrap();
        assert!(text.contains(r#""code":"log_in""#), "{text}");
        assert_eq!(serde_json::from_str::<Event>(&text).unwrap(), e);
        let old = r#"{"kind":"sent","t":"2026-12-03T06:25:01Z","who":"ext"}"#;
        assert_eq!(serde_json::from_str::<Event>(old).unwrap().code, None);
        for (kind, word) in [
            (EventKind::LogIn, "login"),
            (EventKind::LoggedIn, "loggedin"),
            (EventKind::Present, "present"),
        ] {
            assert_eq!(serde_json::to_string(&kind).unwrap(), format!("\"{word}\""));
        }
    }

    #[test]
    fn a_file_awaits_an_answer_from_its_queuing_until_a_final_one_and_only_for_a_while() {
        let l = Ledger::fold(&[
            job(EventKind::Queued, 0, "A", None, None),
            job(EventKind::Queued, 10, "B", None, None),
            job(EventKind::Failed, 20, "B", None, Some(false)),
            job(EventKind::Queued, 30, "C", None, None),
            job(EventKind::Sent, 40, "C", Some("imported"), Some(true)),
            job(EventKind::Queued, 50, "D", None, None),
            job(EventKind::Failed, 60, "D", Some("failed"), Some(true)),
            job(EventKind::Queued, 70, "E", None, None),
            job(EventKind::Present, 80, "E", None, None),
        ]);
        let keys = |v: Vec<Event>| v.iter().filter_map(key_of).collect::<Vec<_>>();
        assert_eq!(
            keys(l.awaiting_answer(at(100), 1000)),
            vec![key("A"), key("B")]
        );
        assert_eq!(keys(l.awaiting_answer(at(100), 95)), vec![key("B")]);
    }

    #[test]
    fn a_cancelled_upload_awaits_no_answer_and_its_file_stays_wanted() {
        let l = Ledger::fold(&[
            job(EventKind::Queued, 0, "A", None, None),
            job(EventKind::Cancelled, 10, "A", None, Some(true)),
            job(EventKind::Queued, 20, "B", None, None),
        ]);
        let keys = |v: Vec<Event>| v.iter().filter_map(key_of).collect::<Vec<_>>();
        assert_eq!(keys(l.awaiting_answer(at(100), 1000)), vec![key("B")]);
        assert!(l.wanted(key("A")));
        assert!(l.failures().is_empty());
    }

    #[test]
    fn a_missing_log_has_no_events() {
        assert!(read_events("/nonexistent/fotela/events.jsonl".into()).is_empty());
    }
}
