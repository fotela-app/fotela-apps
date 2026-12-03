//! The content hash the server knows files by: BLAKE3 of the bytes, 64 lower-case hex
//! characters (`fotela_protocol::ContentHash`). Sent as `Fotela-Content-Hash`, and asked about
//! with `has` before uploading.

use std::fs::File;

use crate::CoreError;

/// The content hash of a file, read in pieces so a large video does not have to fit in memory.
#[uniffi::export]
pub fn content_hash_of_file(path: String) -> Result<String, CoreError> {
    let mut hasher = blake3::Hasher::new();
    hasher.update_reader(File::open(path)?)?;
    Ok(fotela_protocol::ContentHash::from_bytes(hasher.finalize().as_bytes()).to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_hash_of_a_file_is_the_servers_content_hash_of_its_bytes() {
        let dir = std::env::temp_dir().join(format!("fotela-core-hash-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let empty = dir.join("empty");
        std::fs::write(&empty, b"").unwrap();
        // BLAKE3 of no bytes, as the server's own tests write it.
        assert_eq!(
            content_hash_of_file(empty.to_string_lossy().into_owned()).unwrap(),
            "af1349b9f5f9a1a6a0404dea36dcc9499bcb25c9adc112b7cc9a93cae41f3262"
        );
        let big = dir.join("big");
        let bytes: Vec<u8> = (0..3_000_000u32).map(|i| (i % 251) as u8).collect();
        std::fs::write(&big, &bytes).unwrap();
        let hash = content_hash_of_file(big.to_string_lossy().into_owned()).unwrap();
        assert_eq!(hash, blake3::hash(&bytes).to_hex().as_str());
        assert!(fotela_protocol::ContentHash::parse(&hash).is_ok());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn a_file_that_cannot_be_read_is_an_error_not_a_hash() {
        assert!(matches!(
            content_hash_of_file("/nonexistent/fotela".into()),
            Err(CoreError::Io { .. })
        ));
    }
}
