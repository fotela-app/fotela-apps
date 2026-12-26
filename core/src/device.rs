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
    let name = name_the_server_takes(&device_name);
    serde_json::json!({ "login": login, "password": password, "name": name }).to_string()
}

/// The body of a device login with the code of a `AddPhoneLink`, sent to the same path. The answer
/// is the same as a password's; `device_code_failure` says what any other means.
#[uniffi::export]
pub fn device_code_body(code: String, device_name: String) -> String {
    let name = name_the_server_takes(&device_name);
    serde_json::json!({ "code": code, "name": name }).to_string()
}

fn name_the_server_takes(device_name: &str) -> String {
    let name: String = device_name.trim().chars().take(64).collect();
    let name = name.trim();
    if name.is_empty() { "fotela" } else { name }.to_string()
}

/// Why a code did not log this phone in.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum DeviceCodeFailure {
    /// It is unknown, used, cancelled or ended: make a new one on the page.
    CodeDoesNotWork,
    /// The account has as many devices as it may. The code is used up all the same.
    TooManyDevices,
    /// The server has no account to log in to.
    NoAccount,
    /// Too many codes that did not work: wait, in seconds when the server says how many. The code
    /// was not looked at, so it may still work.
    Wait { seconds: Option<i64> },
    /// Anything else, as on any other request.
    Other,
}

/// What a failed device login with a code means, from its status, its error's code and its
/// `Retry-After`. A 404 without a code is not fotela's.
#[uniffi::export]
pub fn device_code_failure(
    status: u16,
    code: Option<String>,
    retry_after: Option<i64>,
) -> DeviceCodeFailure {
    match (status, code.as_deref()) {
        (404, Some(_)) => DeviceCodeFailure::CodeDoesNotWork,
        (409, Some("too_many_devices")) => DeviceCodeFailure::TooManyDevices,
        (409, Some("no_account")) => DeviceCodeFailure::NoAccount,
        (429, _) => DeviceCodeFailure::Wait {
            seconds: retry_after,
        },
        _ => DeviceCodeFailure::Other,
    }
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
    /// A sign-in service signs this person in: the account has no password on the server, and
    /// gets none.
    #[serde(default)]
    #[uniffi(default = false)]
    pub outside: bool,
}

/// Reads the answer of a device login.
#[uniffi::export]
pub fn read_device_login(json: String) -> Result<DeviceLogin, CoreError> {
    read(&json)
}

