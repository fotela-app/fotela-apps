//! Changing things (the app contract, "Changing things"): the bodies of `/ops` and `/batch`.

use crate::CoreError;
use crate::library::{read, slug_text};
use fotela_protocol::Op;
use serde_json::{Value, json};

/// The most assets one `/batch` change takes.
const BATCH_MAX: usize = 1000;

/// One change a person makes, as the app names it.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum Change {
    TagAdd {
        assets: Vec<String>,
        tag: String,
    },
    TagRemove {
        assets: Vec<String>,
        tag: String,
    },
    FavoriteSet {
        assets: Vec<String>,
        value: bool,
    },
    AlbumCreate {
        album_id: String,
        title: String,
    },
    AlbumRename {
        album_id: String,
        title: String,
    },
    AlbumDelete {
        album_id: String,
    },
    AlbumAdd {
        album_id: String,
        assets: Vec<String>,
    },
    AlbumRemove {
        album_id: String,
        assets: Vec<String>,
    },
    AlbumShare {
        album_id: String,
        shared: bool,
    },
    AlbumGrant {
        album_id: String,
        account_id: String,
    },
    AlbumRevoke {
        album_id: String,
        account_id: String,
    },
    SetTitle {
        asset: String,
        title: String,
    },
    ClearTitle {
        asset: String,
    },
    SetCaptured {
        asset: String,
        local: String,
        offset_min: Option<i32>,
    },
    Trash {
        assets: Vec<String>,
    },
    Restore {
        assets: Vec<String>,
    },
}

/// What the server answered.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ChangeAnswer {
    pub op_id: String,
    pub seq: Option<u64>,
    pub duplicate: bool,
    pub left_out: Vec<String>,
}

#[derive(serde::Deserialize)]
struct RawAnswer {
    op_id: String,
    #[serde(default)]
    seq: Option<u64>,
    #[serde(default)]
    duplicate: bool,
    #[serde(default)]
    left_out: Vec<String>,
}

fn invalid(message: impl Into<String>) -> CoreError {
    CoreError::Invalid {
        message: message.into(),
    }
}

/// A new op id: the ULID of `now_ms` (milliseconds since 1970, low 48 bits) and `random`
/// (exactly 10 bytes, the low 80 bits, big-endian). Err when `random` is not 10 bytes.
#[uniffi::export]
pub fn new_op_id(now_ms: u64, random: Vec<u8>) -> Result<String, CoreError> {
    let random: [u8; 10] = random
        .try_into()
        .map_err(|_| invalid("an op id needs exactly 10 random bytes"))?;
    let mut low = [0u8; 16];
    low[6..].copy_from_slice(&random);
    let value = ((now_ms as u128 & 0xFFFF_FFFF_FFFF) << 80) | u128::from_be_bytes(low);
    Ok(fotela_protocol::ids::ulid_string(value))
}

fn assets_of(change: &Change) -> Option<&Vec<String>> {
    match change {
        Change::TagAdd { assets, .. }
        | Change::TagRemove { assets, .. }
        | Change::FavoriteSet { assets, .. }
        | Change::AlbumAdd { assets, .. }
        | Change::AlbumRemove { assets, .. }
        | Change::Trash { assets }
        | Change::Restore { assets } => Some(assets),
        _ => None,
    }
}

/// Whether the change is a list operation (goes to `/batch`).
#[uniffi::export]
pub fn is_list_change(change: Change) -> bool {
    assets_of(&change).is_some()
}

/// The route for this change: `/batch` for a list change, `/ops` otherwise. Err for a bad slug.
#[uniffi::export]
pub fn change_path(slug: String, change: Change) -> Result<String, CoreError> {
    let slug = slug_text(&slug)?;
    let route = if is_list_change(change) {
        "batch"
    } else {
        "ops"
    };
    Ok(format!("api/v1/libraries/{slug}/{route}"))
}

/// A list change with more than 1,000 assets split into changes of at most 1,000 each, in order
/// (each needs its own op id). Any other change, or a list of 1,000 or fewer: a one-element Vec.
#[uniffi::export]
pub fn split_change(change: Change) -> Vec<Change> {
    let Some(assets) = assets_of(&change) else {
        return vec![change];
    };
    if assets.len() <= BATCH_MAX {
        return vec![change];
    }
    assets
        .chunks(BATCH_MAX)
        .map(|chunk| with_assets(&change, chunk.to_vec()))
        .collect()
}

