//! What is shared with this account, the groups, who has access to a library and at what level,
//! and leaving a library or an album (the app contract, "Reading the library" and the sharing
//! routes).

use crate::library::{RawItem, TimelineItem, encode, item, read, slug_text};

/// One album shown to this account, of any library.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SharedAlbum {
    pub album_id: String,
    pub title: String,
    pub count: u64,
    pub cover: Option<TimelineItem>,
    /// Shown after this account last sent `POST /api/v1/shared/seen` (all, if it never did).
    pub new: bool,
}

/// One library given to this account.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SharedLibrary {
    pub slug: String,
    pub name: String,
    /// "reader", "writer" or "owner".
    pub level: String,
    /// Given after this account last sent `POST /api/v1/shared/seen` (all, if it never did).
    pub new: bool,
}

/// What is shared with this account.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SharedLists {
    pub albums: Vec<SharedAlbum>,
    pub libraries: Vec<SharedLibrary>,
}

/// A member of a group.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SharingGroupMember {
    pub account_id: String,
    pub name: String,
}

/// A group of accounts, given access to libraries and albums together.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SharingGroup {
    pub group_id: String,
    pub name: String,
    pub members: Vec<SharingGroupMember>,
}

/// An account given access to a library by a grant of its own.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AccessAccount {
    pub account_id: String,
    pub name: String,
    pub level: String,
}

/// A group given access to a library.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AccessGroup {
    pub group_id: String,
    pub name: String,
    pub level: String,
}

/// Who has access to a library by a grant of their own.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct LibraryAccess {
    pub accounts: Vec<AccessAccount>,
    pub groups: Vec<AccessGroup>,
}

/// Who a library access change is for.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum Grantee {
    Account { account_id: String },
    Group { group_id: String },
}

#[derive(serde::Deserialize)]
struct RawSharedAlbum {
    album_id: String,
    title: String,
    count: u64,
    cover: Option<RawItem>,
    #[serde(default)]
    new: bool,
}

#[derive(serde::Deserialize)]
struct RawSharedLibrary {
    slug: String,
    name: String,
    level: String,
    #[serde(default)]
    new: bool,
}

#[derive(serde::Deserialize)]
struct RawShared {
    #[serde(default)]
    albums: Vec<RawSharedAlbum>,
    #[serde(default)]
    libraries: Vec<RawSharedLibrary>,
}

#[derive(serde::Deserialize)]
struct RawGroupMember {
    account_id: String,
    name: String,
}

#[derive(serde::Deserialize)]
struct RawGroup {
    group_id: String,
    name: String,
    #[serde(default)]
    members: Vec<RawGroupMember>,
}

#[derive(serde::Deserialize)]
struct RawGroups {
    #[serde(default)]
    groups: Vec<RawGroup>,
}

#[derive(serde::Deserialize)]
struct RawAccessAccount {
    account_id: String,
    name: String,
    level: String,
}

#[derive(serde::Deserialize)]
struct RawAccessGroup {
    group_id: String,
    name: String,
    level: String,
}

#[derive(serde::Deserialize)]
struct RawAccess {
    #[serde(default)]
    accounts: Vec<RawAccessAccount>,
    #[serde(default)]
    groups: Vec<RawAccessGroup>,
}

/// Reads `{"albums": [...], "libraries": [...]}` of what is shared with this account. The server
/// lists the libraries the account owns there too, at level `owner`: they are its own, not shared
/// with it, and cannot be left, so they are left out (and their `new` with them).
#[uniffi::export]
pub fn read_shared_lists(json: String) -> Result<SharedLists, crate::CoreError> {
    let raw: RawShared = read(&json)?;
    Ok(SharedLists {
        albums: raw
            .albums
            .into_iter()
            .map(|a| SharedAlbum {
                album_id: a.album_id,
                title: a.title,
                count: a.count,
                cover: a.cover.map(item),
                new: a.new,
            })
            .collect(),
        libraries: raw
            .libraries
            .into_iter()
            .filter(|l| l.level != "owner")
            .map(|l| SharedLibrary {
                slug: l.slug,
                name: l.name,
                level: l.level,
                new: l.new,
            })
            .collect(),
    })
}

/// True when something shared with this account is new.
#[uniffi::export]
pub fn any_new(lists: SharedLists) -> bool {
    lists.albums.iter().any(|a| a.new) || lists.libraries.iter().any(|l| l.new)
}

/// "api/v1/shared/seen". The body is `{}`.
#[uniffi::export]
pub fn shared_seen_path() -> String {
    "api/v1/shared/seen".into()
}