/// Whether the account that answered a login is the one this phone had, by the login name it was
/// logged in with. The server takes a login name in any case, so it may have been typed in one.
#[uniffi::export]
pub fn same_account(answered: DeviceAccount, login: String) -> bool {
    answered.login.eq_ignore_ascii_case(login.trim())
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

/// The name of the sign-in service on the server's login page, from the answer of
/// `GET /api/v1/session`; none where everybody has a password.
#[uniffi::export]
pub fn read_sign_in_service(json: String) -> Result<Option<String>, CoreError> {
    #[derive(Deserialize)]
    struct Raw {
        #[serde(default)]
        sign_in: Option<Service>,
    }
    #[derive(Deserialize)]
    struct Service {
        name: String,
    }
    Ok(read::<Raw>(&json)?.sign_in.map(|service| service.name))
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
    /// How it was added when not with the password: "code", or a word of a later server.
    #[serde(default)]
    pub by: Option<String>,
}

/// Whether the server will ask this phone, `device_id`, for the current password before it sets a
/// new one: it was not added with the password. False when it is not among `devices`; the server
/// then says so itself (`CurrentPasswordFailure::CurrentNeeded`).
#[uniffi::export]
pub fn needs_current_password(devices: Vec<DeviceInfo>, device_id: String) -> bool {
    devices
        .iter()
        .any(|d| d.device_id == device_id && d.by.is_some())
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
    fn a_login_with_a_code_sends_the_code_and_a_name_and_nothing_else() {
        let body = |name: &str| -> serde_json::Value {
            serde_json::from_str(&device_code_body("pc1_0a".into(), name.into())).unwrap()
        };
        assert_eq!(
            body(" Anna's iPhone "),
            serde_json::json!({ "code": "pc1_0a", "name": "Anna's iPhone" })
        );
        assert_eq!(body(&"x".repeat(80))["name"].as_str().unwrap().len(), 64);
        assert_eq!(body("  ")["name"], "fotela");
    }

    #[test]
    fn a_code_that_did_not_log_in_says_why_by_status_and_code() {
        let why = |status, code: &str| device_code_failure(status, Some(code.into()), Some(30));
        assert_eq!(why(404, "not_found"), DeviceCodeFailure::CodeDoesNotWork);
        assert_eq!(
            why(409, "too_many_devices"),
            DeviceCodeFailure::TooManyDevices
        );
        assert_eq!(why(409, "no_account"), DeviceCodeFailure::NoAccount);
        assert_eq!(
            why(429, "too_many_attempts"),
            DeviceCodeFailure::Wait { seconds: Some(30) }
        );
        assert_eq!(
            device_code_failure(429, None, None),
            DeviceCodeFailure::Wait { seconds: None }
        );
        assert_eq!(why(400, "bad_request"), DeviceCodeFailure::Other);
        assert_eq!(why(409, "conflict"), DeviceCodeFailure::Other);
        assert_eq!(why(500, "server_error"), DeviceCodeFailure::Other);
        assert_eq!(
            device_code_failure(404, None, None),
            DeviceCodeFailure::Other
        );
    }

    #[test]
    fn an_account_says_when_a_sign_in_service_signs_it_in_and_an_older_server_says_nothing() {
        let account = |more: &str| {
            let json = format!(r#"{{"account":{{"account_id":"A1","login":"anna"{more}}}}}"#);
            read_session(json).unwrap().unwrap()
        };
        assert!(account(r#","outside":true"#).outside);
        assert!(!account("").outside);
        let login = r#"{"token":"fd1_x","device_id":"D1","account":{"account_id":"A1","login":"anna","outside":true}}"#;
        assert!(read_device_login(login.into()).unwrap().account.outside);
    }

    #[test]
    fn a_server_names_its_sign_in_service_to_who_is_not_logged_in() {
        let service = |json: &str| read_sign_in_service(json.into()).unwrap();
        assert_eq!(
            service(r#"{"no_login":false,"setup":false,"sign_in":{"name":"Example sign-in"}}"#),
            Some("Example sign-in".into())
        );
        assert_eq!(service(r#"{"no_login":false,"setup":false}"#), None);
    }

    #[test]
    fn the_account_a_phone_had_is_known_by_its_login_name_in_any_case() {
        let answered = |login: &str| DeviceAccount {
            account_id: "A1".into(),
            login: login.into(),
            name: None,
            role: None,
            outside: false,
        };
        assert!(same_account(answered("anna"), "anna".into()));
        assert!(same_account(answered("anna"), " Anna ".into()));
        assert!(!same_account(answered("bea"), "anna".into()));
        assert!(!same_account(answered("anna"), "".into()));
    }

    #[test]
    fn a_phone_not_added_with_the_password_needs_the_current_one_to_set_a_new_one() {
        let devices = read_devices(
            r#"{"devices":[
                {"device_id":"D1","name":"By password","created":"2026-12-01T08:00:00Z"},
                {"device_id":"D2","name":"By code","created":"2026-12-21T08:00:00Z","by":"code"},
                {"device_id":"D3","name":"Later","created":"2026-12-21T08:00:00Z","by":"later"}]}"#
                .into(),
        )
        .unwrap();
        assert_eq!(devices[0].by, None);
        assert_eq!(devices[1].by.as_deref(), Some("code"));
        let needs = |id: &str| needs_current_password(devices.clone(), id.into());
        assert!(!needs("D1"));
        assert!(needs("D2"));
        assert!(needs("D3"), "any other way than the password");
        assert!(!needs("D4"), "a device the list does not have");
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
