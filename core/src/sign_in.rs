//! Signing a browser in from this phone, reading the code that logs this phone in, and setting a
//! new password from it (the app contract, "Signing in with a phone", "Adding a phone with a code"
//! and `POST /api/v1/account/password`). The platform scans or opens the link, asks for Face ID
//! and makes the requests; this reads the link, builds every path and body and reads every
//! answer. A code is passed through to the caller and kept nowhere.

use crate::CoreError;
use serde_json::json;
use std::fmt;
use std::net::Ipv6Addr;

/// One kind of link the page shows as a QR code: `<start>#o=<origin>&c=<code>`.
struct LinkKind {
    start: &'static str,
    /// What its codes start with, before 64 lower-case hexadecimal characters.
    code_prefix: &'static str,
}

const SIGN_IN: LinkKind = LinkKind {
    start: "fotela://sign-in",
    code_prefix: "si1_",
};
const PHONE: LinkKind = LinkKind {
    start: "fotela://phone",
    code_prefix: "pc1_",
};

/// What a sign-in link holds.
#[derive(Clone, PartialEq, Eq, uniffi::Record)]
#[uniffi::export(Debug)]
pub struct SignInLink {
    /// The address of the server the browser is on, as the page wrote it: scheme, host and port.
    pub origin: String,
    /// `si1_` and 64 lower-case hexadecimal characters.
    pub code: String,
}

/// What a link of "Add a phone" holds.
#[derive(Clone, PartialEq, Eq, uniffi::Record)]
#[uniffi::export(Debug)]
pub struct AddPhoneLink {
    /// The address this phone uses for the server: scheme, host and port, nothing after them. The
    /// rule for a typed address (`check_server_address`) still has to be asked.
    pub origin: String,
    /// The server as a person is asked about it: `server_name` of `origin`.
    pub server_name: String,
    /// `pc1_` and 64 lower-case hexadecimal characters. It logs one phone in, once.
    pub code: String,
}

// The codes must not reach a log through `{:?}`, nor through Kotlin's `toString()` and Swift's
// `debugDescription`, which UniFFI takes from here.
impl fmt::Debug for SignInLink {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("SignInLink")
            .field("origin", &self.origin)
            .finish_non_exhaustive()
    }
}

impl fmt::Debug for AddPhoneLink {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("AddPhoneLink")
            .field("origin", &self.origin)
            .finish_non_exhaustive()
    }
}

/// What a scanned QR code, or a link the app was opened with, is.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
#[uniffi::export(Debug)]
pub enum FotelaLink {
    /// From "Add a phone": logs this phone in.
    Phone { link: AddPhoneLink },
    /// From the login page of a browser, which asks a logged-in phone to sign it in.
    SignIn { link: SignInLink },
    /// Anything else, a link of the two kinds that is not whole among them.
    Other,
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
    let (origin, code) = read_link(&link, &SIGN_IN)?;
    Ok(SignInLink { origin, code })
}

/// Tells what was scanned or opened, and reads it: `fotela://phone#o=<origin>&c=<code>` of "Add a
/// phone", or the sign-in link `read_sign_in_link` reads.
#[uniffi::export]
pub fn read_fotela_link(text: String) -> FotelaLink {
    if let Ok(link) = read_phone_link(&text) {
        FotelaLink::Phone { link }
    } else if let Ok(link) = read_sign_in_link(text) {
        FotelaLink::SignIn { link }
    } else {
        FotelaLink::Other
    }
}

fn read_phone_link(link: &str) -> Result<AddPhoneLink, CoreError> {
    let (origin, code) = read_link(link, &PHONE)?;
    // The phone goes to this address, where a sign-in link's is only compared. So it must be
    // written as the server writes its own: what the person is asked about is then where it goes.
    if !is_plain_origin(&origin) {
        return Err(invalid("the link's server address is not one"));
    }
    Ok(AddPhoneLink {
        server_name: server_name(origin.clone()),
        origin,
        code,
    })
}

/// The origin and the code of a link of one kind. No error has any of the link's text in it but
/// the names of its keys.
fn read_link(link: &str, kind: &LinkKind) -> Result<(String, String), CoreError> {
    let (head, fragment) = link
        .split_once('#')
        .ok_or_else(|| invalid("the link has no code"))?;
    let head = head.strip_suffix('/').unwrap_or(head);
    if !head.eq_ignore_ascii_case(kind.start) {
        return Err(invalid(format!("this is not a {} link", kind.start)));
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
    if !well_formed_code(&code, kind.code_prefix) {
        return Err(invalid("the link's code is not one"));
    }
    Ok((origin, code))
}

/// Whether `origin` is written as the server writes its own: scheme, host and port in lower case,
/// the scheme's own port left out, nothing after them, and a host of letters, digits, dots and
/// hyphens or an IPv6 address.
fn is_plain_origin(origin: &str) -> bool {
    let Some((scheme, host, _)) = origin_parts(origin) else {
        return false;
    };
    let host_is_one = match host.strip_prefix('[').and_then(|h| h.strip_suffix(']')) {
        Some(inside) => inside.parse::<Ipv6Addr>().is_ok(),
        None => host
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'-')),
    };
    host_is_one && origin == format!("{scheme}://{}", server_name(origin.to_string()))
}

