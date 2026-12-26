//! Accounts, invitations, the family and the list of people (the app contract, "Accounts",
//! "Invitations and reset links" and the family routes of "Reading the library"): the paths, the
//! readers, the request bodies, the list of people with each row's state, what an administrator
//! may do with one person, and the word for each relationship.

use std::collections::BTreeMap;
use std::sync::LazyLock;

use serde_json::{Value, json};

use crate::CoreError;
use crate::faces::FaceBox;
use crate::library::{LibraryInfo, encode, read};

/// One library a person may use and how far.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Grant {
    pub library: String,
    /// "reader", "writer" or "owner".
    pub level: String,
}

/// One account as an administrator sees it.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ManagedAccount {
    pub account_id: String,
    pub login: String,
    pub name: String,
    pub role: String,
    pub disabled: bool,
    pub removed: bool,
    /// UTC text "YYYY-MM-DDTHH:MM:SSZ".
    pub ends: Option<String>,
    pub created: String,
    pub grants: Vec<Grant>,
    /// A sign-in service signs this person in: there is no password here to reset.
    #[uniffi(default = false)]
    pub outside: bool,
}

/// A group an invitation adds the person to.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct InvitationGroup {
    pub group_id: String,
    pub name: String,
}

/// What the person joining is to a member.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct InvitationRelation {
    pub kind: String,
    pub of: String,
}

/// One invitation.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Invitation {
    pub link_id: String,
    pub name: String,
    pub role: String,
    pub created: String,
    pub ends: Option<String>,
    /// "live", "used", "ended" or "withdrawn".
    pub state: String,
    pub grants: Vec<Grant>,
    pub groups: Vec<InvitationGroup>,
    pub own_library: bool,
    pub account_ends: Option<String>,
    pub relation: Option<InvitationRelation>,
}

/// The answer of making an invitation.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct InvitationMade {
    pub invitation: Invitation,
    pub token: String,
}

/// The answer of asking for one invitation: the token only while it is live.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct InvitationAgain {
    pub invitation: Invitation,
    pub token: Option<String>,
}

/// A link that sets a new password once.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ResetLink {
    pub token: String,
    pub ends: String,
}

/// One member of the family.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FamilyMember {
    pub member_id: String,
    pub name: String,
    pub has_account: bool,
    pub account_id: Option<String>,
    /// "female" or "male", absent when not said.
    pub gender: Option<String>,
    pub memorial: bool,
    pub rename_self: bool,
    pub has_picture: bool,
    /// What the member is to the viewer's own member (a key of `relations.json`).
    pub relation: Option<String>,
}

/// One fact between two members. For `parent`, `a` is the parent.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FamilyFact {
    pub kind: String,
    pub a: String,
    pub b: String,
}

/// The family this account reads.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Family {
    pub me: Option<String>,
    pub members: Vec<FamilyMember>,
    pub relations: Vec<FamilyFact>,
}

/// Who will own a library its owner leaves behind.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct NewOwner {
    pub library: String,
    pub account_id: String,
}

/// Who is looking at the list.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Viewer {
    pub account_id: Option<String>,
    pub administrator: bool,
}

/// What an administrator asks for when inviting a person.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct InvitationRequest {
    pub name: String,
    pub role: String,
    pub grants: Vec<Grant>,
    pub groups: Vec<String>,
    pub own_library: bool,
    pub account_ends: Option<String>,
    pub relation: Option<InvitationRelation>,
}

/// A member's chosen picture: a face of a photo.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct MemberPicture {
    pub library_id: String,
    pub asset_id: String,
    pub face_box: FaceBox,
}

#[derive(serde::Deserialize)]
struct RawGrant {
    library: String,
    level: String,
}

#[derive(serde::Deserialize)]
struct RawAccount {
    account_id: String,
    login: String,
    name: String,
    role: String,
    #[serde(default)]
    disabled: bool,
    #[serde(default)]
    removed: bool,
    ends: Option<String>,
    created: String,
    #[serde(default)]
    grants: Vec<RawGrant>,
    #[serde(default)]
    outside: bool,
}

#[derive(serde::Deserialize)]
struct RawAccounts {
    #[serde(default)]
    accounts: Vec<RawAccount>,
}

#[derive(serde::Deserialize)]
struct RawAccountAnswer {
    account: RawAccount,
}

#[derive(serde::Deserialize)]
struct RawGroup {
    group_id: String,
    name: String,
}

#[derive(serde::Deserialize)]
struct RawRelation {
    kind: String,
    of: String,
}

fn default_true() -> bool {
    true
}

#[derive(serde::Deserialize)]
struct RawInvitation {
    link_id: String,
    name: String,
    role: String,
    created: String,
    ends: Option<String>,
    state: String,
    #[serde(default)]
    grants: Vec<RawGrant>,
    #[serde(default)]
    groups: Vec<RawGroup>,
    #[serde(default = "default_true")]
    own_library: bool,
    account_ends: Option<String>,
    relation: Option<RawRelation>,
}

#[derive(serde::Deserialize)]
struct RawInvitations {
    #[serde(default)]
    invitations: Vec<RawInvitation>,
}

#[derive(serde::Deserialize)]
struct RawInvitationMade {
    invitation: RawInvitation,
    token: String,
}

#[derive(serde::Deserialize)]
struct RawInvitationAgain {
    invitation: RawInvitation,
    token: Option<String>,
}

#[derive(serde::Deserialize)]
struct RawInvitationAnswer {
    invitation: RawInvitation,
}

#[derive(serde::Deserialize)]
struct RawResetLink {
    token: String,
    ends: String,
}

#[derive(serde::Deserialize)]
struct RawMember {
    member_id: String,
    name: String,
    #[serde(default)]
    has_account: bool,
    account_id: Option<String>,
    gender: Option<String>,
    #[serde(default)]
    memorial: bool,
    #[serde(default)]
    rename_self: bool,
    #[serde(default)]
    has_picture: bool,
    relation: Option<String>,
}

#[derive(serde::Deserialize)]
struct RawFact {
    kind: String,
    a: String,
    b: String,
}

#[derive(serde::Deserialize)]
struct RawFamily {
    me: Option<String>,
    #[serde(default)]
    members: Vec<RawMember>,
    #[serde(default)]
    relations: Vec<RawFact>,
}

#[derive(serde::Deserialize)]
struct RawMemberAnswer {
    member: RawMember,
}

fn grant(raw: RawGrant) -> Grant {
    Grant {
        library: raw.library,
        level: raw.level,
    }
}

fn account(raw: RawAccount) -> ManagedAccount {
    ManagedAccount {
        account_id: raw.account_id,
        login: raw.login,
        name: raw.name,
        role: raw.role,
        disabled: raw.disabled,
        removed: raw.removed,
        ends: raw.ends,
        created: raw.created,
        grants: raw.grants.into_iter().map(grant).collect(),
        outside: raw.outside,
    }
}

fn invitation(raw: RawInvitation) -> Invitation {
    Invitation {
        link_id: raw.link_id,
        name: raw.name,
        role: raw.role,
        created: raw.created,
        ends: raw.ends,
        state: raw.state,
        grants: raw.grants.into_iter().map(grant).collect(),
        groups: raw
            .groups
            .into_iter()
            .map(|g| InvitationGroup {
                group_id: g.group_id,
                name: g.name,
            })
            .collect(),
        own_library: raw.own_library,
        account_ends: raw.account_ends,
        relation: raw.relation.map(|r| InvitationRelation {
            kind: r.kind,
            of: r.of,
        }),
    }
}

fn member(raw: RawMember) -> FamilyMember {
    FamilyMember {
        member_id: raw.member_id,
        name: raw.name,
        has_account: raw.has_account,
        account_id: raw.account_id,
        gender: raw.gender,
        memorial: raw.memorial,
        rename_self: raw.rename_self,
        has_picture: raw.has_picture,
        relation: raw.relation,
    }
}

