//! When the open app reads the library again because photos this phone sent have arrived there.
//!
//! The screens read the library when something is changed in the app or the person asks. Nothing
//! tells them of what sync has sent, so the app asks here every few seconds. A read makes the
//! screens draw again, so during a long sync there are few: soon after the first photo, for a
//! library that was empty, then every five minutes, and once when sending ends.

const FIRST_MS: i64 = 10_000;
const LATER_MS: i64 = 300_000;

/// What was seen up to now. Start with an empty one whenever the library was just read.
#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct Arrivals {
    /// How many had arrived when the library was last read; none before the first look.
    pub read: Option<u64>,
    /// When a photo was first seen that arrived after that.
    pub since_ms: Option<i64>,
    /// Whether the library was read since sending began.
    pub under_way: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ArrivalsLook {
    /// For the next look.
    pub seen: Arrivals,
    /// Read the library now.
    pub read_now: bool,
}

/// One look. `arrived` counts what this phone knows to be on the server; it may start anywhere, and
/// fewer than before (another account) is a new start. `now_ms` is a clock that only goes forward.
#[uniffi::export]
pub fn look_at_arrivals(seen: Arrivals, arrived: u64, sending: bool, now_ms: i64) -> ArrivalsLook {
    let wait = |seen| ArrivalsLook {
        seen,
        read_now: false,
    };
    let under_way = sending && seen.under_way;
    match seen.read {
        Some(read) if arrived > read => {
            let since = seen.since_ms.unwrap_or(now_ms);
            let pace = if under_way { LATER_MS } else { FIRST_MS };
            if sending && now_ms - since < pace {
                return wait(Arrivals {
                    read: Some(read),
                    since_ms: Some(since),
                    under_way,
                });
            }
            ArrivalsLook {
                seen: Arrivals {
                    read: Some(arrived),
                    since_ms: None,
                    under_way: sending,
                },
                read_now: true,
            }
        }
        _ => wait(Arrivals {
            read: Some(arrived),
            since_ms: None,
            under_way,
        }),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Looks every 5 seconds at what `arrived` says for each second; the seconds of the reads.
    fn reads(
        seconds: i64,
        arrived: impl Fn(i64) -> u64,
        sending: impl Fn(i64) -> bool,
    ) -> Vec<i64> {
        let mut seen = Arrivals::default();
        let mut at = vec![];
        for s in (0..=seconds).step_by(5) {
            let look = look_at_arrivals(seen, arrived(s), sending(s), s * 1000);
            if look.read_now {
                at.push(s);
            }
            seen = look.seen;
        }
        at
    }

    #[test]
    fn what_was_on_the_server_at_the_first_look_is_no_reason_to_read() {
        assert!(reads(1000, |_| 500, |_| false).is_empty());
        assert!(reads(1000, |_| 500, |_| true).is_empty());
    }

    #[test]
    fn a_photo_sent_between_two_looks_is_read_at_the_next_one() {
        assert_eq!(reads(60, |s| u64::from(s >= 20), |_| false), [20]);
    }

    #[test]
    fn a_long_sync_is_read_soon_then_every_five_minutes_and_when_it_ends() {
        let sent = |s: i64| s.min(1000) as u64;
        assert_eq!(reads(1200, sent, |s| s < 1000), [15, 320, 625, 930, 1000]);
    }

    #[test]
    fn a_sync_that_sends_nothing_more_is_not_read_again() {
        assert_eq!(reads(2000, |s| u64::from(s >= 20), |_| true), [30]);
    }

    #[test]
    fn another_account_with_fewer_photos_is_a_new_start() {
        assert_eq!(
            reads(
                100,
                |s| if s < 50 { 9 } else { 2 + u64::from(s >= 80) },
                |_| false
            ),
            [80]
        );
    }
}
