//! The read side (the app contract, "Reading the library"): the library list, the months, a
//! month's page, the undated timeline, one asset, and the addresses of its thumbnail and original.
//! The platform asks the server; this builds the addresses and reads the answers.

/// One library the account can see.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct LibraryInfo {
    pub library_id: String,
    pub slug: String,
    pub name: String,
    /// "reader", "writer" or "owner".
    pub level: String,
    /// Whether the library takes uploads (an external library never does).
    pub uploads: bool,
    pub dated: u64,
    pub undated: u64,
    pub trashed: u64,
}

/// How many dated assets were captured in one month.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct MonthCount {
    /// "YYYY-MM".
    pub month: String,
    pub count: u64,
}

/// One asset as a timeline shows it.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TimelineItem {
    pub id: String,
    pub mime: String,
    /// Changes when the original or its thumbnail changes; put it in thumbnail addresses.
    pub version: String,
    /// false: no thumbnail can be made of this type; do not ask `/t/`.
    pub thumb: bool,
    /// Width ÷ height as shown upright.
    pub aspect: Option<f64>,
    /// Wall-clock capture time "YYYY-MM-DDTHH:MM:SS", no zone.
    pub captured: Option<String>,
    pub name: Option<String>,
    pub duration_ms: Option<u64>,
    pub live_video: bool,
    pub favorite: bool,
}

/// One page of a timeline, a month, or the undated timeline.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TimelinePage {
    pub items: Vec<TimelineItem>,
    pub more: bool,
    /// Pass back as `after` for the next page.
    pub next: Option<String>,
}

/// One asset in full: its timeline item and the rest of what the server knows of it.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct AssetDetail {
    pub item: TimelineItem,
    pub width: Option<u64>,
    pub height: Option<u64>,
    pub camera_make: Option<String>,
    pub camera_model: Option<String>,
    pub title: Option<String>,
    pub description: Option<String>,
    /// When it was imported (UTC text).
    pub imported_at: Option<String>,
    /// Album ids this asset is in.
    pub albums: Vec<String>,
    pub tags: Vec<String>,
    pub files: Vec<AssetFile>,
    /// Minutes east of UTC at the place of capture.
    pub captured_offset_min: Option<i32>,
    pub gps: Option<Gps>,
    /// When it was trashed (UTC text); present only for an asset in the trash.
    pub trashed_at: Option<String>,
    /// A full-size JPEG copy can be made.
    pub copy: bool,
    /// The faces found on it, with who each one is. None when its library does not find faces, or
    /// the account is one the asset is only shown to; empty when none is there to show.
    pub faces: Option<Vec<crate::faces::AssetFace>>,
}

/// One file of an asset: the original, a Live Photo's video, and so on.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AssetFile {
    pub role: String,
    pub mime: String,
    pub size: u64,
    pub content_hash: String,
    pub name: Option<String>,
}

/// A place on Earth, in degrees.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Gps {
    pub lat: f64,
    pub lon: f64,
}

#[derive(serde::Deserialize)]
struct RawLibraries {
    #[serde(default)]
    libraries: Vec<RawLibrary>,
}

#[derive(serde::Deserialize)]
struct RawLibrary {
    library_id: String,
    slug: String,
    name: String,
    level: String,
    #[serde(default)]
    uploads: bool,
    dated: u64,
    undated: u64,
    trashed: u64,
}

#[derive(serde::Deserialize)]
struct RawMonths {
    #[serde(default)]
    months: Vec<RawMonth>,
}

#[derive(serde::Deserialize)]
struct RawMonth {
    month: String,
    count: u64,
}

/// A timeline item as the server writes it. Fields this version does not know are ignored.
#[derive(serde::Deserialize)]
pub(crate) struct RawItem {
    id: String,
    mime: String,
    version: String,
    #[serde(default)]
    thumb: bool,
    aspect: Option<f64>,
    captured: Option<String>,
    name: Option<String>,
    duration_ms: Option<u64>,
    #[serde(default)]
    live_video: bool,
    #[serde(default)]
    favorite: bool,
}