fn with_assets(change: &Change, assets: Vec<String>) -> Change {
    match change.clone() {
        Change::TagAdd { tag, .. } => Change::TagAdd { assets, tag },
        Change::TagRemove { tag, .. } => Change::TagRemove { assets, tag },
        Change::FavoriteSet { value, .. } => Change::FavoriteSet { assets, value },
        Change::AlbumAdd { album_id, .. } => Change::AlbumAdd { album_id, assets },
        Change::AlbumRemove { album_id, .. } => Change::AlbumRemove { album_id, assets },
        Change::Trash { .. } => Change::Trash { assets },
        Change::Restore { .. } => Change::Restore { assets },
        other => other,
    }
}

fn check_tag(tag: &str) -> Result<String, CoreError> {
    let tag = tag.trim();
    if tag.is_empty() {
        return Err(invalid("a tag is empty"));
    }
    Ok(tag.to_string())
}

fn check_title(title: &str) -> Result<String, CoreError> {
    let title = title.trim();
    if title.is_empty() {
        return Err(invalid("a title is empty"));
    }
    Ok(title.to_string())
}

fn check_album_id(album_id: &str) -> Result<String, CoreError> {
    let fine = (1..=64).contains(&album_id.len())
        && album_id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-');
    if !fine {
        return Err(invalid("an album id is 1 to 64 of A-Z a-z 0-9 _ -"));
    }
    Ok(album_id.to_string())
}

fn check_assets(assets: &[String]) -> Result<Vec<String>, CoreError> {
    if assets.is_empty() {
        return Err(invalid("a list change names no assets"));
    }
    if assets.len() > BATCH_MAX {
        return Err(invalid("a list change takes at most 1000 assets"));
    }
    Ok(assets.to_vec())
}

fn check_local(local: &str) -> Result<(), CoreError> {
    let b = local.as_bytes();
    let fine = b.len() == 19
        && b.iter().enumerate().all(|(i, c)| match i {
            4 | 7 => *c == b'-',
            10 => *c == b'T',
            13 | 16 => *c == b':',
            _ => c.is_ascii_digit(),
        });
    if !fine {
        return Err(invalid("a capture time is YYYY-MM-DDTHH:MM:SS"));
    }
    Ok(())
}

fn to_op(change: Change) -> Result<Op, CoreError> {
    Ok(match change {
        Change::TagAdd { assets, tag } => Op::TagAdd {
            assets: check_assets(&assets)?,
            tag: check_tag(&tag)?,
        },
        Change::TagRemove { assets, tag } => Op::TagRemove {
            assets: check_assets(&assets)?,
            tag: check_tag(&tag)?,
        },
        Change::FavoriteSet { assets, value } => Op::FavoriteSet {
            assets: check_assets(&assets)?,
            value,
        },
        Change::AlbumCreate { album_id, title } => Op::AlbumCreate {
            album_id: check_album_id(&album_id)?,
            title: check_title(&title)?,
        },
        Change::AlbumRename { album_id, title } => Op::AlbumRename {
            album_id: check_album_id(&album_id)?,
            title: check_title(&title)?,
        },
        Change::AlbumDelete { album_id } => Op::AlbumDelete {
            album_id: check_album_id(&album_id)?,
        },
        Change::AlbumAdd { album_id, assets } => Op::AlbumAdd {
            album_id: check_album_id(&album_id)?,
            assets: check_assets(&assets)?,
        },
        Change::AlbumRemove { album_id, assets } => Op::AlbumRemove {
            album_id: check_album_id(&album_id)?,
            assets: check_assets(&assets)?,
        },
        Change::AlbumShare { album_id, shared } => Op::AlbumShare {
            album_id: check_album_id(&album_id)?,
            shared,
        },
        Change::AlbumGrant {
            album_id,
            account_id,
        } => Op::AlbumGrant {
            album_id: check_album_id(&album_id)?,
            account_id,
            level: "reader".to_string(),
        },
        Change::AlbumRevoke {
            album_id,
            account_id,
        } => Op::AlbumRevoke {
            album_id: check_album_id(&album_id)?,
            account_id,
        },
        Change::SetTitle { asset, title } => Op::FieldSet {
            asset,
            name: "title".to_string(),
            value: Value::String(check_title(&title)?),
        },
        Change::ClearTitle { asset } => Op::FieldClear {
            asset,
            name: "title".to_string(),
        },
        Change::SetCaptured {
            asset,
            local,
            offset_min,
        } => {
            check_local(&local)?;
            let mut value = json!({ "local": local });
            if let Some(offset) = offset_min {
                if !(-1080..=1080).contains(&offset) {
                    return Err(invalid("offset_min is outside -1080..=1080"));
                }
                value["offset_min"] = json!(offset);
            }
            Op::FieldSet {
                asset,
                name: "captured".to_string(),
                value,
            }
        }
        Change::Trash { assets } => Op::AssetTrash {
            assets: check_assets(&assets)?,
        },
        Change::Restore { assets } => Op::AssetRestore {
            assets: check_assets(&assets)?,
        },
    })
}

