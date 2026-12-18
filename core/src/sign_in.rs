//! Signing a browser in from this phone, and setting a new password from it (the app contract,
//! "Signing in with a phone" and `POST /api/v1/account/password`). The platform opens the link,
//! asks for Face ID and makes the requests; this reads the link, builds every path and body and
//! reads every answer. A code is passed through to the caller and kept nowhere.

use crate::CoreError;
use serde_json::json;

const CODE_PREFIX: &str = "si1_";
/// What the page's link starts with, before its fragment.
const LINK_START: &str = "fotela://sign-in";

/// What a sign-in link holds.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SignInLink {
    /// The address of the server the browser is on, as the page wrote it: scheme, host and port.
    pub origin: String,
    /// `si1_` and 64 lower-case hexadecimal characters.
    pub code: String,
}

fn invalid(message: impl Into<String>) -> CoreError {
    CoreError::Invalid {
        message: message.into(),
    }
}

/// Reads `fotela://sign-in#o=<origin>&c=<code>`, the link of the page's QR code. Keys other than
/// `o` and `c` are passed over, so that a later page may add some.
#[uniffi::export]
pub fn read_sign_in_link(link: String) -> Result<SignInLink, CoreError> {
    let (head, fragment) = link
        .split_once('#')
        .ok_or_else(|| invalid("the link has no code"))?;
    let head = head.strip_suffix('/').unwrap_or(head);
    if !head.eq_ignore_ascii_case(LINK_START) {
        return Err(invalid("this is not a fotela sign-in link"));
    }
    let (mut origin, mut code) = (None, None);
    for pair in fragment.split('&').filter(|p| !p.is_empty()) {
        let (key, value) = pair.split_once('=').unwrap_or((pair, ""));
        let slot = match key {
            "o" => &mut origin,
            "c" => &mut code,
            _ => continue,
        };
        if slot.replace(decode(value)?).is_some() {
            return Err(invalid(format!("the link names \"{key}\" twice")));
        }
    }
    let origin = origin.ok_or_else(|| invalid("the link names no server"))?;
    let code = code.ok_or_else(|| invalid("the link has no code"))?;
    if origin_parts(&origin).is_none() {
        return Err(invalid("the link's server address is not one"));
    }
    if !well_formed_code(&code) {
        return Err(invalid("the link's code is not one"));
    }
    Ok(SignInLink { origin, code })
}

/// Whether the link's `origin` is the server at `base` (this phone's server address): the same
/// scheme, host and port, a port left out being the scheme's own. A path in `base` is passed over.
#[uniffi::export]
pub fn same_server(origin: String, base: String) -> bool {
    match (origin_parts(&origin), origin_parts(&base)) {
        (Some(a), Some(b)) => a == b,
        _ => false,
    }
}

/// Scheme, host and port of an `http` or `https` address, lower-cased; `None` for anything else.
pub(crate) fn origin_parts(address: &str) -> Option<(String, String, u16)> {
    let (scheme, rest) = address.split_once("://")?;
    let scheme = scheme.to_ascii_lowercase();
    let default_port = match scheme.as_str() {
        "http" => 80,
        "https" => 443,
        _ => return None,
    };
    let authority = rest.split(['/', '?', '#']).next().unwrap_or("");
    if authority.is_empty() || authority.contains('@') {
        return None;
    }
    // `[::1]:8445`, `[::1]`, `host:8445`, `host`.
    let (host, port) = if let Some(inside) = authority.strip_prefix('[') {
        let (host, after) = inside.split_once(']')?;
        (format!("[{host}]"), after.strip_prefix(':'))
    } else {
        match authority.split_once(':') {
            Some((host, port)) => (host.to_string(), Some(port)),
            None => (authority.to_string(), None),
        }
    };
    if host.is_empty() || host == "[]" {
        return None;
    }
    let port = match port {
        None => default_port,
        Some(port) => port.parse().ok()?,
    };
    Some((scheme, host.to_ascii_lowercase(), port))
}

fn well_formed_code(code: &str) -> bool {
    code.strip_prefix(CODE_PREFIX).is_some_and(|rest| {
        rest.len() == 64 && rest.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'))
    })
}

/// Undoes `encodeURIComponent`: `%XX` sequences into bytes, which must make UTF-8.
fn decode(text: &str) -> Result<String, CoreError> {
    let bytes = text.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' {
            let pair = text
                .get(i + 1..i + 3)
                .and_then(|h| u8::from_str_radix(h, 16).ok())
                .ok_or_else(|| invalid("the link is not encoded right"))?;
            out.push(pair);
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8(out).map_err(|_| invalid("the link is not encoded right"))
}

/// `POST /api/v1/sign-in/look`: what the phone is asked.
#[uniffi::export]
pub fn sign_in_look_path() -> String {
    "api/v1/sign-in/look".to_string()
}

#[uniffi::export]
pub fn sign_in_look_body(code: String) -> String {
    json!({ "code": code }).to_string()
}