#[derive(serde::Deserialize)]
pub(crate) struct RawPage {
    #[serde(default)]
    items: Vec<RawItem>,
    #[serde(default)]
    more: bool,
    next: Option<String>,
}

/// An asset in full: the item fields sit at the top level beside the extra ones.
#[derive(serde::Deserialize)]
struct RawAsset {
    #[serde(flatten)]
    item: RawItem,
    width: Option<u64>,
    height: Option<u64>,
    camera_make: Option<String>,
    camera_model: Option<String>,
    title: Option<String>,
    description: Option<String>,
    imported_at: Option<String>,
    #[serde(default)]
    albums: Vec<String>,
    #[serde(default)]
    tags: Vec<String>,
    #[serde(default)]
    files: Vec<RawFile>,
    captured_offset_min: Option<i32>,
    gps: Option<RawGps>,
    trashed_at: Option<String>,
    #[serde(default)]
    copy: bool,
    faces: Option<Vec<crate::faces::RawAssetFace>>,
}

#[derive(serde::Deserialize)]
struct RawFile {
    role: String,
    mime: String,
    size: u64,
    content_hash: String,
    name: Option<String>,
}

#[derive(serde::Deserialize)]
struct RawGps {
    lat: f64,
    lon: f64,
}

pub(crate) fn read<T: serde::de::DeserializeOwned>(json: &str) -> Result<T, crate::CoreError> {
    serde_json::from_str(json).map_err(|e| crate::CoreError::Invalid {
        message: e.to_string(),
    })
}

/// A slug as the server accepts it, for a path.
pub(crate) fn slug_text(slug: &str) -> Result<String, crate::CoreError> {
    let slug = fotela_protocol::Slug::parse(slug).map_err(|e| crate::CoreError::Invalid {
        message: e.to_string(),
    })?;
    Ok(slug.to_string())
}

