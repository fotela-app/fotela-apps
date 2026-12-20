//! A phone as a device of an account: what the server speaks, logging in, whose token it is, the
//! account's devices, and the shape every error answer has (the app contract, "Talking to the
//! server" and "Logging in as a device").

use serde::Deserialize;

use crate::CoreError;

fn read<'a, T: Deserialize<'a>>(json: &'a str) -> Result<T, CoreError> {
    serde_json::from_str(json).map_err(|e| CoreError::Invalid {
        message: e.to_string(),
    })
}

/// Whether this core can sync to the server that answered `GET /api/v1`: a version both speak,
/// and uploads.
#[uniffi::export]
pub fn server_takes_uploads(json: String) -> Result<bool, CoreError> {
    #[derive(Deserialize)]
    struct Raw {
        versions: Vec<u32>,
        #[serde(default)]
        features: Vec<String>,
    }
    let raw: Raw = read(&json)?;
    Ok(crate::api_versions()
        .iter()
        .any(|v| raw.versions.contains(v))
        && raw.features.iter().any(|f| f == "uploads"))
}

/// The path of the devices route: a login is sent there, and the account's devices read.
#[uniffi::export]
pub fn devices_path() -> String {
    "api/v1/devices".into()
}

/// The path of one device. Deleting the phone's own is how an app logs out.
#[uniffi::export]
pub fn device_path(device_id: String) -> String {
    format!("api/v1/devices/{}", crate::library::encode(&device_id))
}

/// The body of a device login. The name is cut to what the server takes (64 characters) and
/// never empty.
#[uniffi::export]
pub fn device_login_body(login: String, password: String, device_name: String) -> String {
    let name: String = device_name.trim().chars().take(64).collect();
    let name = name.trim();
    let name = if name.is_empty() { "fotela" } else { name };
    serde_json::json!({ "login": login, "password": password, "name": name }).to_string()
}

/// A login's answer. The token is in no other answer.
#[derive(Clone, PartialEq, Eq, Deserialize, uniffi::Record)]
pub struct DeviceLogin {
    pub token: String,
    pub device_id: String,
    pub account: DeviceAccount,
}

// The token must not reach a log through `{:?}`.
impl std::fmt::Debug for DeviceLogin {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("DeviceLogin")
            .field("device_id", &self.device_id)
            .field("account", &self.account)
            .finish_non_exhaustive()
    }
}

/// The account a token belongs to.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize, uniffi::Record)]
pub struct DeviceAccount {
    pub account_id: String,
    pub login: String,
    #[serde(default)]
    pub name: Option<String>,
    #[serde(default)]
    pub role: Option<String>,
}

/// Reads the answer of a device login.
#[uniffi::export]
pub fn read_device_login(json: String) -> Result<DeviceLogin, CoreError> {
    read(&json)
}

/// The path that says whose token a request carries.
#[uniffi::export]
pub fn session_path() -> String {
    "api/v1/session".into()
}

/// Reads the answer of `GET /api/v1/session`: the account, or none when nobody is logged in.
#[uniffi::export]
pub fn read_session(json: String) -> Result<Option<DeviceAccount>, CoreError> {
    #[derive(Deserialize)]
    struct Raw {
        #[serde(default)]
        account: Option<DeviceAccount>,
    }
    Ok(read::<Raw>(&json)?.account)
}

/// One phone or program logged in to the account. Times are RFC 3339 in UTC.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize, uniffi::Record)]
pub struct DeviceInfo {
    pub device_id: String,
    pub name: String,
    pub created: String,
    /// Absent when it has not been used since the server started, which is all it remembers.
    #[serde(default)]
    pub last_used: Option<String>,
}

/// Reads the account's devices, in the order the server gives them.
#[uniffi::export]
pub fn read_devices(json: String) -> Result<Vec<DeviceInfo>, CoreError> {
    #[derive(Deserialize)]
    struct Raw {
        devices: Vec<DeviceInfo>,
    }
    Ok(read::<Raw>(&json)?.devices)
}

/// The body of an answer of 400 or more: a sentence for people and a word for programs.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ErrorAnswer {
    pub error: Option<String>,
    pub code: Option<String>,
}

/// Reads an error answer. One that is not fotela's, such as a proxy's page, has neither.
#[uniffi::export]
pub fn read_error_answer(body: String) -> ErrorAnswer {
    #[derive(Deserialize, Default)]
    struct Raw {
        #[serde(default)]
        error: Option<String>,
        #[serde(default)]
        code: Option<String>,
    }
    let raw: Raw = serde_json::from_str(&body).unwrap_or_default();
    ErrorAnswer {
        error: raw.error,
        code: raw.code,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_server_takes_uploads_only_with_a_version_this_core_speaks_and_the_feature() {
        let server = |json: &str| server_takes_uploads(json.into()).unwrap();
        assert!(server(
            r#"{"versions":[1,2],"limits":{"timeline":500},"features":["timeline","uploads"]}"#
        ));
        assert!(!server(r#"{"versions":[2],"features":["uploads"]}"#));
        assert!(!server(r#"{"versions":[1],"features":["timeline"]}"#));
        assert!(!server(r#"{"versions":[1]}"#));
    }

    #[test]
    fn a_login_body_escapes_what_was_typed_and_names_the_device_as_the_server_takes_it() {
        let body = device_login_body("an\"na".into(), "pä\\ss".into(), "x".repeat(80));
        let value: serde_json::Value = serde_json::from_str(&body).unwrap();
        assert_eq!(value["login"], "an\"na");
        assert_eq!(value["password"], "pä\\ss");
        assert_eq!(value["name"].as_str().unwrap().len(), 64);
        let unnamed: serde_json::Value =
            serde_json::from_str(&device_login_body("a".into(), "b".into(), "  ".into())).unwrap();
        assert_eq!(unnamed["name"], "fotela");
    }

    #[test]
    fn a_login_answer_gives_the_token_and_never_prints_it() {
        let login = read_device_login(
            r#"{"token":"fd1_secret","device_id":"D1","account":{"account_id":"A1","login":"lee","name":"Lee","role":"member"}}"#
                .into(),
        )
        .unwrap();
        assert_eq!(login.token, "fd1_secret");
        assert_eq!(login.account.name.as_deref(), Some("Lee"));
        assert!(!format!("{login:?}").contains("secret"));
    }

    #[test]
    fn a_session_without_an_account_is_nobody() {
        assert_eq!(read_session(r#"{"setup":false}"#.into()).unwrap(), None);
        let who = read_session(r#"{"account":{"account_id":"A1","login":"lee"}}"#.into()).unwrap();
        assert_eq!(who.unwrap().login, "lee");
    }

    #[test]
    fn a_device_not_used_since_the_server_started_has_no_last_use() {
        let devices = read_devices(
            r#"{"devices":[{"device_id":"D1","name":"Phone","created":"2026-12-01T08:00:00Z"}]}"#
                .into(),
        )
        .unwrap();
        assert_eq!(devices[0].last_used, None);
        assert_eq!(device_path("a/b".into()), "api/v1/devices/a%2Fb");
    }

    #[test]
    fn an_error_answer_that_is_not_the_servers_has_no_code() {
        let ours = read_error_answer(r#"{"error":"log in again","code":"log_in"}"#.into());
        assert_eq!(ours.code.as_deref(), Some("log_in"));
        for other in ["<html>502</html>", "", "[]", r#"{"message":"no"}"#] {
            assert_eq!(read_error_answer(other.into()).code, None, "{other}");
        }
    }
}