/// What a browser asks, from `look`.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SignInAsking {
    /// The browser and its system in a few words, from its `User-Agent`: "Safari on Mac".
    pub browser: String,
    /// The address the browser asked from, as the server saw it.
    pub address: String,
    /// When the browser asked, in seconds since 1970 UTC.
    pub started: i64,
    /// Three different numbers, one of them the browser's, in the order to show them. `u32`, not
    /// `u8`: UniFFI hands a list of bytes to Swift as `Data`.
    pub choices: Vec<u32>,
}

#[derive(serde::Deserialize)]
struct RawAsking {
    browser: String,
    address: String,
    started: String,
    choices: Vec<u32>,
}

#[uniffi::export]
pub fn read_sign_in_asking(json: String) -> Result<SignInAsking, CoreError> {
    let raw: RawAsking = serde_json::from_str(&json).map_err(|e| invalid(e.to_string()))?;
    let started = raw
        .started
        .parse::<jiff::Timestamp>()
        .map_err(|e| invalid(e.to_string()))?
        .as_second();
    if raw.choices.len() != 3 {
        return Err(invalid("a sign-in offers three numbers"));
    }
    Ok(SignInAsking {
        browser: browser_name(&raw.browser),
        address: raw.address,
        started,
        choices: raw.choices,
    })
}

/// A `User-Agent` in a few words: the browser, and the system when it is known.
fn browser_name(agent: &str) -> String {
    let has = |part: &str| agent.contains(part);
    let browser = if has("Edg/") || has("EdgiOS/") || has("EdgA/") {
        Some("Edge")
    } else if has("OPR/") || has("OPiOS/") {
        Some("Opera")
    } else if has("Firefox/") || has("FxiOS/") {
        Some("Firefox")
    } else if has("CriOS/") || has("Chrome/") {
        Some("Chrome")
    } else if has("Safari/") && has("Version/") {
        Some("Safari")
    } else {
        None
    };
    let system = if has("iPhone") {
        Some("iPhone")
    } else if has("iPad") {
        Some("iPad")
    } else if has("Android") {
        Some("Android")
    } else if has("Windows") {
        Some("Windows")
    } else if has("CrOS") {
        Some("ChromeOS")
    } else if has("Macintosh") || has("Mac OS X") {
        Some("Mac")
    } else if has("Linux") {
        Some("Linux")
    } else {
        None
    };
    match (browser, system) {
        (Some(b), Some(s)) => format!("{b} on {s}"),
        (Some(b), None) => b.to_string(),
        (None, Some(s)) => format!("A browser on {s}"),
        (None, None) => "A browser".to_string(),
    }
}

/// `POST /api/v1/sign-in/approve`: 204, 403 `wrong_number` (the request is ended), 404.
#[uniffi::export]
pub fn sign_in_approve_path() -> String {
    "api/v1/sign-in/approve".to_string()
}

/// `{"code", "answer": "yes", "number"}` with a number, `{"code", "answer": "no"}` without.
#[uniffi::export]
pub fn sign_in_approve_body(code: String, number: Option<u32>) -> String {
    match number {
        Some(number) => json!({ "code": code, "answer": "yes", "number": number }),
        None => json!({ "code": code, "answer": "no" }),
    }
    .to_string()
}

/// `POST /api/v1/account/password`: 204; from this phone's token no current password is asked,
/// every other device and browser of the account is signed out, and this phone keeps its token.
#[uniffi::export]
pub fn own_password_path() -> String {
    "api/v1/account/password".to_string()
}

/// Why a new password will not do, for the form to show before sending; `None` when it will.
/// The server's rule: 8 to 256 bytes.
#[uniffi::export]
pub fn check_new_password(new: String, again: String) -> Option<String> {
    if new.len() < 8 {
        Some("At least 8 characters.".to_string())
    } else if new.len() > 256 {
        Some("Too long: 256 bytes at most.".to_string())
    } else if new != again {
        Some("The two are not the same.".to_string())
    } else {
        None
    }
}

