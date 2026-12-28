//! The Rust core the fotela iOS and Android apps share. Everything exported
//! here reaches Kotlin and Swift through UniFFI; the apps share no UI code.
//!
//! What belongs here: the protocol, hashing, the upload state machine, the
//! changes-feed follower (survey §6 in the server repository). What does not:
//! anything that talks to the platform (photo library, background work, UI).

uniffi::setup_scaffolding!();

pub mod address;
pub mod arrived;
pub mod collect;
pub mod collections;
pub mod device;
pub mod ends;
pub mod faces;
pub mod family;
pub mod groups;
pub mod has;
pub mod hash;
pub mod layout;
pub mod ledger;
pub mod library;
pub mod ops;
pub mod photo_search;
pub mod review;
pub mod search;
pub mod server;
pub mod sharing;
pub mod sign_in;
pub mod upload;

/// What can go wrong in the core.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    #[error("{message}")]
    Io { message: String },
    #[error("{message}")]
    Invalid { message: String },
}

impl From<std::io::Error> for CoreError {
    fn from(e: std::io::Error) -> Self {
        Self::Io {
            message: e.to_string(),
        }
    }
}

/// The `/api/v1` versions this core speaks. A server lists its own in
/// `GET /api/v1`; the app uses the highest version both have.
#[uniffi::export]
pub fn api_versions() -> Vec<u32> {
    vec![1]
}

/// Whether `text` is a library slug as the server accepts one.
#[uniffi::export]
pub fn is_library_slug(text: String) -> bool {
    fotela_protocol::Slug::parse(&text).is_ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_core_speaks_version_1() {
        assert_eq!(api_versions(), vec![1]);
    }

    #[test]
    fn a_slug_is_checked_by_the_servers_own_rule() {
        assert!(is_library_slug("family".into()));
        assert!(!is_library_slug("Family".into()));
        assert!(!is_library_slug("system".into()));
    }
}