/// A server as a person is told of it, "Log in to photos.example?": the host of its address, and
/// the port when it is not the scheme's own. Text that is no address stays as it is.
#[uniffi::export]
pub fn server_name(address: String) -> String {
    match origin_parts(&address) {
        Some((scheme, host, port)) if port != scheme_port(&scheme) => format!("{host}:{port}"),
        Some((_, host, _)) => host,
        None => address,
    }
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
    if !matches!(scheme.as_str(), "http" | "https") {
        return None;
    }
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
        None => scheme_port(&scheme),
        Some(port) => port.parse().ok()?,
    };
    Some((scheme, host.to_ascii_lowercase(), port))
}

/// The port an `http` or `https` address has when it names none.
fn scheme_port(scheme: &str) -> u16 {
    if scheme == "http" { 80 } else { 443 }
}

fn well_formed_code(code: &str, prefix: &str) -> bool {
    code.strip_prefix(prefix).is_some_and(|rest| {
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

/// `POST /api/v1/account/password`: 204; every other device and browser of the account is signed
/// out, and this phone keeps its token. `needs_current_password` says before asking whether the
/// person has to give the current one, `current_password_failure` what another answer means.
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

/// `{"new"}`, or `{"current", "new"}` with the password the account has now, which a phone added
/// by a code must give. Err for a new password the server would refuse.
#[uniffi::export(default(current = None))]
pub fn new_password_body(new: String, current: Option<String>) -> Result<String, CoreError> {
    if let Some(why) = check_new_password(new.clone(), new.clone()) {
        return Err(invalid(why));
    }
    Ok(match current {
        Some(current) => json!({ "current": current, "new": new }),
        None => json!({ "new": new }),
    }
    .to_string())
}

/// Why the server refused a request that carries the account's current password, or should have.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum CurrentPasswordFailure {
    /// It was left out: ask for it and send the request again.
    CurrentNeeded,
    /// The current password that was sent is not the account's.
    CurrentWrong,
    /// Too many wrong ones: wait, in seconds when the server says how many.
    Wait { seconds: Option<i64> },
    /// Anything else, as on any other request.
    Other,
}

/// What a failed `POST /api/v1/account/password` means, or a failed request of an administrator that
/// gives power away (`invitation_body`, `account_change_body`, `reset_link_body`), from its status,
/// its error's code and its `Retry-After`.
#[uniffi::export]
pub fn current_password_failure(
    status: u16,
    code: Option<String>,
    retry_after: Option<i64>,
) -> CurrentPasswordFailure {
    match (status, code.as_deref()) {
        (400, Some("current_needed")) => CurrentPasswordFailure::CurrentNeeded,
        (403, Some("wrong_current")) => CurrentPasswordFailure::CurrentWrong,
        (429, _) => CurrentPasswordFailure::Wait {
            seconds: retry_after,
        },
        _ => CurrentPasswordFailure::Other,
    }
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

    fn phone_code() -> String {
        format!("pc1_{}", "0a".repeat(32))
    }

    fn phone_link(origin: &str) -> String {
        format!("fotela://phone#o={origin}&c={}", phone_code())
    }

    #[test]
    fn a_phone_link_gives_the_server_its_name_and_the_code() {
        for (origin, address, name) in [
            (
                "https%3A%2F%2Fphotos.example",
                "https://photos.example",
                "photos.example",
            ),
            (
                "http%3A%2F%2F192.168.1.20%3A8470",
                "http://192.168.1.20:8470",
                "192.168.1.20:8470",
            ),
            (
                "http://[fd00::1]:8470&later=1",
                "http://[fd00::1]:8470",
                "[fd00::1]:8470",
            ),
        ] {
            assert_eq!(
                read_fotela_link(phone_link(origin)),
                FotelaLink::Phone {
                    link: AddPhoneLink {
                        origin: address.into(),
                        server_name: name.into(),
                        code: phone_code(),
                    }
                }
            );
        }
    }

    #[test]
    fn a_sign_in_link_a_phone_link_and_any_other_code_are_told_apart() {
        let o = "o=https%3A%2F%2Fa.example";
        let sign_in = format!("fotela://sign-in#{o}&c={}", code());
        assert_eq!(
            read_fotela_link(sign_in.clone()),
            FotelaLink::SignIn {
                link: read_sign_in_link(sign_in).unwrap()
            }
        );
        let phone = phone_link("https%3A%2F%2Fa.example");
        assert!(read_sign_in_link(phone).is_err());
        for other in [
            "",
            "https://photos.example/join#t=1",
            "WIFI:S:home;T:WPA;P:secret;;",
            "fotela://something-later#c=1",
        ] {
            assert_eq!(read_fotela_link(other.into()), FotelaLink::Other, "{other}");
        }
    }

    #[test]
    fn a_phone_link_that_is_not_the_pages_is_refused_and_its_code_told_to_nobody() {
        let o = "o=https%3A%2F%2Fa.example";
        let c = phone_code();
        for link in [
            format!("fotela://phone?{o}&c={c}"),
            format!("fotela://phones#{o}&c={c}"),
            format!("https://phone#{o}&c={c}"),
            format!("fotela://phone#{o}"),
            format!("fotela://phone#c={c}"),
            format!("fotela://phone#{o}&c={}", code()),
            format!("fotela://sign-in#{o}&c={c}"),
            format!("fotela://phone#{o}&c={}", c.to_uppercase()),
            format!("fotela://phone#{o}&c={c}0"),
            format!("fotela://phone#{o}&c={}", &c[..66]),
            format!("fotela://phone#{o}&c={c}&c={c}"),
            format!("fotela://phone#{o}&{o}&c={c}"),
            format!("fotela://phone#{o}&c={c}%ZZ"),
            format!("fotela://phone#{o}&c={c}%FF"),
            phone_link("ftp%3A%2F%2Fa.example"),
        ] {
            assert_eq!(
                read_fotela_link(link.clone()),
                FotelaLink::Other,
                "a link that must be refused was read"
            );
            for error in [
                read_phone_link(&link).unwrap_err(),
                read_sign_in_link(link).unwrap_err(),
            ] {
                assert!(!format!("{error} {error:?}").contains("0a0a"), "{error}");
            }
        }
    }

    #[test]
    fn a_phone_link_goes_only_where_the_person_is_told_it_goes() {
        for origin in [
            "https://photos.example/",
            "https://photos.example/elsewhere",
            "https://photos.example?x",
            "https://photos.example@evil.example",
            "https://evil.example\\.photos.example",
            "https://evil.example%2F.photos.example",
            "https://evil.example%23.photos.example",
            "https://photos.example%20",
            "https://photos.example%0A",
            "https://%E2%80%AEelpmaxe.sotohp",
            "https://ph\u{43e}tos.example",
            "https://[photos.example]",
            "https://[::1]evil.example",
            "https://photos.example:%2B8470",
            "https://photos.example:",
        ] {
            assert_eq!(
                read_fotela_link(phone_link(origin)),
                FotelaLink::Other,
                "{origin}"
            );
        }
    }

    #[test]
    fn a_code_is_not_printed_with_its_link() {
        let phone = read_fotela_link(phone_link("https%3A%2F%2Fa.example"));
        let sign_in = read_fotela_link(format!(
            "fotela://sign-in#o=https%3A%2F%2Fa.example&c={}",
            code()
        ));
        for link in [phone, sign_in] {
            let printed = format!("{link:?}");
            assert!(printed.contains("https://a.example"), "{printed}");
            assert!(!printed.contains("0a0a"));
        }
    }

    #[test]
    fn a_server_is_named_by_its_host_and_a_port_that_is_not_the_schemes_own() {
        for (address, name) in [
            ("https://Photos.Example/", "photos.example"),
            ("https://photos.example:443", "photos.example"),
            ("https://photos.example:8445", "photos.example:8445"),
            ("http://nas.local:80", "nas.local"),
            ("http://nas.local:443", "nas.local:443"),
            ("http://[fd00::1]:8470/", "[fd00::1]:8470"),
            ("not an address", "not an address"),
        ] {
            assert_eq!(server_name(address.into()), name);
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
            new_password_body("12345678".into(), None).unwrap(),
            r#"{"new":"12345678"}"#
        );
        assert!(new_password_body("short".into(), None).is_err());
    }

    #[test]
    fn the_current_password_goes_with_the_new_one_as_it_was_typed() {
        let body = new_password_body("12345678".into(), Some(" o\"ld ".into())).unwrap();
        let body: serde_json::Value = serde_json::from_str(&body).unwrap();
        assert_eq!(body, json!({ "current": " o\"ld ", "new": "12345678" }));
        assert!(new_password_body("short".into(), Some("old".into())).is_err());
    }

    #[test]
    fn a_new_password_refused_for_want_of_the_current_one_is_told_from_other_failures() {
        let why =
            |status, code: &str| current_password_failure(status, Some(code.into()), Some(30));
        assert_eq!(
            why(400, "current_needed"),
            CurrentPasswordFailure::CurrentNeeded
        );
        assert_eq!(
            why(403, "wrong_current"),
            CurrentPasswordFailure::CurrentWrong
        );
        assert_eq!(
            why(429, "too_many_attempts"),
            CurrentPasswordFailure::Wait { seconds: Some(30) }
        );
        for (status, code) in [
            (400, "bad_request"),
            (401, "log_in"),
            (403, "wrong_host"),
            (403, "not_from_page"),
            (503, "busy"),
        ] {
            assert_eq!(why(status, code), CurrentPasswordFailure::Other, "{code}");
        }
        assert_eq!(
            current_password_failure(400, None, None),
            CurrentPasswordFailure::Other
        );
    }
}
