//! The library's collections (the app contract, "Reading the library"): albums, tags, the trash,
//! albums shown to this account, the people of the server, and one filtered collection.

use crate::library::{RawItem, TimelineItem, encode, item, page_parts, query, read, slug_text};

/// A person of the server, as an album lists them.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Person {
    pub account_id: String,
    pub name: String,
}

/// A group an album is shown to.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AlbumGroup {
    pub group_id: String,
    pub name: String,
}

/// One album. Albums shown to this account carry no sharing, people, groups or change.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Album {
    pub album_id: String,
    pub title: String,
    pub count: u64,
    pub cover: Option<TimelineItem>,
    pub shared: bool,
    pub people: Vec<Person>,
    pub groups: Vec<AlbumGroup>,
    pub changed_by: Option<String>,
    /// UTC text "YYYY-MM-DDTHH:MM:SSZ".
    pub changed_at: Option<String>,
}

/// A tag and how many assets carry it.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct TagCount {
    pub name: String,
    pub count: u64,
}

/// One asset in the trash with when it went there and when it will go for good (UTC text).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TrashItem {
    pub item: TimelineItem,
    pub trashed_at: String,
    pub kept_until: String,
}

/// One page of the trash.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TrashPage {
    pub items: Vec<TrashItem>,
    pub more: bool,
    /// Pass back as `after` for the next page.
    pub next: Option<String>,
}

/// The one filter of a collection.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum Filter {
    Album {
        album_id: String,
    },
    Tag {
        name: String,
    },
    /// The photos with a face assigned to this person. A merged person's id lists the person they
    /// were merged into.
    Person {
        person_id: String,
    },
    Favorite,
    Undated,
}

#[derive(serde::Deserialize)]
struct RawPerson {
    account_id: String,
    name: String,
}

#[derive(serde::Deserialize)]
struct RawChanged {
    by: String,
    at: String,
}

#[derive(serde::Deserialize)]
struct RawAlbumGroup {
    group_id: String,
    name: String,
}

#[derive(serde::Deserialize)]
struct RawAlbum {
    album_id: String,
    title: String,
    count: u64,
    cover: Option<RawItem>,
    #[serde(default)]
    shared: bool,
    #[serde(default)]
    people: Vec<RawPerson>,
    #[serde(default)]
    groups: Vec<RawAlbumGroup>,
    changed: Option<RawChanged>,
}

#[derive(serde::Deserialize)]
struct RawAlbums {
    #[serde(default)]
    albums: Vec<RawAlbum>,
}

#[derive(serde::Deserialize)]
struct RawPeople {
    #[serde(default)]
    people: Vec<RawPerson>,
}

#[derive(serde::Deserialize)]
struct RawTag {
    name: String,
    count: u64,
}

#[derive(serde::Deserialize)]
struct RawTags {
    #[serde(default)]
    tags: Vec<RawTag>,
}

#[derive(serde::Deserialize)]
struct RawTrashItem {
    #[serde(flatten)]
    item: RawItem,
    trashed_at: String,
    kept_until: String,
}

#[derive(serde::Deserialize)]
struct RawTrashPage {
    #[serde(default)]
    items: Vec<RawTrashItem>,
    #[serde(default)]
    more: bool,
    next: Option<String>,
}

#[derive(serde::Deserialize)]
struct RawIds {
    #[serde(default)]
    ids: Vec<String>,
}

fn person(raw: RawPerson) -> Person {
    Person {
        account_id: raw.account_id,
        name: raw.name,
    }
}

fn album(raw: RawAlbum) -> Album {
    let (changed_by, changed_at) = match raw.changed {
        Some(c) => (Some(c.by), Some(c.at)),
        None => (None, None),
    };
    Album {
        album_id: raw.album_id,
        title: raw.title,
        count: raw.count,
        cover: raw.cover.map(item),
        shared: raw.shared,
        people: raw.people.into_iter().map(person).collect(),
        groups: raw
            .groups
            .into_iter()
            .map(|g| AlbumGroup {
                group_id: g.group_id,
                name: g.name,
            })
            .collect(),
        changed_by,
        changed_at,
    }
}