fn family(raw: RawFamily) -> Family {
    Family {
        me: raw.me,
        members: raw.members.into_iter().map(member).collect(),
        relations: raw
            .relations
            .into_iter()
            .map(|f| FamilyFact {
                kind: f.kind,
                a: f.a,
                b: f.b,
            })
            .collect(),
    }
}

// Paths.

#[uniffi::export]
pub fn accounts_path() -> String {
    "api/v1/accounts".to_string()
}

#[uniffi::export]
pub fn account_path(account_id: String) -> String {
    format!("api/v1/accounts/{}", encode(&account_id))
}

#[uniffi::export]
pub fn account_remove_path(account_id: String) -> String {
    format!("api/v1/accounts/{}/remove", encode(&account_id))
}

#[uniffi::export]
pub fn account_reset_path(account_id: String) -> String {
    format!("api/v1/accounts/{}/reset", encode(&account_id))
}

#[uniffi::export]
pub fn account_devices_path(account_id: String) -> String {
    format!("api/v1/accounts/{}/devices", encode(&account_id))
}

#[uniffi::export]
pub fn account_device_remove_path(account_id: String, device_id: String) -> String {
    format!(
        "api/v1/accounts/{}/devices/{}/remove",
        encode(&account_id),
        encode(&device_id)
    )
}

#[uniffi::export]
pub fn own_name_path() -> String {
    "api/v1/account/name".to_string()
}

#[uniffi::export]
pub fn invitations_path() -> String {
    "api/v1/invitations".to_string()
}

#[uniffi::export]
pub fn invitation_path(link_id: String) -> String {
    format!("api/v1/invitations/{}", encode(&link_id))
}

#[uniffi::export]
pub fn invitation_remove_path(link_id: String) -> String {
    format!("api/v1/invitations/{}/remove", encode(&link_id))
}

#[uniffi::export]
pub fn family_path() -> String {
    "api/v1/family".to_string()
}

#[uniffi::export]
pub fn family_members_path() -> String {
    "api/v1/family/members".to_string()
}

#[uniffi::export]
pub fn family_member_path(member_id: String) -> String {
    format!("api/v1/family/members/{}", encode(&member_id))
}

#[uniffi::export]
pub fn family_member_remove_path(member_id: String) -> String {
    format!("api/v1/family/members/{}/remove", encode(&member_id))
}

#[uniffi::export]
pub fn family_relations_path() -> String {
    "api/v1/family/relations".to_string()
}

#[uniffi::export]
pub fn family_me_path() -> String {
    "api/v1/family/me".to_string()
}

/// A member's picture, `size` kept between 96 and 320.
#[uniffi::export]
pub fn member_picture_path(member_id: String, size: u32) -> String {
    format!(
        "api/v1/members/{}/picture?size={}",
        encode(&member_id),
        size.clamp(96, 320)
    )
}

// Readers.

#[uniffi::export]
pub fn read_accounts(json: String) -> Result<Vec<ManagedAccount>, CoreError> {
    let raw: RawAccounts = read(&json)?;
    Ok(raw.accounts.into_iter().map(account).collect())
}

#[uniffi::export]
pub fn read_account_answer(json: String) -> Result<ManagedAccount, CoreError> {
    let raw: RawAccountAnswer = read(&json)?;
    Ok(account(raw.account))
}

#[uniffi::export]
pub fn read_invitations(json: String) -> Result<Vec<Invitation>, CoreError> {
    let raw: RawInvitations = read(&json)?;
    Ok(raw.invitations.into_iter().map(invitation).collect())
}

#[uniffi::export]
pub fn read_invitation_made(json: String) -> Result<InvitationMade, CoreError> {
    let raw: RawInvitationMade = read(&json)?;
    Ok(InvitationMade {
        invitation: invitation(raw.invitation),
        token: raw.token,
    })
}

#[uniffi::export]
pub fn read_invitation_again(json: String) -> Result<InvitationAgain, CoreError> {
    let raw: RawInvitationAgain = read(&json)?;
    Ok(InvitationAgain {
        invitation: invitation(raw.invitation),
        token: raw.token,
    })
}

#[uniffi::export]
pub fn read_invitation_answer(json: String) -> Result<Invitation, CoreError> {
    let raw: RawInvitationAnswer = read(&json)?;
    Ok(invitation(raw.invitation))
}

#[uniffi::export]
pub fn read_reset_link(json: String) -> Result<ResetLink, CoreError> {
    let raw: RawResetLink = read(&json)?;
    Ok(ResetLink {
        token: raw.token,
        ends: raw.ends,
    })
}

/// The family; also the answer of the relations and `me` routes.
#[uniffi::export]
pub fn read_family(json: String) -> Result<Family, CoreError> {
    let raw: RawFamily = read(&json)?;
    Ok(family(raw))
}

#[uniffi::export]
pub fn read_member_answer(json: String) -> Result<FamilyMember, CoreError> {
    let raw: RawMemberAnswer = read(&json)?;
    Ok(member(raw.member))
}

// Bodies.

fn invalid(message: &str) -> CoreError {
    CoreError::Invalid {
        message: message.to_string(),
    }
}

const NAME_WHY: &str = "A name is 1 to 64 characters.";

fn trimmed_name(name: &str) -> Result<String, CoreError> {
    let name = name.trim();
    let count = name.chars().count();
    if (1..=64).contains(&count) {
        Ok(name.to_string())
    } else {
        Err(invalid(NAME_WHY))
    }
}

fn grants_value(grants: &[Grant], levels: &[&str]) -> Result<Value, CoreError> {
    let mut out = Vec::with_capacity(grants.len());
    for g in grants {
        if !levels.contains(&g.level.as_str()) {
            return Err(invalid("A library level is not one the server knows."));
        }
        out.push(json!({"library": g.library, "level": g.level}));
    }
    Ok(Value::Array(out))
}

/// The body of `POST /api/v1/invitations`. `current` is the password of the administrator who
/// invites, which the server asks for when the invited one is to be an administrator.
#[uniffi::export(default(current = None))]
pub fn invitation_body(
    request: InvitationRequest,
    current: Option<String>,
) -> Result<String, CoreError> {
    let name = trimmed_name(&request.name)?;
    if request.role != "administrator" && request.role != "member" {
        return Err(invalid("A role is administrator or member."));
    }
    let mut body = serde_json::Map::new();
    body.insert("name".into(), json!(name));
    body.insert("role".into(), json!(request.role));
    body.insert("own_library".into(), json!(request.own_library));
    if request.role == "member" && !request.grants.is_empty() {
        body.insert(
            "grants".into(),
            grants_value(&request.grants, &["reader", "writer"])?,
        );
    }
    if !request.groups.is_empty() {
        body.insert("groups".into(), json!(request.groups));
    }
    if let Some(ends) = request.account_ends {
        body.insert("account_ends".into(), json!(ends));
    }
    if let Some(relation) = request.relation {
        if !["parent", "partner", "sibling", "friend", "relative"].contains(&relation.kind.as_str())
        {
            return Err(invalid("A relation is not one the server knows."));
        }
        body.insert(
            "relation".into(),
            json!({"kind": relation.kind, "of": relation.of}),
        );
    }
    if let Some(current) = current {
        body.insert("current".into(), json!(current));
    }
    Ok(Value::Object(body).to_string())
}

/// One change to an account; each writes one key.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum AccountChange {
    Disabled {
        value: bool,
    },
    /// `None` takes the end away.
    Ends {
        ends: Option<String>,
    },
    Role {
        role: String,
    },
    Name {
        name: String,
    },
    Grants {
        grants: Vec<Grant>,
    },
}