/// "api/v1/groups".
#[uniffi::export]
pub fn groups_path() -> String {
    "api/v1/groups".into()
}

/// Reads `{"groups": [...]}`, by name.
#[uniffi::export]
pub fn read_groups(json: String) -> Result<Vec<SharingGroup>, crate::CoreError> {
    let raw: RawGroups = read(&json)?;
    Ok(raw
        .groups
        .into_iter()
        .map(|g| SharingGroup {
            group_id: g.group_id,
            name: g.name,
            members: g
                .members
                .into_iter()
                .map(|m| SharingGroupMember {
                    account_id: m.account_id,
                    name: m.name,
                })
                .collect(),
        })
        .collect())
}

/// "api/v1/libraries/{slug}/access".
#[uniffi::export]
pub fn library_access_path(slug: String) -> Result<String, crate::CoreError> {
    Ok(format!("api/v1/libraries/{}/access", slug_text(&slug)?))
}

/// Reads `{"accounts": [...], "groups": [...]}` of a library's access.
#[uniffi::export]
pub fn read_library_access(json: String) -> Result<LibraryAccess, crate::CoreError> {
    let raw: RawAccess = read(&json)?;
    Ok(LibraryAccess {
        accounts: raw
            .accounts
            .into_iter()
            .map(|a| AccessAccount {
                account_id: a.account_id,
                name: a.name,
                level: a.level,
            })
            .collect(),
        groups: raw
            .groups
            .into_iter()
            .map(|g| AccessGroup {
                group_id: g.group_id,
                name: g.name,
                level: g.level,
            })
            .collect(),
    })
}

/// The body of a library access change: `{"account_id" or "group_id", "level": "reader" or
/// "writer"}`, or `"level": null` to take the access away. An owner is never given or taken
/// this way.
#[uniffi::export]
pub fn access_body(grantee: Grantee, level: Option<String>) -> Result<String, crate::CoreError> {
    if let Some(level) = &level
        && level != "reader"
        && level != "writer"
    {
        return Err(crate::CoreError::Invalid {
            message: format!("access level {level} is not reader or writer"),
        });
    }
    let body = match grantee {
        Grantee::Account { account_id } => {
            serde_json::json!({"account_id": account_id, "level": level})
        }
        Grantee::Group { group_id } => serde_json::json!({"group_id": group_id, "level": level}),
    };
    Ok(body.to_string())
}

/// "api/v1/libraries/{slug}/leave". The body is `{}`.
#[uniffi::export]
pub fn library_leave_path(slug: String) -> Result<String, crate::CoreError> {
    Ok(format!("api/v1/libraries/{}/leave", slug_text(&slug)?))
}

/// "api/v1/albums/{id}/leave". The body is `{}`.
#[uniffi::export]
pub fn album_leave_path(album_id: String) -> String {
    format!("api/v1/albums/{}/leave", encode(&album_id))
}

/// Whether this account may share a library: its owner, or an administrator.
#[uniffi::export]
pub fn may_share_library(level: String, administrator: bool) -> bool {
    level == "owner" || administrator
}

