import Foundation
import UIKit

/// Now, in whole seconds since 1970 UTC: the `now` every core function about times takes.
func nowSeconds() -> Int64 { Int64(Date().timeIntervalSince1970) }

/// The family and friends routes of the app contract: accounts, invitations, the family, sharing,
/// groups and collect links. The core builds every path and body and reads every answer; only the
/// request is made here. A link's token is passed through to the caller and kept nowhere.
extension LibraryClient {
    private func string(_ data: Data) -> String { String(decoding: data, as: UTF8.self) }
    private func getText(_ path: String) async throws -> String { string(try await get(path)) }
    private func postText(_ path: String, _ body: String = "{}") async throws -> String {
        string(try await post(path, body: body))
    }

    // MARK: Who this is

    /// The account id of this phone's token, from `GET /api/v1/session`; nil when none.
    func ownAccountId() async throws -> String? {
        struct Session: Decodable {
            struct Account: Decodable { var account_id: String? }
            var account: Account?
        }
        return try JSONDecoder().decode(Session.self, from: try await get("api/v1/session")).account?.account_id
    }

    // MARK: Accounts (an administrator's, but the own name)

    func accounts() async throws -> [ManagedAccount] {
        try readAccounts(json: try await getText(accountsPath()))
    }

    // `current` in these is the own password of the administrator who asks: `OwnPassword`.

    func changeAccount(_ accountId: String, _ change: AccountChange, current: String? = nil) async throws -> ManagedAccount {
        try readAccountAnswer(json: try await postText(accountPath(accountId: accountId),
                                                       try accountChangeBody(change: change, current: current)))
    }

    func removeAccount(_ accountId: String, newOwners: [NewOwner]) async throws -> ManagedAccount {
        try readAccountAnswer(json: try await postText(accountRemovePath(accountId: accountId), removeBody(newOwners: newOwners)))
    }

    func makeResetLink(_ accountId: String, current: String?) async throws -> ResetLink {
        try readResetLink(json: try await postText(accountResetPath(accountId: accountId),
                                                   current.map(resetLinkBody(current:)) ?? "{}"))
    }

    func accountDevices(_ accountId: String) async throws -> [DeviceInfo] {
        try readDevices(json: try await getText(accountDevicesPath(accountId: accountId)))
    }

    func removeAccountDevice(_ accountId: String, deviceId: String) async throws {
        _ = try await post(accountDeviceRemovePath(accountId: accountId, deviceId: deviceId), body: "{}")
    }

    func setOwnName(_ name: String) async throws -> ManagedAccount {
        try readAccountAnswer(json: try await postText(ownNamePath(), try ownNameBody(name: name)))
    }

    // MARK: Invitations

    func invitations() async throws -> [Invitation] {
        try readInvitations(json: try await getText(invitationsPath()))
    }

    func invite(_ request: InvitationRequest, current: String? = nil) async throws -> InvitationMade {
        try readInvitationMade(json: try await postText(invitationsPath(), try invitationBody(request: request, current: current)))
    }

    func invitation(_ linkId: String) async throws -> InvitationAgain {
        try readInvitationAgain(json: try await getText(invitationPath(linkId: linkId)))
    }

    func withdrawInvitation(_ linkId: String) async throws -> Invitation {
        try readInvitationAnswer(json: try await postText(invitationRemovePath(linkId: linkId)))
    }

    // MARK: The family

    func family() async throws -> Family {
        try readFamily(json: try await getText(familyPath()))
    }

    /// Makes this account's own member when it has none; the family as the server then answers it.
    func ownMember() async throws -> Family {
        try readFamily(json: try await postText(familyMePath()))
    }

    func relate(_ choice: RelateChoice, other memberId: String, remove: Bool) async throws -> Family {
        try readFamily(json: try await postText(familyRelationsPath(), relateBody(choice: choice, otherMemberId: memberId, remove: remove)))
    }

    func changeMember(_ memberId: String, _ change: MemberChange) async throws -> FamilyMember {
        try readMemberAnswer(json: try await postText(familyMemberPath(memberId: memberId), try memberChangeBody(change: change)))
    }

    /// Removes a member without an account, and the facts that name it.
    func removeMember(_ memberId: String) async throws {
        _ = try await post(familyMemberRemovePath(memberId: memberId), body: "{}")
    }

    /// The member's picture, square; nil when it has none or it cannot be read.
    func memberPicture(_ memberId: String, size: Int) async -> UIImage? {
        guard let data = try? await get(memberPicturePath(memberId: memberId, size: UInt32(max(96, min(320, size))))) else { return nil }
        return UIImage(data: data)
    }

    // MARK: Sharing

    func sharedLists() async throws -> SharedLists {
        try readSharedLists(json: try await getText(sharedPath()))
    }

    /// Tells the server this account has looked at what is shared with it.
    func sharedSeen() async throws {
        _ = try await post(sharedSeenPath(), body: "{}")
    }

    func groups() async throws -> [SharingGroup] {
        try readGroups(json: try await getText(groupsPath()))
    }

    func libraryAccess(_ slug: String) async throws -> LibraryAccess {
        try readLibraryAccess(json: try await getText(try libraryAccessPath(slug: slug)))
    }

    func setAccess(_ slug: String, _ grantee: Grantee, level: String?) async throws -> LibraryAccess {
        try readLibraryAccess(json: try await postText(try libraryAccessPath(slug: slug), try accessBody(grantee: grantee, level: level)))
    }

    func leaveLibrary(_ slug: String) async throws {
        _ = try await post(try libraryLeavePath(slug: slug), body: "{}")
    }

    func leaveAlbum(_ albumId: String) async throws {
        _ = try await post(albumLeavePath(albumId: albumId), body: "{}")
    }

    // MARK: Collect links

    /// The album's collect link with its token; nil when the album has none (404).
    func collectLink(_ albumId: String) async throws -> CollectAnswer? {
        do {
            return try readCollectAnswer(json: try await getText(collectPath(albumId: albumId)))
        } catch let error as ServerError where error.status == 404 {
            return nil
        }
    }

    func makeCollectLink(_ albumId: String, end: EndChoice, review: Bool, guestsSee: Bool) async throws -> CollectAnswer {
        let body = try makeCollectBody(ends: try Ends.time(end), review: review, guestsSee: guestsSee)
        return try readCollectAnswer(json: try await postText(collectPath(albumId: albumId), body))
    }

    func changeCollectLink(_ albumId: String, linkId: String, _ change: CollectChange) async throws -> CollectLink {
        let body = try collectChangeBody(change: change)
        return try readCollectLinkAnswer(json: try await postText(collectLinkPath(albumId: albumId, linkId: linkId), body))
    }

    func removeCollectLink(_ albumId: String, linkId: String) async throws {
        _ = try await post(collectRemovePath(albumId: albumId, linkId: linkId), body: "{}")
    }

    func waiting(_ albumId: String) async throws -> [WaitingAsset] {
        try readWaiting(json: try await getText(waitingPath(albumId: albumId)))
    }

    func letIn(_ albumId: String, ids: [String]) async throws -> [String] {
        try readAssetsAnswer(json: try await postText(letInPath(albumId: albumId), try assetsBody(ids: ids)))
    }

    func leaveOut(_ albumId: String, ids: [String]) async throws -> [String] {
        try readAssetsAnswer(json: try await postText(leaveOutPath(albumId: albumId), try assetsBody(ids: ids)))
    }
}