/// The path of a library's album list.
#[uniffi::export]
pub fn albums_path(slug: String) -> Result<String, crate::CoreError> {
    Ok(format!("api/v1/libraries/{}/albums", slug_text(&slug)?))
}

/// Reads `{"albums": [...]}`.
#[uniffi::export]
pub fn read_albums(json: String) -> Result<Vec<Album>, crate::CoreError> {
    let raw: RawAlbums = read(&json)?;
    Ok(raw.albums.into_iter().map(album).collect())
}

/// "api/v1/albums/{id}".
#[uniffi::export]
pub fn album_path(album_id: String) -> String {
    format!("api/v1/albums/{}", encode(&album_id))
}

/// Reads one album.
#[uniffi::export]
pub fn read_album(json: String) -> Result<Album, crate::CoreError> {
    let raw: RawAlbum = read(&json)?;
    Ok(album(raw))
}

/// "api/v1/albums/{id}/assets" plus "?after=..&limit=.." for each given. Read with `read_page`.
#[uniffi::export]
pub fn album_assets_path(album_id: String, after: Option<String>, limit: Option<u32>) -> String {
    format!(
        "api/v1/albums/{}/assets{}",
        encode(&album_id),
        query(&page_parts(after, limit))
    )
}

/// The path of a library's tag list.
#[uniffi::export]
pub fn tags_path(slug: String) -> Result<String, crate::CoreError> {
    Ok(format!("api/v1/libraries/{}/tags", slug_text(&slug)?))
}

/// Reads `{"tags": [{"name", "count"}]}`.
#[uniffi::export]
pub fn read_tags(json: String) -> Result<Vec<TagCount>, crate::CoreError> {
    let raw: RawTags = read(&json)?;
    Ok(raw
        .tags
        .into_iter()
        .map(|t| TagCount {
            name: t.name,
            count: t.count,
        })
        .collect())
}

/// "api/v1/libraries/{slug}/trash" plus "?after=..&limit=.." for each given.
#[uniffi::export]
pub fn trash_path(
    slug: String,
    after: Option<String>,
    limit: Option<u32>,
) -> Result<String, crate::CoreError> {
    Ok(format!(
        "api/v1/libraries/{}/trash{}",
        slug_text(&slug)?,
        query(&page_parts(after, limit))
    ))
}

/// Reads a page of the trash: items with `trashed_at` and `kept_until` beside the item fields.
#[uniffi::export]
pub fn read_trash_page(json: String) -> Result<TrashPage, crate::CoreError> {
    let raw: RawTrashPage = read(&json)?;
    Ok(TrashPage {
        items: raw
            .items
            .into_iter()
            .map(|t| TrashItem {
                item: item(t.item),
                trashed_at: t.trashed_at,
                kept_until: t.kept_until,
            })
            .collect(),
        more: raw.more,
        next: raw.next,
    })
}

/// "api/v1/shared".
#[uniffi::export]
pub fn shared_path() -> String {
    "api/v1/shared".into()
}

/// Reads `{"albums": [...]}` of the albums shown to this account.
#[uniffi::export]
pub fn read_shared(json: String) -> Result<Vec<Album>, crate::CoreError> {
    read_albums(json)
}

/// "api/v1/people".
#[uniffi::export]
pub fn people_path() -> String {
    "api/v1/people".into()
}

/// Reads `{"people": [{"account_id", "name"}]}`.
#[uniffi::export]
pub fn read_people(json: String) -> Result<Vec<Person>, crate::CoreError> {
    let raw: RawPeople = read(&json)?;
    Ok(raw.people.into_iter().map(person).collect())
}

fn filter_part(filter: Filter) -> String {
    match filter {
        Filter::Album { album_id } => format!("album={}", encode(&album_id)),
        Filter::Tag { name } => format!("tag={}", encode(&name)),
        Filter::Person { person_id } => format!("person={}", encode(&person_id)),
        Filter::Favorite => "favorite=1".into(),
        Filter::Undated => "undated=1".into(),
    }
}

