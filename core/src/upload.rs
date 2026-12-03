//! One upload request and the server's answer to it (the app contract, "Uploading"). The
//! platform sends the request; this decides what goes in it and what the answer means.

use std::collections::HashMap;

/// One request header.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Header {
    pub name: String,
    pub value: String,
}

/// The path of the upload route of a library, relative to the server's base address.
#[uniffi::export]
pub fn upload_path(slug: String) -> Result<String, crate::CoreError> {
    let slug = fotela_protocol::Slug::parse(&slug).map_err(|e| crate::CoreError::Invalid {
        message: e.to_string(),
    })?;
    Ok(format!("api/v1/libraries/{slug}/uploads"))
}

/// The headers of one upload besides `Authorization` and `Content-Length`: `Fotela-Name`, and
/// for one half of a Live Photo `Fotela-Group` and `Fotela-Parts`. `group` is any text that is
/// the same for both halves, such as the photo's identifier on the phone.
#[uniffi::export]
pub fn upload_headers(file_name: String, group: Option<String>) -> Vec<Header> {
    let mut headers = vec![Header {
        name: "Fotela-Name".into(),
        value: encode_name(&file_name),
    }];
    if let Some(group) = group {
        headers.push(Header {
            name: "Fotela-Group".into(),
            value: group_key(&group),
        });
        headers.push(Header {
            name: "Fotela-Parts".into(),
            value: "2".into(),
        });
    }
    headers
}

/// `Fotela-Name`: the file name the server accepts (1 to 255 bytes, no `/`, `\` or control
/// character), percent-encoded. A name it would refuse is mended, not refused: the photo matters
/// more than its name.
pub(crate) fn encode_name(name: &str) -> String {
    let mended: String = name
        .chars()
        .map(|c| {
            if c == '/' || c == '\\' || c.is_control() {
                '_'
            } else {
                c
            }
        })
        .collect();
    let mut cut = mended.as_str();
    while cut.len() > 255 {
        let mut end = 255;
        while !cut.is_char_boundary(end) {
            end -= 1;
        }
        cut = &cut[..end];
    }
    let cut = if cut.is_empty() { "unnamed" } else { cut };
    let mut out = String::with_capacity(cut.len());
    for b in cut.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'.' | b'_' | b'~') {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

/// `Fotela-Group`: 1 to 64 of `A-Z a-z 0-9 . _ -`.
pub(crate) fn group_key(text: &str) -> String {
    let key: String = text
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') {
                c
            } else {
                '_'
            }
        })
        .take(64)
        .collect();
    if key.is_empty() { "_".into() } else { key }
}

/// The server's `Fotela-Outcome`.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum Outcome {
    /// A new asset.
    Imported,
    /// Already in the library.
    Duplicate,
    /// Half of a Live Photo, waiting for the other half.
    Held,
    /// Not a picture or video, or content deleted for good: never send it again.
    Skipped,
    /// The bytes did not match `Fotela-Content-Hash`.
    HashMismatch,
    /// A newer request on the same upload took it over.
    TakenOver,
    /// The import failed on the server.
    Failed,
    /// A word this version does not know. It means what the request's status means.
    Other { word: String },
    /// No `Fotela-Outcome` at all: the answer did not come from fotela's upload route, or the
    /// platform could not read it.
    Missing,
}

/// What an upload's response headers say.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct UploadAnswer {
    pub outcome: Outcome,
    /// `Fotela-Asset`, when there is an asset.
    pub asset_id: Option<String>,
    /// `Fotela-Code`, which the server sends on every error answer: the same word as the `code`
    /// of the JSON body, such as `log_in`, `skipped` or `busy`.
    pub code: Option<String>,
}

/// Reads `Fotela-Outcome`, `Fotela-Asset` and `Fotela-Code` from response headers, whatever their case.
#[uniffi::export]
pub fn read_upload_answer(headers: HashMap<String, String>) -> UploadAnswer {
    let get = |name: &str| {
        headers
            .iter()
            .find(|(k, _)| k.eq_ignore_ascii_case(name))
            .map(|(_, v)| v.trim().to_owned())
    };
    UploadAnswer {
        outcome: get("fotela-outcome").map_or(Outcome::Missing, |w| outcome(&w)),
        asset_id: get("fotela-asset"),
        code: get("fotela-code"),
    }
}

