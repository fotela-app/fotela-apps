//! The `has` route (the app contract, "Uploading"): the app sends the content hashes of its
//! files and the server says which it lacks. The platform sends the request; this builds the body
//! and reads the answer.

/// How many hashes one `has` request may carry.
const HAS_BATCH_LIMIT: usize = 1000;

/// `POST /api/v1/libraries/{slug}/has`: which of these content hashes the library lacks.
/// The path relative to the server's base address.
#[uniffi::export]
pub fn has_path(slug: String) -> Result<String, crate::CoreError> {
    let slug = fotela_protocol::Slug::parse(&slug).map_err(|e| crate::CoreError::Invalid {
        message: e.to_string(),
    })?;
    Ok(format!("api/v1/libraries/{slug}/has"))
}

/// How many hashes one `has` request may carry.
#[uniffi::export]
pub fn has_batch_limit() -> u32 {
    HAS_BATCH_LIMIT as u32
}

/// The request body: {"hashes": [...]}. Err when `hashes` is empty or longer than 1000.
#[uniffi::export]
pub fn has_request_body(hashes: Vec<String>) -> Result<String, crate::CoreError> {
    if hashes.is_empty() {
        return Err(crate::CoreError::Invalid {
            message: "a has request needs at least one hash".into(),
        });
    }
    if hashes.len() > HAS_BATCH_LIMIT {
        return Err(crate::CoreError::Invalid {
            message: format!("a has request takes at most {HAS_BATCH_LIMIT} hashes"),
        });
    }
    Ok(serde_json::json!({ "hashes": hashes }).to_string())
}

/// What the server says about the hashes of one `has` request.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct HasAnswer {
    /// Not in the library: upload these.
    pub missing: Vec<String>,
    /// Deleted for good by a person: never upload these (the server refuses them).
    pub purged: Vec<String>,
    /// In the trash: uploading brings them back out.
    pub trashed: Vec<String>,
    /// In the library, each with the asset that holds it. Empty from a server older than the
    /// feature word `found`.
    pub found: std::collections::HashMap<String, String>,
}

/// The JSON answer as the server writes it. An absent list is empty.
#[derive(serde::Deserialize)]
struct RawHasAnswer {
    #[serde(default)]
    missing: Vec<String>,
    #[serde(default)]
    purged: Vec<String>,
    #[serde(default)]
    trashed: Vec<String>,
    #[serde(default)]
    found: std::collections::HashMap<String, String>,
}

/// Reads `{"missing": [...], "purged": [...], "trashed": [...], "found": {...}}`; an absent list is
/// empty.
#[uniffi::export]
pub fn read_has_answer(json: String) -> Result<HasAnswer, crate::CoreError> {
    let raw: RawHasAnswer = serde_json::from_str(&json).map_err(|e| crate::CoreError::Invalid {
        message: e.to_string(),
    })?;
    Ok(HasAnswer {
        missing: raw.missing,
        purged: raw.purged,
        trashed: raw.trashed,
        found: raw.found,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_has_answer_lists_what_is_missing_purged_and_trashed_and_an_absent_list_is_empty() {
        let answer = read_has_answer(r#"{"missing":["aa","bb"],"trashed":["cc"]}"#.into()).unwrap();
        assert_eq!(
            answer,
            HasAnswer {
                missing: vec!["aa".into(), "bb".into()],
                purged: vec![],
                trashed: vec!["cc".into()],
                found: Default::default(),
            }
        );
        let empty = read_has_answer("{}".into()).unwrap();
        assert!(empty.missing.is_empty() && empty.purged.is_empty() && empty.trashed.is_empty());
    }

    #[test]
    fn a_has_answer_names_the_asset_of_each_hash_found() {
        let answer = read_has_answer(
            r#"{"missing":[],"purged":[],"trashed":[],"found":{"aa":"01A","bb":"01B"}}"#.into(),
        )
        .unwrap();
        assert_eq!(answer.found.get("aa").map(String::as_str), Some("01A"));
        assert_eq!(answer.found.len(), 2);
    }

    #[test]
    fn a_has_request_refuses_no_hashes_and_more_than_a_thousand() {
        assert!(has_request_body(vec![]).is_err());
        assert_eq!(
            has_request_body(vec!["aa".into()]).unwrap(),
            r#"{"hashes":["aa"]}"#
        );
        let full: Vec<String> = (0..1000).map(|i| format!("h{i}")).collect();
        assert!(has_request_body(full.clone()).is_ok());
        let mut over = full;
        over.push("one more".into());
        assert!(has_request_body(over).is_err());
        assert_eq!(has_batch_limit(), 1000);
    }

    #[test]
    fn a_path_refuses_a_slug_the_server_would_refuse() {
        assert_eq!(
            has_path("family".into()).unwrap(),
            "api/v1/libraries/family/has"
        );
        assert!(has_path("Family".into()).is_err());
    }
}