/// The JSON body `{"op_id","op","args"}`. Err (Invalid) for an op id that is not a ULID, a list
/// change with no assets or more than 1,000, an empty tag or title, a bad album id, a bad
/// capture time or offset. Tags and titles are sent trimmed.
#[uniffi::export]
pub fn change_body(op_id: String, change: Change) -> Result<String, CoreError> {
    if !fotela_protocol::ids::is_ulid(&op_id) {
        return Err(invalid("an op id is a ULID"));
    }
    let op = to_op(change)?;
    Ok(json!({"op_id": op_id, "op": op.name(), "args": op.args()}).to_string())
}

/// Reads the answer of `/ops` or `/batch`.
#[uniffi::export]
pub fn read_change_answer(json: String) -> Result<ChangeAnswer, CoreError> {
    let raw: RawAnswer = read(&json)?;
    Ok(ChangeAnswer {
        op_id: raw.op_id,
        seq: raw.seq,
        duplicate: raw.duplicate,
        left_out: raw.left_out,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const ID: &str = "01J0000000000000000000000A";

    fn ids(n: usize) -> Vec<String> {
        (0..n).map(|i| format!("a{i}")).collect()
    }

    fn every_change() -> Vec<Change> {
        let assets = ids(2);
        vec![
            Change::TagAdd {
                assets: assets.clone(),
                tag: "x".into(),
            },
            Change::TagRemove {
                assets: assets.clone(),
                tag: "x".into(),
            },
            Change::FavoriteSet {
                assets: assets.clone(),
                value: true,
            },
            Change::AlbumCreate {
                album_id: "al_1".into(),
                title: "T".into(),
            },
            Change::AlbumRename {
                album_id: "al_1".into(),
                title: "T".into(),
            },
            Change::AlbumDelete {
                album_id: "al_1".into(),
            },
            Change::AlbumAdd {
                album_id: "al_1".into(),
                assets: assets.clone(),
            },
            Change::AlbumRemove {
                album_id: "al_1".into(),
                assets: assets.clone(),
            },
            Change::AlbumShare {
                album_id: "al_1".into(),
                shared: true,
            },
            Change::AlbumGrant {
                album_id: "al_1".into(),
                account_id: "acc".into(),
            },
            Change::AlbumRevoke {
                album_id: "al_1".into(),
                account_id: "acc".into(),
            },
            Change::SetTitle {
                asset: "a0".into(),
                title: "T".into(),
            },
            Change::ClearTitle { asset: "a0".into() },
            Change::SetCaptured {
                asset: "a0".into(),
                local: "2024-05-06T07:08:09".into(),
                offset_min: Some(120),
            },
            Change::SetCaptured {
                asset: "a0".into(),
                local: "2024-05-06T07:08:09".into(),
                offset_min: None,
            },
            Change::Trash {
                assets: assets.clone(),
            },
            Change::Restore { assets },
        ]
    }

    #[test]
    fn an_op_id_is_a_ulid_whose_first_ten_characters_encode_the_time() {
        assert_eq!(new_op_id(0, vec![0; 10]).unwrap(), "0".repeat(26));
        let a = new_op_id(1_700_000_000_000, vec![1; 10]).unwrap();
        let b = new_op_id(1_700_000_000_000, vec![2; 10]).unwrap();
        assert!(fotela_protocol::ids::is_ulid(&a));
        assert_eq!(a[..10], b[..10]);
        assert_ne!(a, b);
        assert!(new_op_id(0, vec![0; 9]).is_err());
    }

    #[test]
    fn every_body_is_exactly_what_the_servers_parser_reads() {
        for change in every_change() {
            let body = change_body(ID.into(), change.clone()).unwrap();
            let v: Value = serde_json::from_str(&body).unwrap();
            assert_eq!(v["op_id"], ID);
            let op = v["op"].as_str().unwrap();
            let parsed = Op::parse(op, &v["args"]);
            assert!(matches!(parsed, Ok(Some(_))), "{change:?} gave {body}");
        }
    }

    #[test]
    fn list_changes_go_to_batch_and_the_rest_to_ops() {
        for change in every_change() {
            let list = assets_of(&change).is_some();
            assert_eq!(is_list_change(change.clone()), list);
            let path = change_path("main".into(), change).unwrap();
            let route = if list { "batch" } else { "ops" };
            assert_eq!(path, format!("api/v1/libraries/main/{route}"));
        }
        assert!(change_path("Bad Slug".into(), Change::Trash { assets: ids(1) }).is_err());
    }

    #[test]
    fn a_list_of_2500_assets_splits_into_1000_1000_and_500_in_order() {
        let parts = split_change(Change::Trash { assets: ids(2500) });
        let sizes: Vec<usize> = parts.iter().map(|p| assets_of(p).unwrap().len()).collect();
        assert_eq!(sizes, vec![1000, 1000, 500]);
        assert_eq!(assets_of(&parts[1]).unwrap()[0], "a1000");
        let one = Change::FavoriteSet {
            assets: ids(1000),
            value: true,
        };
        assert_eq!(split_change(one.clone()), vec![one]);
        let other = Change::ClearTitle { asset: "a".into() };
        assert_eq!(split_change(other.clone()), vec![other]);
    }

    #[test]
    fn a_tag_is_sent_trimmed_and_an_empty_one_is_refused() {
        let body = change_body(
            ID.into(),
            Change::TagAdd {
                assets: ids(1),
                tag: "  Dog ".into(),
            },
        )
        .unwrap();
        let v: Value = serde_json::from_str(&body).unwrap();
        assert_eq!(v["args"]["tag"], "Dog");
        let empty = change_body(
            ID.into(),
            Change::TagAdd {
                assets: ids(1),
                tag: "  ".into(),
            },
        );
        assert!(empty.is_err());
    }

    #[test]
    fn a_capture_time_leaves_out_the_offset_when_it_is_not_known() {
        let change = |offset_min| Change::SetCaptured {
            asset: "a".into(),
            local: "2024-05-06T07:08:09".into(),
            offset_min,
        };
        let v: Value =
            serde_json::from_str(&change_body(ID.into(), change(None)).unwrap()).unwrap();
        assert!(v["args"]["value"].get("offset_min").is_none());
        assert_eq!(v["args"]["value"]["local"], "2024-05-06T07:08:09");
        let v: Value =
            serde_json::from_str(&change_body(ID.into(), change(Some(-90))).unwrap()).unwrap();
        assert_eq!(v["args"]["value"]["offset_min"], -90);
        assert!(change_body(ID.into(), change(Some(1081))).is_err());
    }

    #[test]
    fn a_bad_op_id_capture_time_or_list_is_refused() {
        let trash = Change::Trash { assets: ids(1) };
        assert!(change_body("nope".into(), trash).is_err());
        assert!(change_body(ID.into(), Change::Trash { assets: vec![] }).is_err());
        assert!(change_body(ID.into(), Change::Trash { assets: ids(1001) }).is_err());
        let bad = Change::SetCaptured {
            asset: "a".into(),
            local: "2024-05-06 07:08:09".into(),
            offset_min: None,
        };
        assert!(change_body(ID.into(), bad).is_err());
        assert!(
            change_body(
                ID.into(),
                Change::SetTitle {
                    asset: "a".into(),
                    title: " ".into()
                }
            )
            .is_err()
        );
    }

    #[test]
    fn an_album_id_outside_the_allowed_characters_is_refused() {
        for bad in ["", "a b", "é", "a/b", &"x".repeat(65)] {
            let change = Change::AlbumDelete {
                album_id: bad.into(),
            };
            assert!(change_body(ID.into(), change).is_err(), "{bad:?}");
        }
        let ok = Change::AlbumDelete {
            album_id: "A-z_9".into(),
        };
        assert!(change_body(ID.into(), ok).is_ok());
    }

    #[test]
    fn an_answer_without_left_out_reads_as_an_empty_list() {
        let a = read_change_answer(r#"{"op_id":"x","seq":7,"extra":1}"#.into()).unwrap();
        assert_eq!(
            a,
            ChangeAnswer {
                op_id: "x".into(),
                seq: Some(7),
                duplicate: false,
                left_out: vec![]
            }
        );
        let b = read_change_answer(r#"{"op_id":"x","duplicate":true,"left_out":["q"]}"#.into())
            .unwrap();
        assert_eq!(b.seq, None);
        assert!(b.duplicate);
        assert_eq!(b.left_out, vec!["q".to_string()]);
    }
}