/// Percent-encodes a value for a path segment or a query: `A-Z a-z 0-9 - . _ ~` stay, every other
/// byte becomes `%XX`.
pub(crate) fn encode(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for b in text.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'.' | b'_' | b'~') {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

/// `?` and the parts joined with `&`, or nothing when there are no parts.
pub(crate) fn query(parts: &[String]) -> String {
    if parts.is_empty() {
        String::new()
    } else {
        format!("?{}", parts.join("&"))
    }
}

/// The `after=` and `limit=` parts for the ones given.
pub(crate) fn page_parts(after: Option<String>, limit: Option<u32>) -> Vec<String> {
    let mut parts = Vec::new();
    if let Some(after) = after {
        parts.push(format!("after={}", encode(&after)));
    }
    if let Some(limit) = limit {
        parts.push(format!("limit={limit}"));
    }
    parts
}

/// Whether `month` is `YYYY-MM` with a month from 01 to 12.
pub(crate) fn check_month(month: &str) -> Result<(), crate::CoreError> {
    let b = month.as_bytes();
    let digits = |s: &[u8]| s.iter().all(u8::is_ascii_digit);
    let ok = b.len() == 7
        && b[4] == b'-'
        && digits(&b[0..4])
        && digits(&b[5..7])
        && matches!(month[5..7].parse::<u8>(), Ok(1..=12));
    if ok {
        Ok(())
    } else {
        Err(crate::CoreError::Invalid {
            message: format!("{month:?} is not a month written YYYY-MM"),
        })
    }
}

pub(crate) fn item(raw: RawItem) -> TimelineItem {
    TimelineItem {
        id: raw.id,
        mime: raw.mime,
        version: raw.version,
        thumb: raw.thumb,
        aspect: raw.aspect,
        captured: raw.captured,
        name: raw.name,
        duration_ms: raw.duration_ms,
        live_video: raw.live_video,
        favorite: raw.favorite,
    }
}

/// The path of the library list, relative to the server's base address.
#[uniffi::export]
pub fn libraries_path() -> String {
    "api/v1/libraries".into()
}

/// Reads `{"libraries": [...]}`.
#[uniffi::export]
pub fn read_libraries(json: String) -> Result<Vec<LibraryInfo>, crate::CoreError> {
    let raw: RawLibraries = read(&json)?;
    Ok(raw
        .libraries
        .into_iter()
        .map(|l| LibraryInfo {
            library_id: l.library_id,
            slug: l.slug,
            name: l.name,
            level: l.level,
            uploads: l.uploads,
            dated: l.dated,
            undated: l.undated,
            trashed: l.trashed,
        })
        .collect())
}

/// The path of a library's month list.
#[uniffi::export]
pub fn months_path(slug: String) -> Result<String, crate::CoreError> {
    Ok(format!("api/v1/libraries/{}/months", slug_text(&slug)?))
}

/// Reads `{"months": [...]}`, newest first as given.
#[uniffi::export]
pub fn read_months(json: String) -> Result<Vec<MonthCount>, crate::CoreError> {
    let raw: RawMonths = read(&json)?;
    Ok(raw
        .months
        .into_iter()
        .map(|m| MonthCount {
            month: m.month,
            count: m.count,
        })
        .collect())
}

/// "api/v1/libraries/{slug}/months/{month}" plus "?after=..&limit=.." for each given.
/// `month` must be YYYY-MM (four digits, '-', two digits 01–12), else Err.
#[uniffi::export]
pub fn month_path(
    slug: String,
    month: String,
    after: Option<String>,
    limit: Option<u32>,
) -> Result<String, crate::CoreError> {
    let slug = slug_text(&slug)?;
    check_month(&month)?;
    Ok(format!(
        "api/v1/libraries/{slug}/months/{month}{}",
        query(&page_parts(after, limit))
    ))
}

/// The undated timeline: "api/v1/libraries/{slug}/timeline?undated=1" plus "&after=..&limit=.." for each given.
#[uniffi::export]
pub fn undated_path(
    slug: String,
    after: Option<String>,
    limit: Option<u32>,
) -> Result<String, crate::CoreError> {
    let slug = slug_text(&slug)?;
    let mut parts = vec!["undated=1".to_string()];
    parts.extend(page_parts(after, limit));
    Ok(format!("api/v1/libraries/{slug}/timeline{}", query(&parts)))
}

/// Reads a page of items: `{"items": [...], "more": bool, "next"?: str}`. Months and the undated
/// timeline answer the same shape.
#[uniffi::export]
pub fn read_page(json: String) -> Result<TimelinePage, crate::CoreError> {
    let raw: RawPage = read(&json)?;
    Ok(TimelinePage {
        items: raw.items.into_iter().map(item).collect(),
        more: raw.more,
        next: raw.next,
    })
}

/// "api/v1/assets/{id}".
#[uniffi::export]
pub fn asset_path(asset_id: String) -> String {
    format!("api/v1/assets/{}", encode(&asset_id))
}

/// An asset in full: every timeline-item field at the top level, plus the extra fields.
#[uniffi::export]
pub fn read_asset(json: String) -> Result<AssetDetail, crate::CoreError> {
    let raw: RawAsset = read(&json)?;
    Ok(AssetDetail {
        item: item(raw.item),
        width: raw.width,
        height: raw.height,
        camera_make: raw.camera_make,
        camera_model: raw.camera_model,
        title: raw.title,
        description: raw.description,
        imported_at: raw.imported_at,
        albums: raw.albums,
        tags: raw.tags,
        files: raw
            .files
            .into_iter()
            .map(|f| AssetFile {
                role: f.role,
                mime: f.mime,
                size: f.size,
                content_hash: f.content_hash,
                name: f.name,
            })
            .collect(),
        captured_offset_min: raw.captured_offset_min,
        gps: raw.gps.map(|g| Gps {
            lat: g.lat,
            lon: g.lon,
        }),
        trashed_at: raw.trashed_at,
        copy: raw.copy,
        faces: raw
            .faces
            .map(|f| f.into_iter().map(crate::faces::asset_face).collect()),
    })
}

/// "t/{id}/{edge}" plus "?v={version}" when given. `edge` must be 256 or 1440, else Err.
#[uniffi::export]
pub fn thumbnail_path(
    asset_id: String,
    edge: u32,
    version: Option<String>,
) -> Result<String, crate::CoreError> {
    if edge != 256 && edge != 1440 {
        return Err(crate::CoreError::Invalid {
            message: format!("a thumbnail edge is 256 or 1440, not {edge}"),
        });
    }
    let mut path = format!("t/{}/{edge}", encode(&asset_id));
    if let Some(version) = version {
        path.push_str(&format!("?v={}", encode(&version)));
    }
    Ok(path)
}

/// The thumbnail address of an asset in the trash: `thumbnail_path` with "trash=1" added.
#[uniffi::export]
pub fn trash_thumbnail_path(
    asset_id: String,
    edge: u32,
    version: Option<String>,
) -> Result<String, crate::CoreError> {
    let mut path = thumbnail_path(asset_id, edge, version.clone())?;
    path.push_str(if version.is_some() {
        "&trash=1"
    } else {
        "?trash=1"
    });
    Ok(path)
}

/// "o/{id}", or "o/{id}?role=live_video" for a Live Photo's video.
#[uniffi::export]
pub fn original_path(asset_id: String, live_video: bool) -> String {
    let id = encode(&asset_id);
    if live_video {
        format!("o/{id}?role=live_video")
    } else {
        format!("o/{id}")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_timeline_page_reads_absent_booleans_as_false_and_ignores_fields_it_does_not_know() {
        let page = read_page(
            r#"{"items":[{"id":"01J","mime":"image/heic","version":"3f2a","thumb":true,"aspect":1.3333,"captured":"2026-12-02T22:21:12","name":"IMG_0441.HEIC","live_video":true,"new_field":1}],"more":true,"next":"abc"}"#.into(),
        )
        .unwrap();
        assert_eq!(page.items.len(), 1);
        let first = &page.items[0];
        assert_eq!(first.id, "01J");
        assert!(first.thumb && first.live_video);
        assert!(!first.favorite);
        assert_eq!(first.aspect, Some(1.3333));
        assert_eq!(first.name.as_deref(), Some("IMG_0441.HEIC"));
        assert!(page.more);
        assert_eq!(page.next.as_deref(), Some("abc"));

        let bare = read_page(
            r#"{"items":[{"id":"02K","mime":"image/jpeg","version":"9c","thumb":false}],"more":true,"next":"abc"}"#.into(),
        )
        .unwrap();
        let second = &bare.items[0];
        assert!(!second.thumb && !second.live_video && !second.favorite);
        assert_eq!(second.aspect, None);
        assert_eq!(second.captured, None);
    }

    #[test]
    fn a_month_path_encodes_its_cursor_and_refuses_a_month_that_is_not_yyyy_mm() {
        assert_eq!(
            month_path(
                "family".into(),
                "2026-12".into(),
                Some("a b/c".into()),
                Some(50)
            )
            .unwrap(),
            "api/v1/libraries/family/months/2026-12?after=a%20b%2Fc&limit=50"
        );
        assert_eq!(
            month_path("family".into(), "2026-12".into(), None, None).unwrap(),
            "api/v1/libraries/family/months/2026-12"
        );
        assert!(month_path("family".into(), "2026-13".into(), None, None).is_err());
        assert!(month_path("family".into(), "2026-00".into(), None, None).is_err());
        assert!(month_path("family".into(), "2026-1".into(), None, None).is_err());
        assert!(month_path("family".into(), "26-01".into(), None, None).is_err());
    }

    #[test]
    fn the_undated_timeline_is_asked_with_undated_1_and_its_cursor() {
        assert_eq!(
            undated_path("family".into(), None, None).unwrap(),
            "api/v1/libraries/family/timeline?undated=1"
        );
        assert_eq!(
            undated_path("family".into(), Some("x+y".into()), Some(20)).unwrap(),
            "api/v1/libraries/family/timeline?undated=1&after=x%2By&limit=20"
        );
    }

    #[test]
    fn a_thumbnail_address_carries_the_version_and_takes_only_256_or_1440() {
        assert_eq!(
            thumbnail_path("01J".into(), 256, Some("3f2a".into())).unwrap(),
            "t/01J/256?v=3f2a"
        );
        assert_eq!(
            thumbnail_path("01J".into(), 1440, None).unwrap(),
            "t/01J/1440"
        );
        assert!(thumbnail_path("01J".into(), 512, None).is_err());
    }

    #[test]
    fn an_original_address_asks_for_the_live_video_by_its_role() {
        assert_eq!(original_path("01J".into(), false), "o/01J");
        assert_eq!(original_path("01J".into(), true), "o/01J?role=live_video");
    }

    #[test]
    fn the_library_list_reads_levels_counts_and_whether_it_takes_uploads() {
        let libs = read_libraries(
            r#"{"libraries":[{"library_id":"L1","slug":"family","name":"Family","level":"owner","uploads":true,"dated":10,"undated":2,"trashed":1,"extra":"x"},{"library_id":"L2","slug":"takeout","name":"Takeout","level":"reader","dated":5,"undated":0,"trashed":0}]}"#.into(),
        )
        .unwrap();
        assert_eq!(libs.len(), 2);
        assert_eq!(libs[0].level, "owner");
        assert!(libs[0].uploads);
        assert_eq!(
            (libs[0].dated, libs[0].undated, libs[0].trashed),
            (10, 2, 1)
        );
        assert!(!libs[1].uploads);
        assert_eq!(libs[1].level, "reader");
        assert_eq!(libraries_path(), "api/v1/libraries");
    }

    #[test]
    fn an_asset_in_full_reads_its_item_fields_and_its_size() {
        let asset = read_asset(
            r#"{"id":"01J","mime":"image/heic","version":"3f2a","thumb":true,"live_video":true,"sort_ts":1,"width":4032,"height":3024,"camera_make":"Apple","camera_model":"iPhone 15","title":"Beach","imported_at":"2026-12-02T22:30:00Z","files":[]}"#.into(),
        )
        .unwrap();
        assert_eq!(asset.item.id, "01J");
        assert!(asset.item.thumb && asset.item.live_video);
        assert_eq!((asset.width, asset.height), (Some(4032), Some(3024)));
        assert_eq!(asset.camera_model.as_deref(), Some("iPhone 15"));
        assert_eq!(asset.title.as_deref(), Some("Beach"));
        assert_eq!(asset.description, None);
        assert!(asset.albums.is_empty() && asset.tags.is_empty() && asset.files.is_empty());
        assert_eq!((asset.gps, asset.captured_offset_min), (None, None));
        assert_eq!(asset.trashed_at, None);
        assert!(!asset.copy);
        assert_eq!(
            asset.faces, None,
            "a library that finds no faces says nothing of them"
        );
    }

    #[test]
    fn an_asset_of_a_library_that_finds_faces_reads_each_face_its_person_and_how_it_stands() {
        use crate::faces::{FaceBox, FaceState};
        let asset = read_asset(
            r#"{"id":"01J","mime":"image/jpeg","version":"v1","faces":[
                 {"box":[1200,800,900,1100],"person_id":"P1","name":"Mum","state":"assigned"},
                 {"box":[5000,800,900,1100],"state":"suggested","person_id":"P2","name":"Dad"},
                 {"box":[7000,800,900,1100],"state":"unknown"},
                 {"box":[9000,800,900,1100],"state":"something a later server knows"}]}"#
                .into(),
        )
        .unwrap();
        let faces = asset.faces.unwrap();
        assert_eq!(faces.len(), 4);
        assert_eq!(
            faces[0].face_box,
            FaceBox {
                x: 1200,
                y: 800,
                w: 900,
                h: 1100
            }
        );
        assert_eq!(faces[0].state, FaceState::Assigned);
        assert_eq!(faces[0].name.as_deref(), Some("Mum"));
        assert_eq!(faces[1].state, FaceState::Suggested);
        assert_eq!(faces[1].person_id.as_deref(), Some("P2"));
        assert_eq!(faces[2].state, FaceState::Unknown);
        assert_eq!((&faces[2].person_id, &faces[2].name), (&None, &None));
        assert_eq!(
            faces[3].state,
            FaceState::Unknown,
            "a state this build does not know"
        );
        let none =
            read_asset(r#"{"id":"01J","mime":"image/jpeg","version":"v1","faces":[]}"#.into())
                .unwrap();
        assert_eq!(none.faces, Some(vec![]), "faces on, none to show");
    }

    #[test]
    fn an_asset_in_full_reads_its_albums_tags_files_place_offset_and_trash_time() {
        let asset = read_asset(
            r#"{"id":"01J","mime":"image/heic","version":"3f2a","albums":["A1","A2"],"tags":["sea","sun"],"files":[{"role":"original","mime":"image/heic","size":2048,"content_hash":"ab12","name":"IMG_1.HEIC"},{"role":"live_video","mime":"video/quicktime","size":99,"content_hash":"cd34"}],"gps":{"lat":48.85,"lon":2.35},"captured_offset_min":-480,"trashed_at":"2026-12-01T10:00:00Z","copy":true}"#.into(),
        )
        .unwrap();
        assert_eq!(asset.albums, vec!["A1", "A2"]);
        assert_eq!(asset.tags, vec!["sea", "sun"]);
        assert_eq!(asset.files.len(), 2);
        assert_eq!(asset.files[0].role, "original");
        assert_eq!(asset.files[0].size, 2048);
        assert_eq!(asset.files[0].content_hash, "ab12");
        assert_eq!(asset.files[0].name.as_deref(), Some("IMG_1.HEIC"));
        assert_eq!(asset.files[1].name, None);
        assert_eq!(
            asset.gps,
            Some(Gps {
                lat: 48.85,
                lon: 2.35
            })
        );
        assert_eq!(asset.captured_offset_min, Some(-480));
        assert_eq!(asset.trashed_at.as_deref(), Some("2026-12-01T10:00:00Z"));
        assert!(asset.copy);
    }

    #[test]
    fn a_trash_thumbnail_address_asks_for_the_trash() {
        assert_eq!(
            trash_thumbnail_path("01J".into(), 256, Some("3f2a".into())).unwrap(),
            "t/01J/256?v=3f2a&trash=1"
        );
        assert_eq!(
            trash_thumbnail_path("01J".into(), 1440, None).unwrap(),
            "t/01J/1440?trash=1"
        );
        assert!(trash_thumbnail_path("01J".into(), 512, None).is_err());
    }

    #[test]
    fn a_path_refuses_a_slug_the_server_would_refuse() {
        assert!(months_path("Family".into()).is_err());
        assert!(month_path("Family".into(), "2026-01".into(), None, None).is_err());
        assert!(undated_path("Family".into(), None, None).is_err());
        assert_eq!(
            months_path("family".into()).unwrap(),
            "api/v1/libraries/family/months"
        );
        assert_eq!(asset_path("01J".into()), "api/v1/assets/01J");
    }
}
