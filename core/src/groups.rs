//! Making, changing and removing groups of accounts, for an administrator (the app contract,
//! `POST /api/admin/groups`, `/groups/{group_id}` and `/groups/{group_id}/remove`). Reading them is
//! `sharing::groups_path`. The platform asks the server; this builds the addresses and bodies, and
//! reads the answer.

use crate::library::{encode, read};
use crate::sharing::{SharingGroup, SharingGroupMember};

/// The most characters a group's name may have, as the server counts them.
const MAX_NAME: usize = 64;

#[derive(serde::Deserialize)]
struct RawMember {
    account_id: String,
    name: String,
}

#[derive(serde::Deserialize)]
struct RawGroup {
    group_id: String,
    name: String,
    #[serde(default)]
    members: Vec<RawMember>,
}

#[derive(serde::Deserialize)]
struct RawAnswer {
    group: RawGroup,
}

fn invalid(message: impl Into<String>) -> crate::CoreError {
    crate::CoreError::Invalid {
        message: message.into(),
    }
}

/// The name trimmed, when the server would take it: 1 to 64 characters, no control character.
#[uniffi::export]
pub fn check_group_name(name: String) -> Option<String> {
    let name = name.trim();
    let count = name.chars().count();
    ((1..=MAX_NAME).contains(&count) && !name.chars().any(char::is_control)).then(|| name.into())
}

fn name_of(name: &str) -> Result<String, crate::CoreError> {
    check_group_name(name.into())
        .ok_or_else(|| invalid(format!("a group's name is 1 to {MAX_NAME} characters")))
}

/// The members once each, in the order given.
fn unique(members: Vec<String>) -> Vec<String> {
    let mut kept: Vec<String> = Vec::new();
    for member in members {
        if !kept.contains(&member) {
            kept.push(member);
        }
    }
    kept
}

/// "api/admin/groups".
#[uniffi::export]
pub fn group_create_path() -> String {
    "api/admin/groups".into()
}

/// `{"name", "members"}` for a new group; the name trimmed, each member once.
#[uniffi::export]
pub fn group_create_body(name: String, members: Vec<String>) -> Result<String, crate::CoreError> {
    Ok(serde_json::json!({"name": name_of(&name)?, "members": unique(members)}).to_string())
}

/// "api/admin/groups/{group_id}".
#[uniffi::export]
pub fn group_change_path(group_id: String) -> String {
    format!("api/admin/groups/{}", encode(&group_id))
}

/// The body that changes `group` to `name` and `members`: `{"name"?, "members"?}` with only what
/// differs (members compared as a set). None when nothing differs, so nothing need be sent.
#[uniffi::export]
pub fn group_change_body(
    group: SharingGroup,
    name: String,
    members: Vec<String>,
) -> Result<Option<String>, crate::CoreError> {
    let name = name_of(&name)?;
    let members = unique(members);
    let before: Vec<&String> = group.members.iter().map(|m| &m.account_id).collect();
    let same_members = members.len() == before.len() && members.iter().all(|m| before.contains(&m));
    let mut body = serde_json::Map::new();
    if name != group.name {
        body.insert("name".into(), name.into());
    }
    if !same_members {
        body.insert("members".into(), members.into());
    }
    Ok((!body.is_empty()).then(|| serde_json::Value::Object(body).to_string()))
}

/// "api/admin/groups/{group_id}/remove". The body is `{}`; what the group was given goes with it.
#[uniffi::export]
pub fn group_remove_path(group_id: String) -> String {
    format!("api/admin/groups/{}/remove", encode(&group_id))
}

/// Reads `{"group": {…}}`, the answer of making or changing a group.
#[uniffi::export]
pub fn read_group_answer(json: String) -> Result<SharingGroup, crate::CoreError> {
    let raw: RawAnswer = read(&json)?;
    Ok(SharingGroup {
        group_id: raw.group.group_id,
        name: raw.group.name,
        members: raw
            .group
            .members
            .into_iter()
            .map(|m| SharingGroupMember {
                account_id: m.account_id,
                name: m.name,
            })
            .collect(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn group(name: &str, members: &[&str]) -> SharingGroup {
        SharingGroup {
            group_id: "g1".into(),
            name: name.into(),
            members: members
                .iter()
                .map(|id| SharingGroupMember {
                    account_id: (*id).into(),
                    name: id.to_uppercase(),
                })
                .collect(),
        }
    }

    #[test]
    fn the_paths_are_the_administrator_routes_the_contract_names() {
        assert_eq!(group_create_path(), "api/admin/groups");
        assert_eq!(group_change_path("g 1".into()), "api/admin/groups/g%201");
        assert_eq!(group_remove_path("g1".into()), "api/admin/groups/g1/remove");
    }

    #[test]
    fn a_name_is_trimmed_and_taken_from_one_to_sixty_four_characters_without_control_characters() {
        assert_eq!(
            check_group_name("  Grandparents ".into()).as_deref(),
            Some("Grandparents")
        );
        assert_eq!(check_group_name("家人".into()).as_deref(), Some("家人"));
        assert_eq!(check_group_name("   ".into()), None);
        assert_eq!(check_group_name("a\u{7}b".into()), None);
        assert!(check_group_name("界".repeat(64)).is_some());
        assert!(check_group_name("界".repeat(65)).is_none());
    }

    #[test]
    fn a_new_group_is_sent_with_its_trimmed_name_and_each_member_once() {
        let body = group_create_body(
            " Family ".into(),
            vec!["u1".into(), "u2".into(), "u1".into()],
        )
        .unwrap();
        let v: serde_json::Value = serde_json::from_str(&body).unwrap();
        assert_eq!(
            v,
            serde_json::json!({"name": "Family", "members": ["u1", "u2"]})
        );
        assert!(group_create_body("".into(), vec![]).is_err());
    }

    #[test]
    fn a_change_sends_only_what_differs_and_nothing_when_nothing_does() {
        let g = group("Family", &["u1", "u2"]);
        assert_eq!(
            group_change_body(g.clone(), "Family".into(), vec!["u2".into(), "u1".into()]).unwrap(),
            None
        );
        let renamed = group_change_body(g.clone(), " Kin ".into(), vec!["u1".into(), "u2".into()])
            .unwrap()
            .unwrap();
        assert_eq!(
            serde_json::from_str::<serde_json::Value>(&renamed).unwrap(),
            serde_json::json!({"name": "Kin"})
        );
        let refilled = group_change_body(g.clone(), "Family".into(), vec!["u1".into()])
            .unwrap()
            .unwrap();
        assert_eq!(
            serde_json::from_str::<serde_json::Value>(&refilled).unwrap(),
            serde_json::json!({"members": ["u1"]})
        );
        let emptied = group_change_body(g.clone(), "Family".into(), vec![])
            .unwrap()
            .unwrap();
        assert_eq!(
            serde_json::from_str::<serde_json::Value>(&emptied).unwrap(),
            serde_json::json!({"members": []})
        );
        assert!(group_change_body(g, "\n".into(), vec![]).is_err());
    }

    #[test]
    fn the_answer_of_making_or_changing_a_group_is_read_with_its_members() {
        let g = read_group_answer(
            r#"{"group":{"group_id":"g9","name":"Friends","members":[{"account_id":"u3","name":"Cy"}],"later":true}}"#.into(),
        )
        .unwrap();
        assert_eq!((g.group_id.as_str(), g.name.as_str()), ("g9", "Friends"));
        assert_eq!(g.members.len(), 1);
        assert_eq!(g.members[0].name, "Cy");
    }
}