/// Whether an error code says the server no longer accepts this device's token: log in again.
#[uniffi::export]
pub fn code_needs_login(code: Option<String>) -> bool {
    code.as_deref() == Some("log_in")
}

pub(crate) fn outcome(word: &str) -> Outcome {
    match word {
        "imported" => Outcome::Imported,
        "duplicate" => Outcome::Duplicate,
        "held" => Outcome::Held,
        "skipped" => Outcome::Skipped,
        "hash-mismatch" => Outcome::HashMismatch,
        "taken-over" => Outcome::TakenOver,
        "failed" => Outcome::Failed,
        other => Outcome::Other {
            word: other.to_owned(),
        },
    }
}

/// Whether the server has the file after this answer (a held half counts: the server keeps it
/// and imports it alone after 24 hours if its partner never comes).
#[uniffi::export]
pub fn outcome_is_on_server(outcome: Outcome) -> bool {
    matches!(
        outcome,
        Outcome::Imported | Outcome::Duplicate | Outcome::Held
    )
}

/// Whether sending the same file again can never succeed.
#[uniffi::export]
pub fn outcome_is_refused(outcome: Outcome) -> bool {
    matches!(outcome, Outcome::Skipped)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The server's own check (`crates/fotela/src/upload.rs`, `file_name`), written again here.
    fn server_accepts_name(raw: &str) -> bool {
        let bytes = raw.as_bytes();
        let mut out = Vec::new();
        let mut i = 0;
        while i < bytes.len() {
            if bytes[i] == b'%' {
                let Some(pair) = raw.get(i + 1..i + 3) else {
                    return false;
                };
                let Ok(b) = u8::from_str_radix(pair, 16) else {
                    return false;
                };
                out.push(b);
                i += 3;
            } else {
                out.push(bytes[i]);
                i += 1;
            }
        }
        let Ok(name) = String::from_utf8(out) else {
            return false;
        };
        !name.is_empty()
            && name.len() <= 255
            && !name.contains(['/', '\\'])
            && !name.chars().any(char::is_control)
    }

    fn decode(raw: &str) -> String {
        let mut out = Vec::new();
        let b = raw.as_bytes();
        let mut i = 0;
        while i < b.len() {
            if b[i] == b'%' {
                out.push(u8::from_str_radix(&raw[i + 1..i + 3], 16).unwrap());
                i += 3;
            } else {
                out.push(b[i]);
                i += 1;
            }
        }
        String::from_utf8(out).unwrap()
    }

    #[test]
    fn a_file_name_survives_the_encoding_unchanged_when_the_server_would_accept_it() {
        for name in [
            "IMG_0441.HEIC",
            "Été à Zürich 2026.jpg",
            "照片 (1).png",
            "a%20b+c.mov",
            "100%.jpg",
        ] {
            let encoded = encode_name(name);
            assert!(server_accepts_name(&encoded), "{name} -> {encoded}");
            assert_eq!(decode(&encoded), name);
            assert!(encoded.is_ascii());
        }
    }

    #[test]
    fn a_file_name_the_server_would_refuse_is_mended_into_one_it_accepts() {
        let long = "é".repeat(200) + ".jpg";
        for name in [
            "",
            "a/b.jpg",
            "a\\b.jpg",
            "tab\there.jpg",
            "line\nbreak.jpg",
            long.as_str(),
        ] {
            let encoded = encode_name(name);
            assert!(server_accepts_name(&encoded), "{name:?} -> {encoded}");
        }
        assert_eq!(decode(&encode_name("a/b.jpg")), "a_b.jpg");
        assert_eq!(decode(&encode_name("")), "unnamed");
        assert!(decode(&encode_name(&long)).len() <= 255);
    }

    #[test]
    fn a_group_key_keeps_to_the_servers_alphabet_and_length() {
        let key = group_key("1C975BB0-269A-4776-9D41-5FB7A8623416/L0/001");
        assert_eq!(key, "1C975BB0-269A-4776-9D41-5FB7A8623416_L0_001");
        let long = group_key(&"x".repeat(100));
        assert_eq!(long.len(), 64);
        assert_eq!(group_key(""), "_");
        assert!(
            group_key("ü/ß ")
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'_' | b'-'))
        );
    }

    #[test]
    fn a_live_photo_half_carries_its_group_and_two_parts_and_a_single_file_does_not() {
        let single = upload_headers("a.jpg".into(), None);
        assert_eq!(
            single,
            vec![Header {
                name: "Fotela-Name".into(),
                value: "a.jpg".into()
            }]
        );
        let half = upload_headers("IMG_1.MOV".into(), Some("ID/L0/001".into()));
        assert_eq!(
            half[1],
            Header {
                name: "Fotela-Group".into(),
                value: "ID_L0_001".into()
            }
        );
        assert_eq!(
            half[2],
            Header {
                name: "Fotela-Parts".into(),
                value: "2".into()
            }
        );
    }

    #[test]
    fn the_upload_path_uses_the_servers_slug_rule() {
        assert_eq!(
            upload_path("phone".into()).unwrap(),
            "api/v1/libraries/phone/uploads"
        );
        assert!(upload_path("../x".into()).is_err());
    }

    #[test]
    fn the_answer_is_read_from_headers_in_any_case() {
        let answer = read_upload_answer(HashMap::from([
            ("fotela-outcome".to_owned(), "imported".to_owned()),
            (
                "Fotela-Asset".to_owned(),
                "01M8X912CFQ49BC9DH5TVAE6HB".to_owned(),
            ),
        ]));
        assert_eq!(
            answer,
            UploadAnswer {
                outcome: Outcome::Imported,
                asset_id: Some("01M8X912CFQ49BC9DH5TVAE6HB".into()),
                code: None
            }
        );
        assert_eq!(read_upload_answer(HashMap::new()).outcome, Outcome::Missing);
    }

    #[test]
    fn the_code_of_an_error_answer_is_read_from_fotela_code_whatever_its_case() {
        for name in ["Fotela-Code", "fotela-code", "FOTELA-CODE"] {
            let answer =
                read_upload_answer(HashMap::from([(name.to_owned(), " log_in ".to_owned())]));
            assert_eq!(answer.code.as_deref(), Some("log_in"), "{name}");
            assert!(code_needs_login(answer.code));
        }
        assert_eq!(read_upload_answer(HashMap::new()).code, None);
        assert!(!code_needs_login(None));
        assert!(!code_needs_login(Some("skipped".into())));
        assert!(!code_needs_login(Some("busy".into())));
    }

    #[test]
    fn every_outcome_word_of_the_contract_is_known_and_an_unknown_one_is_kept() {
        for (word, known) in [
            ("imported", Outcome::Imported),
            ("duplicate", Outcome::Duplicate),
            ("held", Outcome::Held),
            ("skipped", Outcome::Skipped),
            ("hash-mismatch", Outcome::HashMismatch),
            ("taken-over", Outcome::TakenOver),
            ("failed", Outcome::Failed),
        ] {
            assert_eq!(outcome(word), known);
        }
        assert_eq!(
            outcome("queued"),
            Outcome::Other {
                word: "queued".into()
            }
        );
    }

    #[test]
    fn only_imported_duplicate_and_held_mean_the_server_has_the_file() {
        assert!(outcome_is_on_server(Outcome::Imported));
        assert!(outcome_is_on_server(Outcome::Duplicate));
        assert!(outcome_is_on_server(Outcome::Held));
        for o in [
            Outcome::Skipped,
            Outcome::HashMismatch,
            Outcome::TakenOver,
            Outcome::Failed,
            Outcome::Missing,
        ] {
            assert!(!outcome_is_on_server(o.clone()), "{o:?}");
        }
        assert!(outcome_is_refused(Outcome::Skipped));
        assert!(!outcome_is_refused(Outcome::Failed));
    }
}