/// The body of `POST /api/v1/accounts/{account_id}`. `current` is the password of the administrator
/// who asks, which the server asks for when the change makes the account an administrator.
#[uniffi::export(default(current = None))]
pub fn account_change_body(
    change: AccountChange,
    current: Option<String>,
) -> Result<String, CoreError> {
    let mut body = match change {
        AccountChange::Disabled { value } => json!({"disabled": value}),
        AccountChange::Ends { ends } => json!({"ends": ends}),
        AccountChange::Role { role } => {
            if role != "administrator" && role != "member" {
                return Err(invalid("A role is administrator or member."));
            }
            json!({"role": role})
        }
        AccountChange::Name { name } => json!({"name": trimmed_name(&name)?}),
        AccountChange::Grants { grants } => {
            json!({"grants": grants_value(&grants, &["reader", "writer", "owner"])?})
        }
    };
    if let Some(current) = current {
        body["current"] = json!(current);
    }
    Ok(body.to_string())
}

/// The body of `POST /api/v1/accounts/{account_id}/reset`, with the password of the administrator
/// who asks.
#[uniffi::export]
pub fn reset_link_body(current: String) -> String {
    json!({ "current": current }).to_string()
}

/// The body of `POST /api/v1/accounts/{account_id}/remove`.
#[uniffi::export]
pub fn remove_body(new_owners: Vec<NewOwner>) -> String {
    if new_owners.is_empty() {
        return "{}".to_string();
    }
    let owners: Vec<Value> = new_owners
        .iter()
        .map(|o| json!({"library": o.library, "account_id": o.account_id}))
        .collect();
    json!({"new_owners": owners}).to_string()
}

/// The body of `POST /api/v1/account/name`.
#[uniffi::export]
pub fn own_name_body(name: String) -> Result<String, CoreError> {
    Ok(json!({"name": trimmed_name(&name)?}).to_string())
}

/// Why a name will not do, for a form to show before sending; `None` when it will.
#[uniffi::export]
pub fn check_name(name: String) -> Option<String> {
    trimmed_name(&name).err().map(|_| NAME_WHY.to_string())
}

/// One change to a family member; each writes one key.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum MemberChange {
    Memorial {
        value: bool,
    },
    RenameSelf {
        value: bool,
    },
    /// "female", "male" or none.
    Gender {
        gender: Option<String>,
    },
    Picture {
        picture: Option<MemberPicture>,
    },
}

/// The body of `POST /api/v1/family/members/{member_id}`.
#[uniffi::export]
pub fn member_change_body(change: MemberChange) -> Result<String, CoreError> {
    let body = match change {
        MemberChange::Memorial { value } => json!({"memorial": value}),
        MemberChange::RenameSelf { value } => json!({"rename_self": value}),
        MemberChange::Gender { gender } => {
            if let Some(g) = &gender
                && g != "female"
                && g != "male"
            {
                return Err(invalid("A gender is female or male."));
            }
            json!({"gender": gender})
        }
        MemberChange::Picture { picture } => match picture {
            None => json!({"picture": null}),
            Some(p) => {
                let FaceBox { x, y, w, h } = p.face_box;
                json!({"picture": {
                    "library_id": p.library_id,
                    "asset_id": p.asset_id,
                    "box": [x, y, w, h],
                }})
            }
        },
    };
    Ok(body.to_string())
}

/// What the other person is to the viewer.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum RelateChoice {
    Parent,
    Child,
    Partner,
    Sibling,
    Relative,
    Friend,
}

/// The body of `POST /api/v1/family/relations`.
#[uniffi::export]
pub fn relate_body(choice: RelateChoice, other_member_id: String, remove: bool) -> String {
    let other = other_member_id;
    let (kind, a, b) = match choice {
        RelateChoice::Parent => ("parent", other, "me".to_string()),
        RelateChoice::Child => ("parent", "me".to_string(), other),
        RelateChoice::Partner => ("partner", "me".to_string(), other),
        RelateChoice::Sibling => ("sibling", "me".to_string(), other),
        RelateChoice::Relative => ("relative", "me".to_string(), other),
        RelateChoice::Friend => ("friend", "me".to_string(), other),
    };
    let mut body = json!({"kind": kind, "a": a, "b": b});
    if remove {
        body["remove"] = json!(true);
    }
    body.to_string()
}

/// The fact that joins the viewer's own member and the other directly, read as a choice.
#[uniffi::export]
pub fn relate_choice_of(family: Family, other_member_id: String) -> Option<RelateChoice> {
    let me = family.me?;
    family.relations.iter().find_map(|f| {
        let joins = (f.a == me && f.b == other_member_id) || (f.b == me && f.a == other_member_id);
        if !joins {
            return None;
        }
        match f.kind.as_str() {
            "parent" if f.a == other_member_id && f.b == me => Some(RelateChoice::Parent),
            "parent" if f.a == me && f.b == other_member_id => Some(RelateChoice::Child),
            "partner" => Some(RelateChoice::Partner),
            "sibling" => Some(RelateChoice::Sibling),
            "relative" => Some(RelateChoice::Relative),
            "friend" => Some(RelateChoice::Friend),
            _ => None,
        }
    })
}

/// The address an invitation is shared as.
#[uniffi::export]
pub fn invitation_link(server: String, token: String) -> String {
    format!("{}/join#{}", server.trim_end_matches('/'), token)
}

/// The address a reset link is shared as.
#[uniffi::export]
pub fn reset_link(server: String, token: String) -> String {
    format!("{}/reset#{}", server.trim_end_matches('/'), token)
}

// The list.

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum RowKind {
    Account,
    Invitation,
    Member,
}