/// "api/v1/libraries/{slug}/assets?album=..|tag=..|person=..|favorite=1|undated=1" then
/// "&after=..&limit=.." for each given. Read with `read_page`.
#[uniffi::export]
pub fn collection_path(
    slug: String,
    filter: Filter,
    after: Option<String>,
    limit: Option<u32>,
) -> Result<String, crate::CoreError> {
    let slug = slug_text(&slug)?;
    let mut parts = vec![filter_part(filter)];
    parts.extend(page_parts(after, limit));
    Ok(format!("api/v1/libraries/{slug}/assets{}", query(&parts)))
}

/// "api/v1/libraries/{slug}/assets/ids?album=..|tag=..|person=..|favorite=1|undated=1".
#[uniffi::export]
pub fn collection_ids_path(slug: String, filter: Filter) -> Result<String, crate::CoreError> {
    let slug = slug_text(&slug)?;
    Ok(format!(
        "api/v1/libraries/{slug}/assets/ids{}",
        query(&[filter_part(filter)])
    ))
}

/// Reads `{"ids": [...]}`.
#[uniffi::export]
pub fn read_ids(json: String) -> Result<Vec<String>, crate::CoreError> {
    let raw: RawIds = read(&json)?;
    Ok(raw.ids)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_album_list_reads_covers_people_and_absent_sharing_as_not_shared() {
        let albums = read_albums(
            r#"{"albums":[{"album_id":"A1","title":"Trip","count":3,"cover":{"id":"01J","mime":"image/jpeg","version":"v1","thumb":true},"shared":true,"people":[{"account_id":"u1","name":"Ana"}],"groups":[{"group_id":"g1","name":"Household"}],"changed":{"by":"Ana","at":"2026-12-02T10:00:00Z"},"extra":1},{"album_id":"A2","title":"Empty","count":0}]}"#.into(),
        )
        .unwrap();
        assert_eq!(albums.len(), 2);
        assert_eq!(albums[0].cover.as_ref().unwrap().id, "01J");
        assert!(albums[0].shared);
        assert_eq!(albums[0].people[0].name, "Ana");
        assert_eq!(
            albums[0].groups,
            vec![AlbumGroup {
                group_id: "g1".into(),
                name: "Household".into()
            }]
        );
        assert!(albums[1].groups.is_empty());
        assert_eq!(albums[0].changed_by.as_deref(), Some("Ana"));
        assert_eq!(
            albums[0].changed_at.as_deref(),
            Some("2026-12-02T10:00:00Z")
        );
        assert!(!albums[1].shared);
        assert!(albums[1].people.is_empty() && albums[1].cover.is_none());
        assert_eq!(albums[1].changed_by, None);
        assert_eq!(
            albums_path("family".into()).unwrap(),
            "api/v1/libraries/family/albums"
        );
    }

    #[test]
    fn a_shown_album_reads_without_shared_people_or_changed() {
        let shown = read_shared(
            r#"{"albums":[{"album_id":"A9","title":"Holiday","count":7,"cover":{"id":"01K","mime":"image/jpeg","version":"v2"}}]}"#.into(),
        )
        .unwrap();
        assert_eq!(shown.len(), 1);
        assert!(!shown[0].shared && shown[0].people.is_empty());
        assert_eq!((&shown[0].changed_by, &shown[0].changed_at), (&None, &None));
        let one = read_album(r#"{"album_id":"A9","title":"Holiday","count":7}"#.into()).unwrap();
        assert_eq!(one.count, 7);
        assert_eq!(shared_path(), "api/v1/shared");
        assert_eq!(album_path("a b".into()), "api/v1/albums/a%20b");
        assert_eq!(
            album_assets_path("A9".into(), Some("x y".into()), Some(10)),
            "api/v1/albums/A9/assets?after=x%20y&limit=10"
        );
        assert_eq!(
            album_assets_path("A9".into(), None, None),
            "api/v1/albums/A9/assets"
        );
    }

    #[test]
    fn a_tag_in_a_collection_address_is_percent_encoded_and_the_other_filters_come_out_as_written()
    {
        assert_eq!(
            collection_path(
                "family".into(),
                Filter::Tag {
                    name: "sea & sun".into()
                },
                None,
                None
            )
            .unwrap(),
            "api/v1/libraries/family/assets?tag=sea%20%26%20sun"
        );
        assert_eq!(
            collection_path("family".into(), Filter::Favorite, None, None).unwrap(),
            "api/v1/libraries/family/assets?favorite=1"
        );
        assert_eq!(
            collection_path(
                "family".into(),
                Filter::Undated,
                Some("c1".into()),
                Some(30)
            )
            .unwrap(),
            "api/v1/libraries/family/assets?undated=1&after=c1&limit=30"
        );
        assert_eq!(
            collection_path(
                "family".into(),
                Filter::Album {
                    album_id: "A1".into()
                },
                None,
                Some(5)
            )
            .unwrap(),
            "api/v1/libraries/family/assets?album=A1&limit=5"
        );
        assert_eq!(
            collection_ids_path(
                "family".into(),
                Filter::Tag {
                    name: "été".into()
                }
            )
            .unwrap(),
            "api/v1/libraries/family/assets/ids?tag=%C3%A9t%C3%A9"
        );
        assert!(collection_path("Garden".into(), Filter::Favorite, None, None).is_err());
        assert_eq!(
            collection_path(
                "family".into(),
                Filter::Person {
                    person_id: "01JDX".into()
                },
                Some("c2".into()),
                None
            )
            .unwrap(),
            "api/v1/libraries/family/assets?person=01JDX&after=c2"
        );
        assert_eq!(
            collection_ids_path(
                "family".into(),
                Filter::Person {
                    person_id: "01JDX".into()
                }
            )
            .unwrap(),
            "api/v1/libraries/family/assets/ids?person=01JDX"
        );
        assert_eq!(
            tags_path("family".into()).unwrap(),
            "api/v1/libraries/family/tags"
        );
        assert_eq!(
            trash_path("family".into(), Some("n".into()), Some(2)).unwrap(),
            "api/v1/libraries/family/trash?after=n&limit=2"
        );
    }

    #[test]
    fn a_trash_page_reads_each_items_trashed_at_and_kept_until_beside_its_item_fields() {
        let page = read_trash_page(
            r#"{"items":[{"id":"01J","mime":"image/jpeg","version":"v1","thumb":true,"favorite":true,"trashed_at":"2026-12-01T10:00:00Z","kept_until":"2026-12-31T10:00:00Z"}],"more":true,"next":"n1"}"#.into(),
        )
        .unwrap();
        assert_eq!(page.items.len(), 1);
        assert_eq!(page.items[0].item.id, "01J");
        assert!(page.items[0].item.favorite);
        assert_eq!(page.items[0].trashed_at, "2026-12-01T10:00:00Z");
        assert_eq!(page.items[0].kept_until, "2026-12-31T10:00:00Z");
        assert!(page.more);
        assert_eq!(page.next.as_deref(), Some("n1"));
    }

    #[test]
    fn the_people_list_the_tag_list_and_the_id_list_read_as_given() {
        let people = read_people(
            r#"{"people":[{"account_id":"u1","name":"Ana"},{"account_id":"u2","name":"Bo"}]}"#
                .into(),
        )
        .unwrap();
        assert_eq!(people.len(), 2);
        assert_eq!(people[1].account_id, "u2");
        assert_eq!(people_path(), "api/v1/people");
        let tags = read_tags(r#"{"tags":[{"name":"sea","count":4}]}"#.into()).unwrap();
        assert_eq!(
            tags,
            vec![TagCount {
                name: "sea".into(),
                count: 4
            }]
        );
        assert_eq!(
            read_ids(r#"{"ids":["a","b","c"]}"#.into()).unwrap(),
            vec!["a", "b", "c"]
        );
    }
}