/// Whether this account may leave a library: not the one this phone syncs to (the app says sync
/// must be pointed elsewhere first).
#[uniffi::export]
pub fn may_leave_library(slug: String, sync_slug: Option<String>) -> bool {
    sync_slug.as_deref() != Some(slug.as_str())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn shared_lists_read_a_new_album_with_its_cover_and_an_old_library() {
        let lists = read_shared_lists(
            r#"{"albums":[{"album_id":"A1","title":"Trip","count":3,"cover":{"id":"01J","mime":"image/jpeg","version":"v1","thumb":true},"new":true}],"libraries":[{"slug":"family","name":"Family","level":"reader","new":false}]}"#.into(),
        )
        .unwrap();
        assert_eq!(lists.albums.len(), 1);
        assert_eq!(lists.albums[0].cover.as_ref().unwrap().id, "01J");
        assert!(lists.albums[0].new);
        assert_eq!(lists.libraries[0].slug, "family");
        assert_eq!(lists.libraries[0].level, "reader");
        assert!(!lists.libraries[0].new);
        assert!(any_new(lists));
    }

    #[test]
    fn shared_lists_read_both_lists_empty_when_absent_and_are_not_new() {
        let lists = read_shared_lists("{}".into()).unwrap();
        assert!(lists.albums.is_empty() && lists.libraries.is_empty());
        assert!(!any_new(lists));
    }

    #[test]
    fn any_new_is_false_when_every_new_is_false() {
        let lists = read_shared_lists(
            r#"{"albums":[{"album_id":"A1","title":"Trip","count":3,"new":false}],"libraries":[{"slug":"family","name":"Family","level":"owner","new":false}]}"#.into(),
        )
        .unwrap();
        assert!(!any_new(lists));
    }

    #[test]
    fn a_library_the_account_owns_is_not_listed_as_shared_and_its_new_does_not_count() {
        let lists = read_shared_lists(
            r#"{"albums":[],"libraries":[{"slug":"family","name":"Family","level":"reader","new":false},{"slug":"mine","name":"Mine","level":"owner","new":true}]}"#.into(),
        )
        .unwrap();
        assert_eq!(lists.libraries.len(), 1);
        assert_eq!(lists.libraries[0].slug, "family");
        assert!(!any_new(lists));
    }

    #[test]
    fn shared_seen_and_groups_paths_are_the_routes_named_by_the_contract() {
        assert_eq!(shared_seen_path(), "api/v1/shared/seen");
        assert_eq!(groups_path(), "api/v1/groups");
    }

    #[test]
    fn groups_read_two_groups_with_members_and_absent_members_as_empty() {
        let groups = read_groups(
            r#"{"groups":[{"group_id":"g1","name":"Household","members":[{"account_id":"u1","name":"Ana"},{"account_id":"u2","name":"Bo"}]},{"group_id":"g2","name":"Friends"}]}"#.into(),
        )
        .unwrap();
        assert_eq!(groups.len(), 2);
        assert_eq!(groups[0].members.len(), 2);
        assert_eq!(groups[0].members[1].name, "Bo");
        assert_eq!(groups[1].name, "Friends");
        assert!(groups[1].members.is_empty());
    }

    #[test]
    fn library_access_reads_accounts_and_groups_with_their_levels() {
        let access = read_library_access(
            r#"{"accounts":[{"account_id":"u1","name":"Ana","level":"writer"}],"groups":[{"group_id":"g1","name":"Household","level":"reader"}]}"#.into(),
        )
        .unwrap();
        assert_eq!(access.accounts[0].account_id, "u1");
        assert_eq!(access.accounts[0].level, "writer");
        assert_eq!(access.groups[0].group_id, "g1");
        assert_eq!(access.groups[0].level, "reader");
    }

    #[test]
    fn library_access_path_takes_a_slug_the_server_accepts_and_refuses_one_it_does_not() {
        assert_eq!(
            library_access_path("family".into()).unwrap(),
            "api/v1/libraries/family/access"
        );
        assert_eq!(
            library_leave_path("family".into()).unwrap(),
            "api/v1/libraries/family/leave"
        );
        assert!(library_access_path("Garden".into()).is_err());
        assert!(library_leave_path("Garden".into()).is_err());
    }

    #[test]
    fn album_leave_path_percent_encodes_the_album_id() {
        assert_eq!(album_leave_path("A1".into()), "api/v1/albums/A1/leave");
        assert_eq!(album_leave_path("a b".into()), "api/v1/albums/a%20b/leave");
    }

    #[test]
    fn access_body_writes_an_account_or_a_group_with_a_level_or_null() {
        let account = Grantee::Account {
            account_id: "u1".into(),
        };
        let group = Grantee::Group {
            group_id: "g1".into(),
        };
        assert_eq!(
            access_body(account.clone(), Some("reader".into())).unwrap(),
            r#"{"account_id":"u1","level":"reader"}"#
        );
        assert_eq!(
            access_body(group.clone(), Some("writer".into())).unwrap(),
            r#"{"group_id":"g1","level":"writer"}"#
        );
        assert_eq!(
            access_body(account, None).unwrap(),
            r#"{"account_id":"u1","level":null}"#
        );
        assert_eq!(
            access_body(group, None).unwrap(),
            r#"{"group_id":"g1","level":null}"#
        );
    }

    #[test]
    fn access_body_refuses_the_owner_level() {
        let account = Grantee::Account {
            account_id: "u1".into(),
        };
        assert!(matches!(
            access_body(account, Some("owner".into())),
            Err(crate::CoreError::Invalid { .. })
        ));
    }

    #[test]
    fn only_an_owner_or_an_administrator_may_share_a_library() {
        assert!(may_share_library("owner".into(), false));
        assert!(may_share_library("owner".into(), true));
        assert!(may_share_library("reader".into(), true));
        assert!(!may_share_library("writer".into(), false));
        assert!(!may_share_library("reader".into(), false));
    }

    #[test]
    fn a_library_this_phone_syncs_to_may_not_be_left_and_any_other_may() {
        assert!(!may_leave_library("family".into(), Some("family".into())));
        assert!(may_leave_library("family".into(), Some("work".into())));
        assert!(may_leave_library("family".into(), None));
    }
}
