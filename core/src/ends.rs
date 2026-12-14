//! When something ends: the choices of a collect link and of an account's end date.
//!
//! A choice ends at the start of a day on the phone's own calendar: "In 30 days" picked on
//! 14 December stops at the first moment of 14 January where the phone is, and the app shows it
//! as 14 January. The core works out which day (`end_day`, from the phone's "today"); the app
//! turns that day's local midnight into the UTC time the server reads, with the phone's calendar,
//! which knows its daylight saving time. `checked_end` reads that time back before it is sent.

use crate::CoreError;
use jiff::{Span, Timestamp, civil::Date};

/// What a person picks for when something ends.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum EndChoice {
    Tomorrow,
    Week,
    Days30,
    /// "YYYY-MM-DD".
    Date {
        date: String,
    },
    Never,
}

fn invalid(message: &str) -> CoreError {
    CoreError::Invalid {
        message: message.to_string(),
    }
}

fn day(text: &str) -> Result<Date, CoreError> {
    let wrong = || invalid("Write the date as year-month-day, for example 2027-01-31.");
    if text.len() != 10 {
        return Err(wrong());
    }
    text.parse().map_err(|_| wrong())
}

fn add(day: Date, days: i64) -> Result<Date, CoreError> {
    day.checked_add(Span::new().days(days))
        .map_err(|_| invalid("That date is out of range."))
}

/// The day, "YYYY-MM-DD" on the phone's calendar, at whose start a choice ends; `None` for never.
/// `today` is the phone's own date. Tomorrow, a week and 30 days end once that many whole days
/// have gone after today; a date ends as that day begins, and must come after today.
#[uniffi::export]
pub fn end_day(choice: EndChoice, today: String) -> Result<Option<String>, CoreError> {
    let today = day(&today)?;
    let after = |days: i64| add(today, days + 1).map(|d| Some(d.to_string()));
    match choice {
        EndChoice::Tomorrow => after(1),
        EndChoice::Week => after(7),
        EndChoice::Days30 => after(30),
        EndChoice::Never => Ok(None),
        EndChoice::Date { date } => {
            let chosen = day(&date)?;
            if chosen <= today {
                return Err(invalid("Choose a day after today."));
            }
            Ok(Some(chosen.to_string()))
        }
    }
}

/// An end as the server reads it: `None` (never), or a UTC time `YYYY-MM-DDTHH:MM:SSZ`.
pub(crate) fn checked_end(ends: Option<String>) -> Result<Option<String>, CoreError> {
    match ends {
        None => Ok(None),
        Some(text) => {
            let at: Timestamp = text
                .parse()
                .map_err(|_| invalid("That end is not a time the server reads."))?;
            Ok(Some(at.strftime("%Y-%m-%dT%H:%M:%SZ").to_string()))
        }
    }
}

/// True when the time is given, reads, and is at or before `now`.
#[uniffi::export]
pub fn has_passed(time: Option<String>, now: i64) -> bool {
    time.and_then(|t| t.parse::<Timestamp>().ok())
        .is_some_and(|t| t.as_second() <= now)
}

/// The day after `today` ("YYYY-MM-DD", the phone's calendar): the earliest a date picker offers.
#[uniffi::export]
pub fn first_choosable_day(today: String) -> String {
    day(&today)
        .and_then(|d| add(d, 1))
        .map(|d| d.to_string())
        .unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn at(text: &str) -> i64 {
        text.parse::<Timestamp>().unwrap().as_second()
    }

    fn end(choice: EndChoice, today: &str) -> Option<String> {
        end_day(choice, today.to_string()).unwrap()
    }

    #[test]
    fn each_choice_ends_as_the_day_after_its_last_whole_day_begins() {
        assert_eq!(
            end(EndChoice::Tomorrow, "2026-12-14").as_deref(),
            Some("2026-12-16")
        );
        assert_eq!(
            end(EndChoice::Week, "2026-12-14").as_deref(),
            Some("2026-12-22")
        );
        assert_eq!(
            end(EndChoice::Days30, "2026-12-14").as_deref(),
            Some("2027-01-14")
        );
    }

    #[test]
    fn a_choice_can_cross_a_month_and_a_year() {
        assert_eq!(
            end(EndChoice::Days30, "2027-01-28").as_deref(),
            Some("2027-02-28")
        );
        assert_eq!(
            end(EndChoice::Week, "2026-12-28").as_deref(),
            Some("2027-01-05")
        );
        assert_eq!(
            end(EndChoice::Tomorrow, "2028-02-28").as_deref(),
            Some("2028-03-01")
        );
    }

    #[test]
    fn never_has_no_end() {
        assert_eq!(end(EndChoice::Never, "2026-12-14"), None);
    }

    #[test]
    fn a_date_must_be_a_real_day_after_today() {
        let today = "2026-12-14".to_string();
        let date = |d: &str| EndChoice::Date {
            date: d.to_string(),
        };
        assert_eq!(
            end_day(date("2026-12-15"), today.clone())
                .unwrap()
                .as_deref(),
            Some("2026-12-15")
        );
        assert!(end_day(date("2026-12-14"), today.clone()).is_err());
        assert!(end_day(date("2026-12-13"), today.clone()).is_err());
        assert!(end_day(date("2027-02-30"), today.clone()).is_err());
        assert!(end_day(date("tomorrow"), today.clone()).is_err());
        assert!(end_day(date("2027-1-5"), today).is_err());
    }

    #[test]
    fn today_must_be_a_date() {
        assert!(end_day(EndChoice::Week, "14 December".to_string()).is_err());
        assert!(end_day(EndChoice::Never, "".to_string()).is_err());
    }

    #[test]
    fn an_end_is_sent_as_a_utc_time_and_anything_else_is_refused() {
        assert_eq!(checked_end(None).unwrap(), None);
        assert_eq!(
            checked_end(Some("2027-01-14T08:00:00Z".into()))
                .unwrap()
                .as_deref(),
            Some("2027-01-14T08:00:00Z")
        );
        assert_eq!(
            checked_end(Some("2027-01-14T00:00:00-08:00".into()))
                .unwrap()
                .as_deref(),
            Some("2027-01-14T08:00:00Z")
        );
        assert!(checked_end(Some("2027-01-14".into())).is_err());
        assert!(checked_end(Some("soon".into())).is_err());
    }

    #[test]
    fn a_time_has_passed_from_its_exact_second() {
        let t = "2026-12-14T15:00:00Z".to_string();
        let now = at(&t);
        assert!(has_passed(Some(t.clone()), now));
        assert!(!has_passed(Some(t.clone()), now - 1));
        assert!(has_passed(Some(t), now + 1));
    }

    #[test]
    fn nothing_and_unreadable_text_have_not_passed() {
        assert!(!has_passed(None, i64::MAX));
        assert!(!has_passed(Some("soon".to_string()), i64::MAX));
    }

    #[test]
    fn the_first_choosable_day_is_the_day_after_today() {
        assert_eq!(first_choosable_day("2026-12-31".into()), "2027-01-01");
        assert_eq!(first_choosable_day("2026-12-14".into()), "2026-12-15");
        assert_eq!(first_choosable_day("never".into()), "");
    }
}
