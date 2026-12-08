//! The server itself, for an administrator (the app contract, `GET /api/v1/server`): its version,
//! how long it has run, what it takes of the computer it runs on, and what each library holds. The
//! platform asks the server; this builds the address and reads the answer.

use crate::library::read;

/// The answer of `GET /api/v1/server`. Fields this version does not know are ignored.
#[derive(Debug, Clone, PartialEq, serde::Deserialize, uniffi::Record)]
pub struct ServerState {
    pub version: String,
    pub uptime_seconds: u64,
    pub resources: ServerResources,
    #[serde(default)]
    pub libraries: Vec<LibraryCounts>,
}

/// What the server takes of its computer, in bytes where it is a size. None where the server
/// cannot tell on its system.
#[derive(Debug, Clone, PartialEq, serde::Deserialize, uniffi::Record)]
pub struct ServerResources {
    pub cpu_cores: u32,
    /// Over the last 1, 5 and 15 minutes.
    pub load_average: Option<Vec<f64>>,
    /// The server's own share of all the cores together, 0 to 100.
    pub process_cpu_percent: Option<f64>,
    pub memory_total: u64,
    pub memory_available: u64,
    /// The server's own.
    pub process_memory: Option<u64>,
    /// The file system that holds the data directory; 0 when the server cannot read it.
    pub disk_total: u64,
    pub disk_available: u64,
    pub originals_bytes: Option<u64>,
    pub thumbnails_bytes: Option<u64>,
    pub index_bytes: Option<u64>,
}

/// One library as `fotela status` counts it, from the server's index.
#[derive(Debug, Clone, PartialEq, Eq, serde::Deserialize, uniffi::Record)]
pub struct LibraryCounts {
    pub slug: String,
    pub name: String,
    /// Not counting the trash.
    pub assets: u64,
    pub trashed: u64,
    pub albums: u64,
    /// The size of its originals.
    pub bytes: u64,
}

/// The path of the server's own state, relative to the server's base address.
#[uniffi::export]
pub fn server_path() -> String {
    "api/v1/server".into()
}

/// Reads the answer of `GET /api/v1/server`.
#[uniffi::export]
pub fn read_server(json: String) -> Result<ServerState, crate::CoreError> {
    read(&json)
}

#[cfg(test)]
mod tests {
    use super::*;

    const FULL: &str = r#"{
        "version": "0.0.1",
        "uptime_seconds": 1234,
        "resources": {
            "cpu_cores": 10,
            "load_average": [1.2, 0.9, 0.7],
            "process_cpu_percent": 3.5,
            "memory_total": 34359738368,
            "memory_available": 12345678901,
            "process_memory": 123456789,
            "disk_total": 1000000000000,
            "disk_available": 400000000000,
            "originals_bytes": 123,
            "thumbnails_bytes": 456,
            "index_bytes": 789
        },
        "libraries": [
            {"slug": "family", "library_id": "01JDLIB", "name": "Family", "assets": 29151, "trashed": 2,
             "blobs": 29151, "bytes": 628888371, "albums": 3, "journal_seq": 41}
        ]
    }"#;

    #[test]
    fn the_server_answer_is_read_in_full() {
        let state = read_server(FULL.into()).unwrap();
        assert_eq!(
            state,
            ServerState {
                version: "0.0.1".into(),
                uptime_seconds: 1234,
                resources: ServerResources {
                    cpu_cores: 10,
                    load_average: Some(vec![1.2, 0.9, 0.7]),
                    process_cpu_percent: Some(3.5),
                    memory_total: 34359738368,
                    memory_available: 12345678901,
                    process_memory: Some(123456789),
                    disk_total: 1000000000000,
                    disk_available: 400000000000,
                    originals_bytes: Some(123),
                    thumbnails_bytes: Some(456),
                    index_bytes: Some(789),
                },
                libraries: vec![LibraryCounts {
                    slug: "family".into(),
                    name: "Family".into(),
                    assets: 29151,
                    trashed: 2,
                    albums: 3,
                    bytes: 628888371,
                }],
            }
        );
        assert_eq!(server_path(), "api/v1/server");
    }

    #[test]
    fn what_the_server_cannot_tell_is_none_whether_null_or_left_out() {
        let nulls = read_server(
            r#"{"version":"0.0.1","uptime_seconds":5,"libraries":[],"resources":{"cpu_cores":4,
                "load_average":null,"process_cpu_percent":null,"memory_total":8,"memory_available":2,
                "process_memory":null,"disk_total":100,"disk_available":40,"originals_bytes":null,
                "thumbnails_bytes":null,"index_bytes":null}}"#
                .into(),
        )
        .unwrap();
        let absent = read_server(
            r#"{"version":"0.0.1","uptime_seconds":5,"resources":{"cpu_cores":4,"memory_total":8,
                "memory_available":2,"disk_total":100,"disk_available":40}}"#
                .into(),
        )
        .unwrap();
        assert_eq!(nulls, absent);
        let r = &nulls.resources;
        assert_eq!(r.load_average, None);
        assert_eq!(r.process_cpu_percent, None);
        assert_eq!(r.process_memory, None);
        assert_eq!(
            (r.originals_bytes, r.thumbnails_bytes, r.index_bytes),
            (None, None, None)
        );
        assert!(absent.libraries.is_empty());
    }

    #[test]
    fn keys_this_version_does_not_know_are_ignored() {
        let with_more = FULL.replacen(
            r#""version": "0.0.1","#,
            r#""version": "0.0.1", "started": "2026-12-08T00:00:00Z", "gpu": {"cores": 16},"#,
            1,
        );
        assert_eq!(
            read_server(with_more).unwrap(),
            read_server(FULL.into()).unwrap()
        );
    }

    #[test]
    fn an_answer_without_what_is_always_there_is_refused() {
        assert!(read_server(r#"{"version":"0.0.1","uptime_seconds":5}"#.into()).is_err());
        let no_disk = FULL.replacen(r#""disk_total": 1000000000000,"#, "", 1);
        assert!(read_server(no_disk).is_err());
        assert!(read_server("not json".into()).is_err());
    }
}
