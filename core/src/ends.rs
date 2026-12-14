//! When something ends: the choices of a collect link and of an account's end date, turned into
//! the UTC time the server reads (`YYYY-MM-DDTHH:MM:SSZ`).

use crate::CoreError;
use jiff::{Span, Timestamp, civil::Date, tz::Offset};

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

/// The day `now` falls on, in UTC.
fn today(now: i64) -> Result<Date, CoreError> {
    let at = Timestamp::from_second(now).map_err(|_| invalid("That time is out of range."))?;
    Ok(Offset::UTC.to_datetime(at).date())
}

fn midnight(day: Date) -> String {
    format!("{day}T00:00:00Z")
}

/// The 00:00:00 UTC that starts the day after `now`, `days` days later.
fn after_next_midnight(now: i64, days: i64) -> Result<String, CoreError> {
    let day = today(now)?
        .checked_add(Span::new().days(days + 1))
        .map_err(|_| invalid("That date is out of range."))?;
    Ok(midnight(day))
}

/// The time the server wants for a choice: `None` for never.
#[uniffi::export]
pub fn end_time(choice: EndChoice, now: i64) -> Result<Option<String>, CoreError> {
    match choice {
        EndChoice::Tomorrow => after_next_midnight(now, 1).map(Some),
        EndChoice::Week => after_next_midnight(now, 7).map(Some),
        EndChoice::Days30 => after_next_midnight(now, 30).map(Some),
        EndChoice::Never => Ok(None),
        EndChoice::Date { date } => {
            let day: Date = date.parse().map_err(|_| {
                invalid("Write the date as year-month-day, for example 2027-01-31.")
            })?;
            if date.len() != 10 {
                return Err(invalid(
                    "Write the date as year-month-day, for example 2027-01-31.",
                ));
            }
            if day <= today(now)? {
                return Err(invalid("Choose a day after today."));
            }
            Ok(Some(midnight(day)))
        }
    }
}

/// True when the time is given, reads, and is at or before `now`.
#[uniffi::export]
pub fn has_passed(time: Option<String>, now: i64) -> bool {
    time.and_then(|t| t.parse::<Timestamp>().ok())
        .is_some_and(|t| t.as_second() <= now)
}

/// Tomorrow's date in UTC, "YYYY-MM-DD": the earliest day a date picker offers.
#[uniffi::export]
pub fn first_choosable_date(now: i64) -> String {
    match today(now).and_then(|d| {
        d.checked_add(Span::new().days(1))
            .map_err(|_| invalid("That date is out of range."))
    }) {
        Ok(day) => day.to_string(),
        Err(_) => String::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn at(text: &str) -> i64 {
        text.parse::<Timestamp>().unwrap().as_second()
    }

    #[test]
    fn each_choice_ends_at_a_midnight_after_the_next_one() {
        let now = at("2026-12-14T15:00:00Z");
        assert_eq!(
            end_time(EndChoice::Tomorrow, now).unwrap().as_deref(),
            Some("2026-12-16T00:00:00Z")
        );
        assert_eq!(
            end_time(EndChoice::Week, now).unwrap().as_deref(),
            Some("2026-12-22T00:00:00Z")
        );
        assert_eq!(
            end_time(EndChoice::Days30, now).unwrap().as_deref(),
            Some("2027-01-14T00:00:00Z")
        );
    }

    #[test]
    fn a_choice_can_cross_a_month_and_a_year() {
        assert_eq!(
            end_time(EndChoice::Days30, at("2027-01-28T23:59:59Z"))
                .unwrap()
                .as_deref(),
            Some("2027-02-28T00:00:00Z")
        );
        assert_eq!(
            end_time(EndChoice::Week, at("2026-12-28T10:00:00Z"))
                .unwrap()
                .as_deref(),
            Some("2027-01-05T00:00:00Z")
        );
    }

    #[test]
    fn never_has_no_end() {
        assert_eq!(end_time(EndChoice::Never, 0).unwrap(), None);
    }

    #[test]
    fn a_date_must_be_a_real_day_after_today() {
        let now = at("2026-12-14T15:00:00Z");
        let date = |d: &str| EndChoice::Date {
            date: d.to_string(),
        };
        assert_eq!(
            end_time(date("2026-12-15"), now).unwrap().as_deref(),
            Some("2026-12-15T00:00:00Z")
        );
        assert!(end_time(date("2026-12-14"), now).is_err());
        assert!(end_time(date("2026-12-13"), now).is_err());
        assert!(end_time(date("2027-02-30"), now).is_err());
        assert!(end_time(date("tomorrow"), now).is_err());
        assert!(end_time(date("2027-1-5"), now).is_err());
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
    fn the_first_choosable_date_is_tomorrow_in_utc() {
        assert_eq!(
            first_choosable_date(at("2026-12-31T23:59:59Z")),
            "2027-01-01"
        );
        assert_eq!(
            first_choosable_date(at("2026-12-14T00:00:00Z")),
            "2026-12-15"
        );
    }
}