/// What a person sees of the libraries.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum Sees {
    Nothing,
    Everything,
    NoLibrary,
    Libraries { count: u32 },
    Library { name: String, level: String },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum RowState {
    Ordinary,
    Invited { ends: Option<String> },
    Ends { ends: String },
    Off,
    Removed,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FamilyRow {
    pub kind: RowKind,
    /// The account id, the invitation's link id, or the member id, by `kind`.
    pub id: String,
    pub name: String,
    /// The viewer's own account.
    pub own: bool,
    pub member_id: Option<String>,
    pub has_picture: bool,
    pub relation: Option<String>,
    pub gender: Option<String>,
    pub memorial: bool,
    pub sees: Sees,
    pub state: RowState,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FamilyList {
    pub rows: Vec<FamilyRow>,
    pub without_account: Vec<FamilyRow>,
    pub total: u32,
}

/// Whether a time has come. A time that does not parse has not.
fn passed(ends: &str, now: i64) -> bool {
    match ends.parse::<jiff::Timestamp>() {
        Ok(at) => at.as_second() <= now,
        Err(_) => false,
    }
}

fn sees(role: &str, grants: &[Grant], libraries: &[LibraryInfo]) -> Sees {
    if role == "administrator" {
        return Sees::Everything;
    }
    match grants {
        [] => Sees::NoLibrary,
        [only] => {
            let name = libraries
                .iter()
                .find(|l| l.slug == only.library)
                .map_or_else(|| only.library.clone(), |l| l.name.clone());
            Sees::Library {
                name,
                level: only.level.clone(),
            }
        }
        many => Sees::Libraries {
            count: many.len() as u32,
        },
    }
}

fn state(account: &ManagedAccount, now: i64) -> RowState {
    if account.removed {
        return RowState::Removed;
    }
    match &account.ends {
        Some(ends) if !passed(ends, now) && !account.disabled => {
            return RowState::Ends { ends: ends.clone() };
        }
        _ => {}
    }
    if account.disabled || account.ends.is_some() {
        RowState::Off
    } else {
        RowState::Ordinary
    }
}

fn member_row(member: &FamilyMember, kind: RowKind, id: String, own: bool) -> FamilyRow {
    FamilyRow {
        kind,
        id,
        name: member.name.clone(),
        own,
        member_id: Some(member.member_id.clone()),
        has_picture: member.has_picture,
        relation: member.relation.clone(),
        gender: member.gender.clone(),
        memorial: member.memorial,
        sees: Sees::Nothing,
        state: RowState::Ordinary,
    }
}

/// The list of people, in the order the screen shows them.
#[uniffi::export]
pub fn family_list(
    viewer: Viewer,
    accounts: Vec<ManagedAccount>,
    invitations: Vec<Invitation>,
    family: Family,
    group_members: Option<Vec<String>>,
    libraries: Vec<LibraryInfo>,
    now: i64,
) -> FamilyList {
    let in_group = |account_id: Option<&str>| match (&group_members, account_id) {
        (None, _) => true,
        (Some(ids), Some(id)) => ids.iter().any(|i| i == id),
        (Some(_), None) => false,
    };
    let without_account: Vec<FamilyRow> = if group_members.is_some() {
        Vec::new()
    } else {
        family
            .members
            .iter()
            .filter(|m| !m.has_account)
            .map(|m| member_row(m, RowKind::Member, m.member_id.clone(), false))
            .collect()
    };
    let missing = family.members.iter().filter(|m| !m.has_account).count() as u32;

    if viewer.administrator {
        let mut live: Vec<&Invitation> = invitations.iter().filter(|i| i.state == "live").collect();
        // Newest first; the times are UTC text of one shape, so the text orders them.
        live.sort_by(|a, b| b.created.cmp(&a.created));
        let mut rows = Vec::new();
        if group_members.is_none() {
            for i in live {
                rows.push(FamilyRow {
                    kind: RowKind::Invitation,
                    id: i.link_id.clone(),
                    name: i.name.clone(),
                    own: false,
                    member_id: None,
                    has_picture: false,
                    relation: None,
                    gender: None,
                    memorial: false,
                    sees: sees(&i.role, &i.grants, &libraries),
                    state: RowState::Invited {
                        ends: i.ends.clone(),
                    },
                });
            }
        }
        let account_row = |a: &ManagedAccount| {
            let linked = family
                .members
                .iter()
                .find(|m| m.account_id.as_deref() == Some(a.account_id.as_str()));
            let own = viewer.account_id.as_deref() == Some(a.account_id.as_str());
            let mut row = match linked {
                Some(m) => member_row(m, RowKind::Account, a.account_id.clone(), own),
                None => FamilyRow {
                    kind: RowKind::Account,
                    id: a.account_id.clone(),
                    name: String::new(),
                    own,
                    member_id: None,
                    has_picture: false,
                    relation: None,
                    gender: None,
                    memorial: false,
                    sees: Sees::Nothing,
                    state: RowState::Ordinary,
                },
            };
            row.name = a.name.clone();
            row.sees = sees(&a.role, &a.grants, &libraries);
            row.state = state(a, now);
            row
        };
        let present = accounts
            .iter()
            .filter(|a| !a.removed && in_group(Some(&a.account_id)));
        let gone = accounts
            .iter()
            .filter(|a| a.removed && in_group(Some(&a.account_id)));
        rows.extend(present.map(account_row));
        rows.extend(gone.map(account_row));
        return FamilyList {
            rows,
            without_account,
            total: accounts.len() as u32 + missing,
        };
    }

    let others: Vec<&FamilyMember> = family
        .members
        .iter()
        .filter(|m| m.has_account && Some(&m.member_id) != family.me.as_ref())
        .collect();
    let total = others.len() as u32 + missing;
    let rows = others
        .into_iter()
        .filter(|m| in_group(m.account_id.as_deref()))
        .map(|m| {
            let id = m.account_id.clone().unwrap_or_else(|| m.member_id.clone());
            let own = viewer.account_id.is_some() && viewer.account_id == m.account_id;
            member_row(m, RowKind::Account, id, own)
        })
        .collect();
    FamilyList {
        rows,
        without_account,
        total,
    }
}

// One person's controls.

/// Whether an account can be used: not removed, not turned off, not past its end.
#[uniffi::export]
pub fn usable(account: ManagedAccount, now: i64) -> bool {
    is_usable(&account, now)
}

fn is_usable(account: &ManagedAccount, now: i64) -> bool {
    !account.removed
        && !account.disabled
        && account.ends.as_ref().is_none_or(|ends| !passed(ends, now))
}

fn owns(account: &ManagedAccount, library: &str) -> bool {
    account
        .grants
        .iter()
        .any(|g| g.library == library && g.level == "owner")
}

/// The libraries this account owns that no other account that is not removed owns.
#[uniffi::export]
pub fn orphaned_libraries(account_id: String, accounts: Vec<ManagedAccount>) -> Vec<String> {
    let Some(this) = accounts.iter().find(|a| a.account_id == account_id) else {
        return Vec::new();
    };
    let mut out: Vec<String> = Vec::new();
    for g in this.grants.iter().filter(|g| g.level == "owner") {
        let shared = accounts
            .iter()
            .any(|a| a.account_id != account_id && !a.removed && owns(a, &g.library));
        if !shared && !out.contains(&g.library) {
            out.push(g.library.clone());
        }
    }
    out
}

/// The other accounts that can be used, the viewer's own first.
#[uniffi::export]
pub fn new_owner_candidates(
    account_id: String,
    accounts: Vec<ManagedAccount>,
    now: i64,
    viewer_id: Option<String>,
) -> Vec<ManagedAccount> {
    let (mut first, rest): (Vec<_>, Vec<_>) = accounts
        .into_iter()
        .filter(|a| a.account_id != account_id && is_usable(a, now))
        .partition(|a| viewer_id.as_deref() == Some(a.account_id.as_str()));
    first.extend(rest);
    first
}

/// Whether this account is an administrator and no other administrator can be used and has no end.
#[uniffi::export]
pub fn only_administrator(account_id: String, accounts: Vec<ManagedAccount>, now: i64) -> bool {
    let is_admin = accounts
        .iter()
        .any(|a| a.account_id == account_id && a.role == "administrator");
    is_admin
        && !accounts.iter().any(|a| {
            a.account_id != account_id
                && a.role == "administrator"
                && is_usable(a, now)
                && a.ends.is_none()
        })
}

/// What an administrator may do with one person.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct PersonControls {
    pub administer: bool,
    /// The only administrator: no turning off, no end, no making a member.
    pub locked: bool,
    pub can_remove: bool,
    pub can_reset: bool,
}

#[uniffi::export]
pub fn person_controls(
    viewer: Viewer,
    account_id: String,
    accounts: Vec<ManagedAccount>,
    now: i64,
) -> PersonControls {
    let this = accounts.iter().find(|a| a.account_id == account_id);
    let administer = viewer.administrator && this.is_some_and(|a| !a.removed);
    let locked = only_administrator(account_id.clone(), accounts.clone(), now);
    let own = viewer.account_id.as_deref() == Some(account_id.as_str());
    PersonControls {
        administer,
        locked,
        can_remove: administer && !own && !locked,
        can_reset: administer && this.is_some_and(|a| is_usable(a, now) && !a.outside),
    }
}

// Relationship words.

static RELATIONS: LazyLock<BTreeMap<String, Vec<String>>> = LazyLock::new(|| {
    serde_json::from_str(include_str!("../../shared/relations.json"))
        .expect("shared/relations.json is an object of word lists")
});

/// The word for a relationship key: a woman's, a man's, or the one for no gender known.
#[uniffi::export]
pub fn relation_word(relation: Option<String>, gender: Option<String>) -> Option<String> {
    let words = RELATIONS.get(&relation?)?;
    let at = match gender.as_deref() {
        Some("female") => 0,
        Some("male") => 1,
        _ => 2,
    };
    words.get(at).cloned()
}

/// Every relationship key there is a word for.
#[uniffi::export]
pub fn relation_keys() -> Vec<String> {
    RELATIONS.keys().cloned().collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    const NOW: i64 = 1_800_000_000; // 2027-01-15T08:00:00Z
    const FUTURE: &str = "2027-06-01T00:00:00Z";
    const PAST: &str = "2026-01-01T00:00:00Z";

    fn grant(library: &str, level: &str) -> Grant {
        Grant {
            library: library.into(),
            level: level.into(),
        }
    }

    fn acct(id: &str, role: &str) -> ManagedAccount {
        ManagedAccount {
            account_id: id.into(),
            login: id.into(),
            name: id.to_uppercase(),
            role: role.into(),
            disabled: false,
            removed: false,
            ends: None,
            created: "2026-01-01T00:00:00Z".into(),
            grants: Vec::new(),
            outside: false,
        }
    }

    fn inv(id: &str, state: &str, created: &str) -> Invitation {
        Invitation {
            link_id: id.into(),
            name: format!("Invited {id}"),
            role: "member".into(),
            created: created.into(),
            ends: Some(FUTURE.into()),
            state: state.into(),
            grants: Vec::new(),
            groups: Vec::new(),
            own_library: true,
            account_ends: None,
            relation: None,
        }
    }

    fn mem(id: &str, account: Option<&str>) -> FamilyMember {
        FamilyMember {
            member_id: id.into(),
            name: format!("Member {id}"),
            has_account: account.is_some(),
            account_id: account.map(String::from),
            gender: None,
            memorial: false,
            rename_self: false,
            has_picture: false,
            relation: None,
        }
    }

    fn viewer(id: &str, administrator: bool) -> Viewer {
        Viewer {
            account_id: Some(id.into()),
            administrator,
        }
    }

    fn json_of(text: &str) -> Value {
        serde_json::from_str(text).unwrap()
    }

    fn info(slug: &str, name: &str) -> LibraryInfo {
        LibraryInfo {
            library_id: format!("id-{slug}"),
            slug: slug.into(),
            name: name.into(),
            level: "owner".into(),
            uploads: true,
            dated: 0,
            undated: 0,
            trashed: 0,
        }
    }

    #[test]
    fn paths_encode_every_id() {
        assert_eq!(accounts_path(), "api/v1/accounts");
        assert_eq!(account_path("a/b".into()), "api/v1/accounts/a%2Fb");
        assert_eq!(
            account_remove_path("a b".into()),
            "api/v1/accounts/a%20b/remove"
        );
        assert_eq!(
            account_reset_path("a?b".into()),
            "api/v1/accounts/a%3Fb/reset"
        );
        assert_eq!(
            account_devices_path("a#b".into()),
            "api/v1/accounts/a%23b/devices"
        );
        assert_eq!(
            account_device_remove_path("a/b".into(), "d e".into()),
            "api/v1/accounts/a%2Fb/devices/d%20e/remove"
        );
        assert_eq!(own_name_path(), "api/v1/account/name");
        assert_eq!(invitations_path(), "api/v1/invitations");
        assert_eq!(invitation_path("l/1".into()), "api/v1/invitations/l%2F1");
        assert_eq!(
            invitation_remove_path("l 1".into()),
            "api/v1/invitations/l%201/remove"
        );
        assert_eq!(family_path(), "api/v1/family");
        assert_eq!(family_members_path(), "api/v1/family/members");
        assert_eq!(
            family_member_path("m/1".into()),
            "api/v1/family/members/m%2F1"
        );
        assert_eq!(
            family_member_remove_path("m 1".into()),
            "api/v1/family/members/m%201/remove"
        );
        assert_eq!(family_relations_path(), "api/v1/family/relations");
        assert_eq!(family_me_path(), "api/v1/family/me");
    }

    #[test]
    fn the_member_picture_size_is_kept_between_96_and_320() {
        assert_eq!(
            member_picture_path("m/1".into(), 200),
            "api/v1/members/m%2F1/picture?size=200"
        );
        assert!(member_picture_path("m".into(), 10).ends_with("size=96"));
        assert!(member_picture_path("m".into(), 5000).ends_with("size=320"));
    }

    #[test]
    fn accounts_are_read_with_absent_lists_and_flags_empty() {
        let got = read_accounts(
            r#"{"accounts":[{"account_id":"a1","login":"ari","name":"Ari","role":"member",
            "created":"2026-01-01T00:00:00Z","extra":1,
            "grants":[{"library":"family","level":"owner"}]},
            {"account_id":"a2","login":"x","name":"X","role":"administrator","disabled":true,
            "removed":true,"ends":"2027-01-31T00:00:00Z","created":"2026-01-02T00:00:00Z"}]}"#
                .into(),
        )
        .unwrap();
        assert_eq!(got.len(), 2);
        assert!(!got[0].disabled && !got[0].removed);
        assert_eq!(got[0].ends, None);
        assert_eq!(got[0].grants, vec![grant("family", "owner")]);
        assert!(got[1].disabled && got[1].removed);
        assert_eq!(got[1].ends.as_deref(), Some("2027-01-31T00:00:00Z"));
        assert!(got[1].grants.is_empty());
        let one = read_account_answer(
            r#"{"account":{"account_id":"a1","login":"w","name":"W","role":"member","created":"c"}}"#
                .into(),
        )
        .unwrap();
        assert_eq!(one.account_id, "a1");
        assert!(read_accounts("{}".into()).unwrap().is_empty());
    }

    #[test]
    fn an_invitation_without_own_library_reads_true() {
        let text = r#"{"invitation":{"link_id":"l1","name":"Ana","role":"member",
            "created":"2026-12-01T00:00:00Z","state":"live","unknown":[1],
            "groups":[{"group_id":"g1","name":"Cousins"}],
            "relation":{"kind":"parent","of":"m1"}},"token":"fi1_abc"}"#;
        let made = read_invitation_made(text.into()).unwrap();
        assert!(made.invitation.own_library);
        assert_eq!(made.token, "fi1_abc");
        assert_eq!(made.invitation.groups[0].name, "Cousins");
        assert_eq!(
            made.invitation.relation,
            Some(InvitationRelation {
                kind: "parent".into(),
                of: "m1".into()
            })
        );
        let again = read_invitation_again(text.replace(r#","token":"fi1_abc""#, "")).unwrap();
        assert_eq!(again.token, None);
        let answer = read_invitation_answer(
            r#"{"invitation":{"link_id":"l1","name":"Ana","role":"member","created":"c",
            "state":"withdrawn","own_library":false}}"#
                .into(),
        )
        .unwrap();
        assert!(!answer.own_library);
        assert_eq!(answer.state, "withdrawn");
        let list = read_invitations(
            r#"{"invitations":[{"link_id":"l1","name":"A","role":"member","created":"c","state":"used"}]}"#
                .into(),
        )
        .unwrap();
        assert_eq!(list.len(), 1);
    }

    #[test]
    fn a_reset_link_is_read() {
        let got =
            read_reset_link(r#"{"token":"fr1_x","ends":"2026-12-15T00:00:00Z"}"#.into()).unwrap();
        assert_eq!(got.token, "fr1_x");
        assert_eq!(got.ends, "2026-12-15T00:00:00Z");
    }

    #[test]
    fn a_member_without_memorial_reads_false() {
        let family = read_family(
            r#"{"me":"m1","members":[
            {"member_id":"m1","name":"Me","has_account":true,"account_id":"a1","future":true},
            {"member_id":"m2","name":"Mum","has_account":false,"gender":"female",
            "memorial":true,"rename_self":true,"has_picture":true,"relation":"parent"}],
            "relations":[{"kind":"parent","a":"m2","b":"m1"}]}"#
                .into(),
        )
        .unwrap();
        assert_eq!(family.me.as_deref(), Some("m1"));
        assert!(!family.members[0].memorial);
        assert!(!family.members[0].has_picture);
        assert!(family.members[1].memorial && family.members[1].has_picture);
        assert_eq!(family.members[1].relation.as_deref(), Some("parent"));
        assert_eq!(family.relations.len(), 1);
        let none = read_family(r#"{"members":[]}"#.into()).unwrap();
        assert_eq!(none.me, None);
        let one = read_member_answer(r#"{"member":{"member_id":"m3","name":"N"}}"#.into()).unwrap();
        assert!(!one.has_account && !one.memorial);
    }

    fn request(role: &str) -> InvitationRequest {
        InvitationRequest {
            name: "  Ana  ".into(),
            role: role.into(),
            grants: vec![grant("family", "writer")],
            groups: Vec::new(),
            own_library: true,
            account_ends: None,
            relation: None,
        }
    }

    #[test]
    fn a_member_invitation_writes_its_grants_and_an_administrator_one_does_not() {
        let body = json_of(&invitation_body(request("member"), None).unwrap());
        assert_eq!(body["name"], "Ana");
        assert_eq!(body["role"], "member");
        assert_eq!(body["own_library"], true);
        assert_eq!(body["grants"][0]["library"], "family");
        assert_eq!(body["grants"][0]["level"], "writer");
        assert!(body.get("groups").is_none());
        assert!(body.get("account_ends").is_none());
        assert!(body.get("relation").is_none());
        let admin = json_of(&invitation_body(request("administrator"), None).unwrap());
        assert!(admin.get("grants").is_none());
        let mut bare = request("member");
        bare.grants.clear();
        assert!(
            json_of(&invitation_body(bare, None).unwrap())
                .get("grants")
                .is_none()
        );
    }

    #[test]
    fn an_invitation_writes_groups_ends_and_relation_when_given() {
        let mut r = request("member");
        r.groups = vec!["g1".into()];
        r.account_ends = Some(FUTURE.into());
        r.own_library = false;
        r.relation = Some(InvitationRelation {
            kind: "friend".into(),
            of: "m1".into(),
        });
        let body = json_of(&invitation_body(r, None).unwrap());
        assert_eq!(body["groups"][0], "g1");
        assert_eq!(body["account_ends"], FUTURE);
        assert_eq!(body["own_library"], false);
        assert_eq!(body["relation"]["kind"], "friend");
        assert_eq!(body["relation"]["of"], "m1");
    }

    #[test]
    fn an_invitation_is_refused_for_a_bad_name_role_level_or_relation() {
        let mut r = request("member");
        r.name = "   ".into();
        assert!(invitation_body(r, None).is_err());
        let mut r = request("member");
        r.name = "x".repeat(65);
        assert!(invitation_body(r, None).is_err());
        let mut r = request("member");
        r.name = "é".repeat(64);
        assert!(invitation_body(r, None).is_ok());
        assert!(invitation_body(request("owner"), None).is_err());
        let mut r = request("member");
        r.grants = vec![grant("family", "owner")];
        assert!(invitation_body(r, None).is_err());
        let mut r = request("member");
        r.relation = Some(InvitationRelation {
            kind: "child".into(),
            of: "m1".into(),
        });
        assert!(invitation_body(r, None).is_err());
    }

    #[test]
    fn an_account_change_writes_exactly_one_key() {
        assert_eq!(
            account_change_body(AccountChange::Ends { ends: None }, None).unwrap(),
            r#"{"ends":null}"#
        );
        assert_eq!(
            account_change_body(
                AccountChange::Ends {
                    ends: Some(FUTURE.into())
                },
                None
            )
            .unwrap(),
            format!(r#"{{"ends":"{FUTURE}"}}"#)
        );
        assert_eq!(
            account_change_body(AccountChange::Disabled { value: true }, None).unwrap(),
            r#"{"disabled":true}"#
        );
        assert_eq!(
            account_change_body(
                AccountChange::Role {
                    role: "member".into()
                },
                None
            )
            .unwrap(),
            r#"{"role":"member"}"#
        );
        assert_eq!(
            account_change_body(
                AccountChange::Name {
                    name: " Ari ".into()
                },
                None
            )
            .unwrap(),
            r#"{"name":"Ari"}"#
        );
        assert_eq!(
            account_change_body(
                AccountChange::Grants {
                    grants: vec![grant("family", "owner")]
                },
                None
            )
            .unwrap(),
            r#"{"grants":[{"level":"owner","library":"family"}]}"#
        );
        assert!(account_change_body(AccountChange::Name { name: "".into() }, None).is_err());
        assert!(
            account_change_body(
                AccountChange::Role {
                    role: "root".into()
                },
                None
            )
            .is_err()
        );
    }

    #[test]
    fn what_makes_an_administrator_or_a_reset_link_carries_the_password_of_who_asks() {
        let invited = invitation_body(request("administrator"), Some("anna's own".into()));
        assert_eq!(json_of(&invited.unwrap())["current"], "anna's own");
        let role = AccountChange::Role {
            role: "administrator".into(),
        };
        assert_eq!(
            json_of(&account_change_body(role, Some("anna's own".into())).unwrap()),
            json!({"role": "administrator", "current": "anna's own"})
        );
        assert_eq!(
            json_of(&reset_link_body("anna's own".into())),
            json!({"current": "anna's own"})
        );
        let without = json_of(&invitation_body(request("administrator"), None).unwrap());
        assert!(without.get("current").is_none());
    }

    #[test]
    fn a_removal_names_new_owners_only_when_there_are_some() {
        assert_eq!(remove_body(Vec::new()), "{}");
        let body = json_of(&remove_body(vec![NewOwner {
            library: "family".into(),
            account_id: "a2".into(),
        }]));
        assert_eq!(body["new_owners"][0]["library"], "family");
        assert_eq!(body["new_owners"][0]["account_id"], "a2");
    }

    #[test]
    fn a_name_is_checked_before_it_is_sent() {
        assert_eq!(own_name_body("  Ari ".into()).unwrap(), r#"{"name":"Ari"}"#);
        assert!(own_name_body(" ".into()).is_err());
        assert!(own_name_body("x".repeat(65)).is_err());
        assert_eq!(check_name("Ari".into()), None);
        assert!(check_name("".into()).is_some());
        assert!(check_name("x".repeat(65)).is_some());
    }

    #[test]
    fn a_member_change_writes_one_key() {
        assert_eq!(
            member_change_body(MemberChange::Memorial { value: true }).unwrap(),
            r#"{"memorial":true}"#
        );
        assert_eq!(
            member_change_body(MemberChange::RenameSelf { value: false }).unwrap(),
            r#"{"rename_self":false}"#
        );
        assert_eq!(
            member_change_body(MemberChange::Gender {
                gender: Some("female".into())
            })
            .unwrap(),
            r#"{"gender":"female"}"#
        );
        assert_eq!(
            member_change_body(MemberChange::Gender { gender: None }).unwrap(),
            r#"{"gender":null}"#
        );
        assert!(
            member_change_body(MemberChange::Gender {
                gender: Some("x".into())
            })
            .is_err()
        );
        assert_eq!(
            member_change_body(MemberChange::Picture { picture: None }).unwrap(),
            r#"{"picture":null}"#
        );
        let body = json_of(
            &member_change_body(MemberChange::Picture {
                picture: Some(MemberPicture {
                    library_id: "lib".into(),
                    asset_id: "as".into(),
                    face_box: FaceBox {
                        x: 1,
                        y: 2,
                        w: 3,
                        h: 4,
                    },
                }),
            })
            .unwrap(),
        );
        assert_eq!(body["picture"]["library_id"], "lib");
        assert_eq!(body["picture"]["asset_id"], "as");
        assert_eq!(body["picture"]["box"], json!([1, 2, 3, 4]));
    }

    #[test]
    fn each_relate_choice_writes_the_servers_fact() {
        let b = |c, remove| json_of(&relate_body(c, "m2".into(), remove));
        assert_eq!(
            b(RelateChoice::Parent, false),
            json!({"kind":"parent","a":"m2","b":"me"})
        );
        assert_eq!(
            b(RelateChoice::Child, false),
            json!({"kind":"parent","a":"me","b":"m2"})
        );
        assert_eq!(
            b(RelateChoice::Partner, false),
            json!({"kind":"partner","a":"me","b":"m2"})
        );
        assert_eq!(
            b(RelateChoice::Sibling, false),
            json!({"kind":"sibling","a":"me","b":"m2"})
        );
        assert_eq!(
            b(RelateChoice::Relative, false),
            json!({"kind":"relative","a":"me","b":"m2"})
        );
        assert_eq!(
            b(RelateChoice::Friend, true),
            json!({"kind":"friend","a":"me","b":"m2","remove":true})
        );
    }

    #[test]
    fn a_parent_fact_reads_back_as_parent_or_child_by_its_end() {
        let fam = |a: &str, b: &str, kind: &str| Family {
            me: Some("me1".into()),
            members: Vec::new(),
            relations: vec![
                FamilyFact {
                    kind: "friend".into(),
                    a: "x".into(),
                    b: "y".into(),
                },
                FamilyFact {
                    kind: kind.into(),
                    a: a.into(),
                    b: b.into(),
                },
            ],
        };
        assert_eq!(
            relate_choice_of(fam("o", "me1", "parent"), "o".into()),
            Some(RelateChoice::Parent)
        );
        assert_eq!(
            relate_choice_of(fam("me1", "o", "parent"), "o".into()),
            Some(RelateChoice::Child)
        );
        assert_eq!(
            relate_choice_of(fam("o", "me1", "sibling"), "o".into()),
            Some(RelateChoice::Sibling)
        );
        assert_eq!(
            relate_choice_of(fam("me1", "o", "friend"), "o".into()),
            Some(RelateChoice::Friend)
        );
        assert_eq!(
            relate_choice_of(fam("me1", "o", "partner"), "o".into()),
            Some(RelateChoice::Partner)
        );
        assert_eq!(
            relate_choice_of(fam("o", "me1", "relative"), "o".into()),
            Some(RelateChoice::Relative)
        );
        assert_eq!(
            relate_choice_of(fam("me1", "o", "parent"), "z".into()),
            None
        );
        let mut no_me = fam("me1", "o", "parent");
        no_me.me = None;
        assert_eq!(relate_choice_of(no_me, "o".into()), None);
    }

    #[test]
    fn links_put_the_token_after_a_hash() {
        assert_eq!(
            invitation_link("https://f.example/".into(), "fi1_a".into()),
            "https://f.example/join#fi1_a"
        );
        assert_eq!(
            reset_link("https://f.example".into(), "fr1_a".into()),
            "https://f.example/reset#fr1_a"
        );
    }

    fn family_of(me: Option<&str>, members: Vec<FamilyMember>) -> Family {
        Family {
            me: me.map(String::from),
            members,
            relations: Vec::new(),
        }
    }

    #[test]
    fn an_administrators_list_has_live_invitations_newest_first_then_accounts_then_removed() {
        let mut gone = acct("a3", "member");
        gone.removed = true;
        let mut ari = mem("m1", Some("a1"));
        ari.relation = Some("parent".into());
        ari.gender = Some("female".into());
        ari.memorial = true;
        ari.has_picture = true;
        let list = family_list(
            viewer("a1", true),
            vec![gone, acct("a1", "administrator"), acct("a2", "member")],
            vec![
                inv("old", "live", "2026-12-01T00:00:00Z"),
                inv("used", "used", "2026-12-05T00:00:00Z"),
                inv("new", "live", "2026-12-10T00:00:00Z"),
            ],
            family_of(Some("m1"), vec![ari, mem("m9", None)]),
            None,
            Vec::new(),
            NOW,
        );
        let ids: Vec<&str> = list.rows.iter().map(|r| r.id.as_str()).collect();
        assert_eq!(ids, ["new", "old", "a1", "a2", "a3"]);
        assert_eq!(list.rows[0].kind, RowKind::Invitation);
        assert_eq!(
            list.rows[0].state,
            RowState::Invited {
                ends: Some(FUTURE.into())
            }
        );
        let a1 = &list.rows[2];
        assert!(a1.own);
        assert_eq!(a1.kind, RowKind::Account);
        assert_eq!(a1.relation.as_deref(), Some("parent"));
        assert_eq!(a1.gender.as_deref(), Some("female"));
        assert!(a1.memorial && a1.has_picture);
        assert_eq!(a1.member_id.as_deref(), Some("m1"));
        assert_eq!(a1.sees, Sees::Everything);
        assert!(!list.rows[3].own);
        assert_eq!(list.rows[3].member_id, None);
        assert_eq!(list.rows[3].sees, Sees::NoLibrary);
        assert_eq!(list.rows[4].state, RowState::Removed);
        assert_eq!(list.without_account.len(), 1);
        assert_eq!(list.without_account[0].kind, RowKind::Member);
        assert_eq!(list.without_account[0].id, "m9");
        assert_eq!(list.total, 4);
    }

    #[test]
    fn a_rows_state_follows_its_end_and_whether_it_is_turned_off() {
        let mut future = acct("a1", "member");
        future.ends = Some(FUTURE.into());
        let mut passed_end = acct("a2", "member");
        passed_end.ends = Some(PAST.into());
        let mut off = acct("a3", "member");
        off.disabled = true;
        let mut off_future = acct("a4", "member");
        off_future.disabled = true;
        off_future.ends = Some(FUTURE.into());
        let mut removed = acct("a5", "member");
        removed.removed = true;
        removed.disabled = true;
        let list = family_list(
            viewer("a0", true),
            vec![
                future,
                passed_end,
                off,
                off_future,
                removed,
                acct("a6", "member"),
            ],
            Vec::new(),
            family_of(None, Vec::new()),
            None,
            Vec::new(),
            NOW,
        );
        let states: Vec<RowState> = list.rows.iter().map(|r| r.state.clone()).collect();
        assert_eq!(
            states,
            vec![
                RowState::Ends {
                    ends: FUTURE.into()
                },
                RowState::Off,
                RowState::Off,
                RowState::Off,
                RowState::Ordinary,
                RowState::Removed,
            ]
        );
    }

    #[test]
    fn what_a_person_sees_comes_from_the_role_and_the_grants() {
        let libs = vec![info("family", "The family")];
        assert_eq!(sees("administrator", &[], &libs), Sees::Everything);
        assert_eq!(sees("member", &[], &libs), Sees::NoLibrary);
        assert_eq!(
            sees("member", &[grant("family", "reader")], &libs),
            Sees::Library {
                name: "The family".into(),
                level: "reader".into()
            }
        );
        assert_eq!(
            sees("member", &[grant("trip", "writer")], &libs),
            Sees::Library {
                name: "trip".into(),
                level: "writer".into()
            }
        );
        assert_eq!(
            sees(
                "member",
                &[grant("family", "reader"), grant("trip", "owner")],
                &libs
            ),
            Sees::Libraries { count: 2 }
        );
    }

    #[test]
    fn a_group_filter_leaves_out_invitations_and_members_without_an_account() {
        let list = family_list(
            viewer("a1", true),
            vec![
                acct("a1", "administrator"),
                acct("a2", "member"),
                acct("a3", "member"),
            ],
            vec![inv("l1", "live", "2026-12-01T00:00:00Z")],
            family_of(Some("m1"), vec![mem("m1", Some("a1")), mem("m9", None)]),
            Some(vec!["a2".into(), "a3".into()]),
            Vec::new(),
            NOW,
        );
        let ids: Vec<&str> = list.rows.iter().map(|r| r.id.as_str()).collect();
        assert_eq!(ids, ["a2", "a3"]);
        assert!(list.without_account.is_empty());
        assert_eq!(list.total, 4);
    }

    #[test]
    fn a_members_list_has_the_other_people_with_accounts_and_no_states() {
        let mut dad = mem("m2", Some("a2"));
        dad.relation = Some("parent".into());
        let family = family_of(
            Some("m1"),
            vec![
                mem("m1", Some("a1")),
                dad,
                mem("m3", Some("a3")),
                mem("m9", None),
            ],
        );
        let list = family_list(
            viewer("a1", false),
            Vec::new(),
            vec![inv("l1", "live", "2026-12-01T00:00:00Z")],
            family.clone(),
            None,
            Vec::new(),
            NOW,
        );
        let ids: Vec<&str> = list.rows.iter().map(|r| r.id.as_str()).collect();
        assert_eq!(ids, ["a2", "a3"]);
        assert!(list.rows.iter().all(|r| r.kind == RowKind::Account
            && r.sees == Sees::Nothing
            && r.state == RowState::Ordinary));
        assert_eq!(list.rows[0].relation.as_deref(), Some("parent"));
        assert_eq!(list.without_account.len(), 1);
        assert_eq!(list.total, 3);
        let filtered = family_list(
            viewer("a1", false),
            Vec::new(),
            Vec::new(),
            family,
            Some(vec!["a3".into()]),
            Vec::new(),
            NOW,
        );
        assert_eq!(filtered.rows.len(), 1);
        assert_eq!(filtered.rows[0].id, "a3");
        assert!(filtered.without_account.is_empty());
        assert_eq!(filtered.total, 3);
    }

    #[test]
    fn an_account_is_usable_until_it_is_removed_off_or_past_its_end() {
        assert!(usable(acct("a", "member"), NOW));
        let mut future = acct("a", "member");
        future.ends = Some(FUTURE.into());
        assert!(usable(future, NOW));
        let mut past = acct("a", "member");
        past.ends = Some(PAST.into());
        assert!(!usable(past, NOW));
        let mut off = acct("a", "member");
        off.disabled = true;
        assert!(!usable(off, NOW));
        let mut removed = acct("a", "member");
        removed.removed = true;
        assert!(!usable(removed, NOW));
        let mut odd = acct("a", "member");
        odd.ends = Some("not a time".into());
        assert!(usable(odd, NOW));
    }

    #[test]
    fn a_library_only_this_account_owns_is_orphaned() {
        let mut a1 = acct("a1", "member");
        a1.grants = vec![grant("mine", "owner"), grant("shared", "owner")];
        let mut a2 = acct("a2", "member");
        a2.grants = vec![grant("shared", "owner"), grant("mine", "reader")];
        let mut a3 = acct("a3", "member");
        a3.removed = true;
        a3.grants = vec![grant("mine", "owner")];
        let accounts = vec![a1, a2, a3];
        assert_eq!(
            orphaned_libraries("a1".into(), accounts.clone()),
            vec!["mine".to_string()]
        );
        assert!(orphaned_libraries("a2".into(), accounts.clone()).is_empty());
        assert!(orphaned_libraries("nobody".into(), accounts).is_empty());
    }

    #[test]
    fn new_owner_candidates_put_the_viewer_first_and_leave_out_the_unusable() {
        let mut off = acct("a4", "member");
        off.disabled = true;
        let mut gone = acct("a5", "member");
        gone.removed = true;
        let accounts = vec![
            acct("a1", "member"),
            acct("a2", "member"),
            acct("a3", "administrator"),
            off,
            gone,
        ];
        let got = new_owner_candidates("a1".into(), accounts.clone(), NOW, Some("a3".into()));
        let ids: Vec<&str> = got.iter().map(|a| a.account_id.as_str()).collect();
        assert_eq!(ids, ["a3", "a2"]);
        let none = new_owner_candidates("a1".into(), accounts, NOW, None);
        let ids: Vec<&str> = none.iter().map(|a| a.account_id.as_str()).collect();
        assert_eq!(ids, ["a2", "a3"]);
    }

    #[test]
    fn a_second_administrator_with_an_end_does_not_count() {
        let mut second = acct("a2", "administrator");
        let accounts = vec![acct("a1", "administrator"), second.clone()];
        assert!(!only_administrator("a1".into(), accounts, NOW));
        second.ends = Some(FUTURE.into());
        let accounts = vec![acct("a1", "administrator"), second.clone()];
        assert!(only_administrator("a1".into(), accounts.clone(), NOW));
        assert!(!only_administrator("a2".into(), accounts, NOW));
        let member = vec![acct("a1", "member"), acct("a2", "administrator")];
        assert!(!only_administrator("a1".into(), member, NOW));
        let mut off = acct("a2", "administrator");
        off.disabled = true;
        assert!(only_administrator(
            "a1".into(),
            vec![acct("a1", "administrator"), off],
            NOW
        ));
    }

    #[test]
    fn who_a_sign_in_service_signs_in_gets_no_reset_link() {
        let json = r#"{"accounts":[
            {"account_id":"a1","login":"anna","name":"Anna","role":"administrator","created":"2026-01-01T00:00:00Z"},
            {"account_id":"a2","login":"ben","name":"Ben","role":"member","created":"2026-01-01T00:00:00Z","outside":true}]}"#;
        let accounts = read_accounts(json.into()).unwrap();
        let of = |id: &str| person_controls(viewer("a1", true), id.into(), accounts.clone(), NOW);
        assert!(of("a1").can_reset);
        assert!(!of("a2").can_reset && of("a2").administer && of("a2").can_remove);
    }

    #[test]
    fn an_administrators_controls_follow_the_account() {
        let mut second = acct("a2", "member");
        second.ends = Some(FUTURE.into());
        let mut removed = acct("a3", "member");
        removed.removed = true;
        let mut off = acct("a4", "member");
        off.disabled = true;
        let accounts = vec![acct("a1", "administrator"), second, removed, off];
        let v = viewer("a1", true);
        let c = person_controls(v.clone(), "a2".into(), accounts.clone(), NOW);
        assert_eq!(
            c,
            PersonControls {
                administer: true,
                locked: false,
                can_remove: true,
                can_reset: true
            }
        );
        let own = person_controls(v.clone(), "a1".into(), accounts.clone(), NOW);
        assert!(own.administer && own.locked && !own.can_remove && own.can_reset);
        let gone = person_controls(v.clone(), "a3".into(), accounts.clone(), NOW);
        assert!(!gone.administer && !gone.can_remove && !gone.can_reset);
        let turned_off = person_controls(v, "a4".into(), accounts.clone(), NOW);
        assert!(turned_off.administer && turned_off.can_remove && !turned_off.can_reset);
        let member = person_controls(viewer("a2", false), "a1".into(), accounts, NOW);
        assert!(!member.administer && !member.can_remove && !member.can_reset);
    }

    #[test]
    fn the_relationship_words_cover_the_fourteen_keys_the_server_answers() {
        let mut expected = vec![
            "parent",
            "child",
            "partner",
            "sibling",
            "grandparent",
            "grandchild",
            "parent_in_law",
            "child_in_law",
            "sibling_in_law",
            "aunt_uncle",
            "niece_nephew",
            "cousin",
            "relative",
            "friend",
        ];
        expected.sort_unstable();
        assert_eq!(relation_keys(), expected);
        for key in relation_keys() {
            for gender in [Some("female"), Some("male"), None] {
                let word = relation_word(Some(key.clone()), gender.map(String::from));
                assert!(word.is_some_and(|w| !w.is_empty()), "{key}");
            }
        }
    }

    #[test]
    fn a_relationship_word_follows_the_gender() {
        let word = |r: Option<&str>, g: Option<&str>| {
            relation_word(r.map(String::from), g.map(String::from))
        };
        assert_eq!(
            word(Some("parent"), Some("female")).as_deref(),
            Some("Mother")
        );
        assert_eq!(
            word(Some("parent"), Some("male")).as_deref(),
            Some("Father")
        );
        assert_eq!(word(Some("parent"), None).as_deref(), Some("Parent"));
        assert_eq!(
            word(Some("parent"), Some("other")).as_deref(),
            Some("Parent")
        );
        assert_eq!(word(Some("nonsense"), None), None);
        assert_eq!(word(None, Some("female")), None);
    }
}
