//! Changing things (the app contract, "Changing things"): the bodies of `/ops` and `/batch`.
//!
//! Every operation of the journal is here but the three the write route refuses: `asset.purge`,
//! which is done on the server alone, and `faces.enable` and `faces.model`, which an
//! administrator sets on the web page.

use crate::CoreError;
use crate::faces::Face;
use crate::library::{read, slug_text};
use fotela_protocol::Op;
use fotela_protocol::journal::{self, FaceRef};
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
    /// Shows this album to this group of the library, as a reader.
    AlbumGrantGroup {
        album_id: String,
        group_id: String,
    },
    /// Stops showing this album to this group.
    AlbumRevokeGroup {
        album_id: String,
        group_id: String,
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
    /// Names a new person of the library. A new person and their first face are two changes,
    /// `PersonCreate` then `FaceAssign`.
    PersonCreate {
        person_id: String,
        name: String,
    },
    PersonRename {
        person_id: String,
        name: String,
    },
    /// Moves every decision about `person_id` to `into`. The old id then stands for `into`.
    PersonMerge {
        person_id: String,
        into: String,
    },
    /// Forgets a person and every decision about them. The photos stay.
    PersonDelete {
        person_id: String,
    },
    /// Links a named person to a family member (the member's id is a ULID).
    PersonLink {
        person_id: String,
        member_id: String,
    },
    /// Takes the link between a named person and their family member away.
    PersonUnlink {
        person_id: String,
    },
    /// These faces are this person. A face is one person's at most, so this takes it from anyone
    /// else.
    FaceAssign {
        person_id: String,
        faces: Vec<Face>,
    },
    /// These faces are not this person.
    FaceReject {
        person_id: String,
        faces: Vec<Face>,
    },
    /// Takes back this person's assignment or rejection of these faces.
    FaceClear {
        person_id: String,
        faces: Vec<Face>,
    },
    /// Leaves these faces unnamed: not a face, or a stranger. `value` false takes that back.
    FaceIgnore {
        faces: Vec<Face>,
        value: bool,
    },
    /// These faces were asked about and left to be asked again later. `value` false takes that
    /// back; a later assignment, rejection or ignoring of a face ends its skip.
    FaceSkip {
        faces: Vec<Face>,
        value: bool,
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

/// A person's name as typed: trimmed, 1 to 200 characters as the journal takes it, else None. The
/// record keeps the name as it is sent, and the server shows it without that white space.
#[uniffi::export]
pub fn check_person_name(name: String) -> Option<String> {
    let trimmed = name.trim();
    (1..=journal::MAX_PERSON_NAME)
        .contains(&trimmed.chars().count())
        .then(|| trimmed.to_string())
}

fn check_name(name: &str) -> Result<String, CoreError> {
    check_person_name(name.to_string()).ok_or_else(|| {
        invalid(format!(
            "a person's name is 1 to {} characters",
            journal::MAX_PERSON_NAME
        ))
    })
}

/// The faces of an operation, each box checked as the journal's own type checks it.
fn check_faces(faces: &[Face]) -> Result<Vec<FaceRef>, CoreError> {
    faces
        .iter()
        .map(|one| {
            let b = one.face_box;
            let face_box = journal::FaceBox::new(b.x, b.y, b.w, b.h).ok_or_else(|| {
                invalid(format!(
                    "the face box [{}, {}, {}, {}] has no size or is not inside the picture",
                    b.x, b.y, b.w, b.h
                ))
            })?;
            Ok(FaceRef {
                asset: one.asset.clone(),
                face_box,
            })
        })
        .collect()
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

/// The operation a change becomes. The people and face operations are then held to the rules the
/// journal reads them by (`Op::malformed`): a person id of 1 to 64 of `[A-Za-z0-9_-]`, a name of
/// 1 to 200 characters, and 1 to 1,000 faces.
fn to_op(change: Change) -> Result<Op, CoreError> {
    let op = to_op_unchecked(change)?;
    match op.malformed() {
        Some(why) => Err(invalid(why)),
        None => Ok(op),
    }
}

fn to_op_unchecked(change: Change) -> Result<Op, CoreError> {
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
        Change::AlbumGrantGroup { album_id, group_id } => Op::AlbumGrantGroup {
            album_id: check_album_id(&album_id)?,
            group_id,
            level: "reader".to_string(),
        },
        Change::AlbumRevokeGroup { album_id, group_id } => Op::AlbumRevokeGroup {
            album_id: check_album_id(&album_id)?,
            group_id,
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
        Change::PersonCreate { person_id, name } => Op::PersonCreate {
            person_id,
            name: check_name(&name)?,
        },
        Change::PersonRename { person_id, name } => Op::PersonRename {
            person_id,
            name: check_name(&name)?,
        },
        Change::PersonMerge { person_id, into } => {
            if person_id == into {
                // The server refuses this one too, rather than record a merge that does nothing.
                return Err(invalid("a person cannot be merged into themselves"));
            }
            Op::PersonMerge { person_id, into }
        }
        Change::PersonDelete { person_id } => Op::PersonDelete { person_id },
        Change::PersonLink {
            person_id,
            member_id,
        } => Op::PersonLink {
            person_id,
            member_id,
        },
        Change::PersonUnlink { person_id } => Op::PersonUnlink { person_id },
        Change::FaceAssign { person_id, faces } => Op::FaceAssign {
            person_id,
            faces: check_faces(&faces)?,
        },
        Change::FaceReject { person_id, faces } => Op::FaceReject {
            person_id,
            faces: check_faces(&faces)?,
        },
        Change::FaceClear { person_id, faces } => Op::FaceClear {
            person_id,
            faces: check_faces(&faces)?,
        },
        Change::FaceIgnore { faces, value } => Op::FaceIgnore {
            faces: check_faces(&faces)?,
            value,
        },
        Change::FaceSkip { faces, value } => Op::FaceSkip {
            faces: check_faces(&faces)?,
            value,
        },
    })
}

/// The JSON body `{"op_id","op","args"}`. Err (Invalid) for an op id that is not a ULID, a list
/// change with no assets or more than 1,000, an empty tag or title, a bad album id, a bad
/// capture time or offset, a bad person id, a person's name that is blank or longer than 200
/// characters, no faces or more than 1,000, a face box with no size or outside the picture, and a
/// person merged into themselves. Tags, titles and names are sent trimmed.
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

    use crate::faces::FaceBox;

    const ID: &str = "01J0000000000000000000000A";

    fn ids(n: usize) -> Vec<String> {
        (0..n).map(|i| format!("a{i}")).collect()
    }

    /// `n` faces, each on its own photo.
    fn faces(n: usize) -> Vec<Face> {
        (0..n)
            .map(|i| Face {
                asset: format!("a{i}"),
                face_box: FaceBox {
                    x: 1200,
                    y: 800,
                    w: 900,
                    h: 1100,
                },
            })
            .collect()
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
            Change::AlbumGrantGroup {
                album_id: "al_1".into(),
                group_id: ID.into(),
            },
            Change::AlbumRevokeGroup {
                album_id: "al_1".into(),
                group_id: ID.into(),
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
            Change::PersonCreate {
                person_id: "P1".into(),
                name: "Mum".into(),
            },
            Change::PersonRename {
                person_id: "P1".into(),
                name: "Mum".into(),
            },
            Change::PersonMerge {
                person_id: "P1".into(),
                into: "P2".into(),
            },
            Change::PersonDelete {
                person_id: "P1".into(),
            },
            Change::PersonLink {
                person_id: "P1".into(),
                member_id: ID.into(),
            },
            Change::PersonUnlink {
                person_id: "P1".into(),
            },
            Change::FaceAssign {
                person_id: "P1".into(),
                faces: faces(2),
            },
            Change::FaceReject {
                person_id: "P1".into(),
                faces: faces(2),
            },
            Change::FaceClear {
                person_id: "P1".into(),
                faces: faces(1),
            },
            Change::FaceIgnore {
                faces: faces(1),
                value: true,
            },
            Change::FaceSkip {
                faces: faces(1),
                value: false,
            },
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
    fn a_person_link_and_unlink_and_a_group_grant_and_revoke_send_their_operation_and_arguments() {
        let link = Change::PersonLink {
            person_id: "P1".into(),
            member_id: ID.into(),
        };
        let v: Value =
            serde_json::from_str(&change_body(ID.into(), link.clone()).unwrap()).unwrap();
        assert_eq!(v["op"], "person.link");
        assert_eq!(v["args"], json!({"person_id": "P1", "member_id": ID}));
        assert_eq!(
            change_path("main".into(), link).unwrap(),
            "api/v1/libraries/main/ops"
        );

        let unlink = Change::PersonUnlink {
            person_id: "P1".into(),
        };
        let v: Value =
            serde_json::from_str(&change_body(ID.into(), unlink.clone()).unwrap()).unwrap();
        assert_eq!(v["op"], "person.unlink");
        assert_eq!(v["args"], json!({"person_id": "P1"}));
        assert_eq!(
            change_path("main".into(), unlink).unwrap(),
            "api/v1/libraries/main/ops"
        );

        let grant = Change::AlbumGrantGroup {
            album_id: "al_1".into(),
            group_id: "G1".into(),
        };
        let v: Value =
            serde_json::from_str(&change_body(ID.into(), grant.clone()).unwrap()).unwrap();
        assert_eq!(v["op"], "album.grant_group");
        assert_eq!(v["args"]["album_id"], "al_1");
        assert_eq!(v["args"]["group_id"], "G1");
        assert_eq!(v["args"]["level"], "reader");
        assert_eq!(
            change_path("main".into(), grant).unwrap(),
            "api/v1/libraries/main/ops"
        );

        let revoke = Change::AlbumRevokeGroup {
            album_id: "al_1".into(),
            group_id: "G1".into(),
        };
        let v: Value =
            serde_json::from_str(&change_body(ID.into(), revoke.clone()).unwrap()).unwrap();
        assert_eq!(v["op"], "album.revoke_group");
        assert_eq!(v["args"], json!({"album_id": "al_1", "group_id": "G1"}));
        assert_eq!(
            change_path("main".into(), revoke).unwrap(),
            "api/v1/libraries/main/ops"
        );
    }

    #[test]
    fn a_bad_album_id_in_a_group_grant_or_revoke_is_refused() {
        for bad in ["", "a b", "a/b"] {
            let grant = Change::AlbumGrantGroup {
                album_id: bad.into(),
                group_id: "G1".into(),
            };
            assert!(change_body(ID.into(), grant).is_err(), "{bad:?}");
            let revoke = Change::AlbumRevokeGroup {
                album_id: bad.into(),
                group_id: "G1".into(),
            };
            assert!(change_body(ID.into(), revoke).is_err(), "{bad:?}");
        }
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
    fn a_face_is_sent_as_its_photo_and_its_box_in_that_order() {
        let body = change_body(
            ID.into(),
            Change::FaceAssign {
                person_id: "P1".into(),
                faces: vec![Face {
                    asset: "01J".into(),
                    face_box: FaceBox {
                        x: 1200,
                        y: 800,
                        w: 900,
                        h: 1100,
                    },
                }],
            },
        )
        .unwrap();
        let v: Value = serde_json::from_str(&body).unwrap();
        assert_eq!(v["op"], "face.assign");
        assert_eq!(v["args"]["person_id"], "P1");
        assert_eq!(
            v["args"]["faces"],
            json!([{"asset": "01J", "box": [1200, 800, 900, 1100]}])
        );
        let skip = change_body(
            ID.into(),
            Change::FaceSkip {
                faces: faces(1),
                value: true,
            },
        )
        .unwrap();
        let v: Value = serde_json::from_str(&skip).unwrap();
        assert_eq!(v["op"], "face.skip");
        assert_eq!(v["args"]["value"], true);
    }

    #[test]
    fn a_face_box_with_no_size_or_outside_the_picture_is_refused() {
        for bad in [
            FaceBox {
                x: 0,
                y: 0,
                w: 0,
                h: 100,
            },
            FaceBox {
                x: 0,
                y: 0,
                w: 100,
                h: 0,
            },
            FaceBox {
                x: 9_950,
                y: 0,
                w: 100,
                h: 100,
            },
            FaceBox {
                x: 0,
                y: 9_950,
                w: 100,
                h: 100,
            },
        ] {
            let change = Change::FaceIgnore {
                faces: vec![Face {
                    asset: "a".into(),
                    face_box: bad,
                }],
                value: true,
            };
            assert!(change_body(ID.into(), change).is_err(), "{bad:?}");
        }
        let edge = Change::FaceIgnore {
            faces: vec![Face {
                asset: "a".into(),
                face_box: FaceBox {
                    x: 9_900,
                    y: 9_900,
                    w: 100,
                    h: 100,
                },
            }],
            value: true,
        };
        assert!(change_body(ID.into(), edge).is_ok(), "a box at the corner");
    }

    #[test]
    fn a_face_operation_names_one_to_a_thousand_faces() {
        let with = |n| {
            change_body(
                ID.into(),
                Change::FaceAssign {
                    person_id: "P1".into(),
                    faces: faces(n),
                },
            )
        };
        assert!(with(0).is_err());
        assert!(with(1).is_ok());
        assert!(with(1000).is_ok());
        assert!(with(1001).is_err());
    }

    #[test]
    fn a_persons_name_is_sent_trimmed_and_a_blank_or_too_long_one_is_refused() {
        let named = |name: &str| {
            change_body(
                ID.into(),
                Change::PersonCreate {
                    person_id: "P1".into(),
                    name: name.into(),
                },
            )
        };
        let v: Value = serde_json::from_str(&named("  Mum  ").unwrap()).unwrap();
        assert_eq!(v["op"], "person.create");
        assert_eq!(v["args"], json!({"person_id": "P1", "name": "Mum"}));
        assert!(named("   ").is_err());
        assert!(named("").is_err());
        assert!(named(&"a".repeat(200)).is_ok());
        assert!(named(&"a".repeat(201)).is_err());
        // Characters, not bytes: 200 of a letter that takes three bytes is a name.
        assert!(named(&"妈".repeat(200)).is_ok());
        assert_eq!(check_person_name("  Mum ".into()).as_deref(), Some("Mum"));
        assert_eq!(check_person_name(" ".into()), None);
        assert_eq!(check_person_name("a".repeat(201)), None);
    }

    #[test]
    fn a_person_id_the_journal_would_not_read_and_a_merge_into_themselves_are_refused() {
        for bad in ["", "a b", "é", "a/b", &"x".repeat(65)] {
            let change = Change::PersonDelete {
                person_id: bad.into(),
            };
            assert!(change_body(ID.into(), change).is_err(), "{bad:?}");
        }
        let ok = Change::PersonDelete {
            person_id: "A-z_9".into(),
        };
        assert!(change_body(ID.into(), ok).is_ok());
        let same = Change::PersonMerge {
            person_id: "P1".into(),
            into: "P1".into(),
        };
        assert!(change_body(ID.into(), same).is_err());
        let other = Change::PersonMerge {
            person_id: "P1".into(),
            into: "P2".into(),
        };
        assert!(change_body(ID.into(), other).is_ok());
        let bad_into = Change::PersonMerge {
            person_id: "P1".into(),
            into: "a b".into(),
        };
        assert!(change_body(ID.into(), bad_into).is_err());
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