/// `{"new"}`; Err for a password the server would refuse.
#[uniffi::export]
pub fn new_password_body(new: String) -> Result<String, CoreError> {
    if let Some(why) = check_new_password(new.clone(), new.clone()) {
        return Err(invalid(why));
    }
    Ok(json!({ "new": new }).to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn code() -> String {
        format!("si1_{}", "0a".repeat(32))
    }

    #[test]
    fn the_pages_link_gives_the_server_and_the_code() {
        let link = format!(
            "fotela://sign-in#o=https%3A%2F%2Fphotos.example%3A8445&c={}",
            code()
        );
        assert_eq!(
            read_sign_in_link(link).unwrap(),
            SignInLink {
                origin: "https://photos.example:8445".into(),
                code: code(),
            }
        );
        let plain = format!(
            "FOTELA://sign-in/#c={}&o=http://192.168.1.5:8470&later=1",
            code()
        );
        assert_eq!(
            read_sign_in_link(plain).unwrap().origin,
            "http://192.168.1.5:8470"
        );
    }

    #[test]
    fn a_link_that_is_not_the_pages_is_refused() {
        let o = "o=https%3A%2F%2Fa.example";
        for link in [
            format!("fotela://sign-in?{o}&c={}", code()),
            format!("fotela://join#{o}&c={}", code()),
            format!("https://sign-in#{o}&c={}", code()),
            format!("fotela://sign-in#{o}"),
            format!("fotela://sign-in#c={}", code()),
            format!("fotela://sign-in#{o}&c=si1_{}", "0A".repeat(32)),
            format!("fotela://sign-in#{o}&c=si1_{}", "0a".repeat(31)),
            format!("fotela://sign-in#{o}&c={}&c={}", code(), code()),
            format!("fotela://sign-in#o=ftp%3A%2F%2Fa.example&c={}", code()),
            format!(
                "fotela://sign-in#o=https%3A%2F%2Fu%40a.example&c={}",
                code()
            ),
            format!(
                "fotela://sign-in#o=https%3A%2F%2Fa.example%3Ax&c={}",
                code()
            ),
            format!("fotela://sign-in#o=%ZZ&c={}", code()),
            format!("fotela://sign-in#o=%FF&c={}", code()),
        ] {
            assert!(read_sign_in_link(link.clone()).is_err(), "{link}");
        }
    }

    #[test]
    fn the_same_server_is_the_same_scheme_host_and_port() {
        let same = |a: &str, b: &str| same_server(a.into(), b.into());
        assert!(same(
            "https://photos.example:8445",
            "https://photos.example:8445"
        ));
        assert!(same(
            "https://Photos.Example",
            "https://photos.example:443/"
        ));
        assert!(same("http://nas.local", "http://nas.local:80/fotela/"));
        assert!(same("http://[::1]:8470", "http://[::1]:8470"));
        assert!(!same("https://photos.example", "http://photos.example"));
        assert!(!same(
            "https://photos.example:8445",
            "https://photos.example"
        ));
        assert!(!same("https://other.example", "https://photos.example"));
        assert!(!same("not an address", "https://photos.example"));
    }

    #[test]
    fn looking_sends_the_code_and_reads_the_three_numbers() {
        assert_eq!(sign_in_look_path(), "api/v1/sign-in/look");
        assert_eq!(
            sign_in_look_body(code()),
            format!(r#"{{"code":"{}"}}"#, code())
        );
        let answer = read_sign_in_asking(
            r#"{"browser":"Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15","address":"192.168.1.20","started":"2026-12-15T10:00:00Z","choices":[42,17,88]}"#.into(),
        )
        .unwrap();
        assert_eq!(
            answer,
            SignInAsking {
                browser: "Safari on Mac".into(),
                address: "192.168.1.20".into(),
                started: 1_797_328_800,
                choices: vec![42, 17, 88],
            }
        );
        let two =
            r#"{"browser":"","address":"::1","started":"2026-12-15T10:00:00Z","choices":[1,2]}"#;
        assert!(read_sign_in_asking(two.into()).is_err());
    }

    #[test]
    fn a_browser_is_named_by_what_it_and_its_system_are() {
        let cases = [
            (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                "Chrome on Windows",
            ),
            (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0",
                "Edge on Windows",
            ),
            (
                "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0",
                "Firefox on Linux",
            ),
            (
                "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/131.0 Mobile/15E148 Safari/604.1",
                "Chrome on iPhone",
            ),
            (
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36",
                "Chrome on Android",
            ),
            (
                "Mozilla/5.0 (X11; CrOS x86_64 14541.0.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36",
                "Chrome on ChromeOS",
            ),
            ("curl/8.7.1", "A browser"),
            ("", "A browser"),
        ];
        for (agent, name) in cases {
            assert_eq!(browser_name(agent), name, "{agent}");
        }
    }

    #[test]
    fn approving_sends_the_number_and_refusing_sends_none() {
        assert_eq!(sign_in_approve_path(), "api/v1/sign-in/approve");
        let yes: serde_json::Value =
            serde_json::from_str(&sign_in_approve_body(code(), Some(42))).unwrap();
        assert_eq!(yes, json!({"code": code(), "answer": "yes", "number": 42}));
        let no: serde_json::Value =
            serde_json::from_str(&sign_in_approve_body(code(), None)).unwrap();
        assert_eq!(no, json!({"code": code(), "answer": "no"}));
    }

    #[test]
    fn a_new_password_is_8_to_256_bytes_typed_the_same_twice() {
        assert_eq!(own_password_path(), "api/v1/account/password");
        assert!(check_new_password("1234567".into(), "1234567".into()).is_some());
        assert!(check_new_password("12345678".into(), "12345679".into()).is_some());
        assert!(check_new_password("x".repeat(257), "x".repeat(257)).is_some());
        assert_eq!(
            check_new_password("12345678".into(), "12345678".into()),
            None
        );
        assert_eq!(check_new_password("x".repeat(256), "x".repeat(256)), None);
        assert_eq!(
            new_password_body("12345678".into()).unwrap(),
            r#"{"new":"12345678"}"#
        );
        assert!(new_password_body("short".into()).is_err());
    }
}
