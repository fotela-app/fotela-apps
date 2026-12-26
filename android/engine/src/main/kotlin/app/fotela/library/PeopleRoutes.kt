package app.fotela.library

import app.fotela.server.ServerException
import uniffi.fotela_app_core.AccountChange
import uniffi.fotela_app_core.CollectAnswer
import uniffi.fotela_app_core.CollectChange
import uniffi.fotela_app_core.CollectLink
import uniffi.fotela_app_core.CurrentPasswordFailure
import uniffi.fotela_app_core.DeviceInfo
import uniffi.fotela_app_core.Family
import uniffi.fotela_app_core.FamilyMember
import uniffi.fotela_app_core.Grantee
import uniffi.fotela_app_core.Invitation
import uniffi.fotela_app_core.InvitationAgain
import uniffi.fotela_app_core.InvitationMade
import uniffi.fotela_app_core.InvitationRequest
import uniffi.fotela_app_core.LibraryAccess
import uniffi.fotela_app_core.ManagedAccount
import uniffi.fotela_app_core.MemberChange
import uniffi.fotela_app_core.NewOwner
import uniffi.fotela_app_core.Person
import uniffi.fotela_app_core.RelateChoice
import uniffi.fotela_app_core.ResetLink
import uniffi.fotela_app_core.SharedLists
import uniffi.fotela_app_core.SharingGroup
import uniffi.fotela_app_core.WaitingAsset
import uniffi.fotela_app_core.accessBody
import uniffi.fotela_app_core.accountChangeBody
import uniffi.fotela_app_core.accountDeviceRemovePath
import uniffi.fotela_app_core.accountDevicesPath
import uniffi.fotela_app_core.accountPath
import uniffi.fotela_app_core.accountRemovePath
import uniffi.fotela_app_core.accountResetPath
import uniffi.fotela_app_core.accountsPath
import uniffi.fotela_app_core.albumLeavePath
import uniffi.fotela_app_core.assetsBody
import uniffi.fotela_app_core.collectChangeBody
import uniffi.fotela_app_core.collectLinkPath
import uniffi.fotela_app_core.collectPath
import uniffi.fotela_app_core.collectRemovePath
import uniffi.fotela_app_core.currentPasswordFailure
import uniffi.fotela_app_core.familyMePath
import uniffi.fotela_app_core.familyMemberPath
import uniffi.fotela_app_core.familyMemberRemovePath
import uniffi.fotela_app_core.familyPath
import uniffi.fotela_app_core.familyRelationsPath
import uniffi.fotela_app_core.groupChangeBody
import uniffi.fotela_app_core.groupChangePath
import uniffi.fotela_app_core.groupCreateBody
import uniffi.fotela_app_core.groupCreatePath
import uniffi.fotela_app_core.groupRemovePath
import uniffi.fotela_app_core.groupsPath
import uniffi.fotela_app_core.invitationBody
import uniffi.fotela_app_core.invitationPath
import uniffi.fotela_app_core.invitationRemovePath
import uniffi.fotela_app_core.invitationsPath
import uniffi.fotela_app_core.leaveOutPath
import uniffi.fotela_app_core.letInPath
import uniffi.fotela_app_core.libraryAccessPath
import uniffi.fotela_app_core.libraryLeavePath
import uniffi.fotela_app_core.makeCollectBody
import uniffi.fotela_app_core.memberChangeBody
import uniffi.fotela_app_core.peoplePath
import uniffi.fotela_app_core.readAccountAnswer
import uniffi.fotela_app_core.readAccounts
import uniffi.fotela_app_core.readAssetsAnswer
import uniffi.fotela_app_core.readCollectAnswer
import uniffi.fotela_app_core.readCollectLinkAnswer
import uniffi.fotela_app_core.readDevices
import uniffi.fotela_app_core.readFamily
import uniffi.fotela_app_core.readGroups
import uniffi.fotela_app_core.readInvitationAgain
import uniffi.fotela_app_core.readInvitationAnswer
import uniffi.fotela_app_core.readInvitationMade
import uniffi.fotela_app_core.readInvitations
import uniffi.fotela_app_core.readLibraryAccess
import uniffi.fotela_app_core.readMemberAnswer
import uniffi.fotela_app_core.readPeople
import uniffi.fotela_app_core.readResetLink
import uniffi.fotela_app_core.readSharedLists
import uniffi.fotela_app_core.readWaiting
import uniffi.fotela_app_core.relateBody
import uniffi.fotela_app_core.removeBody
import uniffi.fotela_app_core.resetLinkBody
import uniffi.fotela_app_core.sharedPath
import uniffi.fotela_app_core.sharedSeenPath
import uniffi.fotela_app_core.waitingPath

// What the client asks about the people of the server: their accounts, the family, invitations,
// and what is shared with whom. None of these is asked a second time by itself.

// The accounts, for an administrator. Where someone is given power over the server, it wants the
// administrator's own password as `current`. A server from before that refuses the field like any it
// does not know, so it is left out until the server has asked for it: see [currentPassword].

/** What this failure says of the `current` password; null when it says nothing of it. */
fun Throwable.currentPassword(): CurrentPasswordFailure? = (this as? ServerException)
    ?.let { currentPasswordFailure(it.status.toUShort(), it.code, it.retryAfterSeconds) }
    ?.takeIf { it != CurrentPasswordFailure.Other }

suspend fun LibraryClient.accounts(): List<ManagedAccount> = read({ accountsPath() }, how = ::readAccounts)

suspend fun LibraryClient.changeAccount(id: String, change: AccountChange, current: String? = null): ManagedAccount =
    ask({ accountPath(id) }, { accountChangeBody(change, current) }, ::readAccountAnswer)

/** [newOwners] get the libraries that only this account owns. */
suspend fun LibraryClient.removeAccount(id: String, newOwners: List<NewOwner>): ManagedAccount =
    ask({ accountRemovePath(id) }, { removeBody(newOwners) }, ::readAccountAnswer)

/** A link that sets a new password once. Its token is in no other answer: it is shown and not kept. */
suspend fun LibraryClient.makeResetLink(id: String, current: String? = null): ResetLink =
    ask({ accountResetPath(id) }, { if (current == null) "{}" else resetLinkBody(current) }, ::readResetLink)

suspend fun LibraryClient.accountDevices(id: String): List<DeviceInfo> = read({ accountDevicesPath(id) }, how = ::readDevices)

suspend fun LibraryClient.removeAccountDevice(id: String, device: String) = ask({ accountDeviceRemovePath(id, device) }) {}

// Invitations, for an administrator.

suspend fun LibraryClient.invitations(): List<Invitation> = read({ invitationsPath() }, how = ::readInvitations)

suspend fun LibraryClient.invite(request: InvitationRequest, current: String? = null): InvitationMade =
    ask({ invitationsPath() }, { invitationBody(request, current) }, ::readInvitationMade)

/** One invitation, with its token for as long as it can be used. An administrator's has it only when it is made. */
suspend fun LibraryClient.invitation(link: String): InvitationAgain = read({ invitationPath(link) }, how = ::readInvitationAgain)

suspend fun LibraryClient.withdrawInvitation(link: String): Invitation = ask({ invitationRemovePath(link) }, how = ::readInvitationAnswer)

// The family.

suspend fun LibraryClient.family(): Family = read({ familyPath() }, how = ::readFamily)

/** Makes this account's own member where it has none. */
suspend fun LibraryClient.ownMember(): Family = ask({ familyMePath() }, how = ::readFamily)

/** Says that [other] is [choice] to this account, or with [remove] no longer is. The own member has to be there. */
suspend fun LibraryClient.relate(choice: RelateChoice, other: String, remove: Boolean): Family =
    ask({ familyRelationsPath() }, { relateBody(choice, other, remove) }, ::readFamily)

suspend fun LibraryClient.changeMember(id: String, change: MemberChange): FamilyMember =
    ask({ familyMemberPath(id) }, { memberChangeBody(change) }, ::readMemberAnswer)

/** Only a member without an account; what was said of them goes too. */
suspend fun LibraryClient.removeMember(id: String) = ask({ familyMemberRemovePath(id) }) {}

// Sharing.

/** The other accounts of the server, by name. Not the people in photos. */
suspend fun LibraryClient.people(): List<Person> = read({ peoplePath() }, how = ::readPeople)

suspend fun LibraryClient.groups(): List<SharingGroup> = read({ groupsPath() }, how = ::readGroups)

suspend fun LibraryClient.makeGroup(name: String, members: List<String>) = ask({ groupCreatePath() }, { groupCreateBody(name, members) }) {}

/** Sends only what is different from [group], and nothing at all when nothing is. */
suspend fun LibraryClient.changeGroup(group: SharingGroup, name: String, members: List<String>) {
    val body = core { groupChangeBody(group, name, members) } ?: return
    ask({ groupChangePath(group.groupId) }, { body }) {}
}

suspend fun LibraryClient.removeGroup(id: String) = ask({ groupRemovePath(id) }) {}

suspend fun LibraryClient.sharedWithMe(): SharedLists = read({ sharedPath() }, how = ::readSharedLists)

/** What is shared now is no longer new. */
suspend fun LibraryClient.sharedSeen() = ask({ sharedSeenPath() }) {}

suspend fun LibraryClient.access(slug: String): LibraryAccess = read({ libraryAccessPath(slug) }, how = ::readLibraryAccess)

/** [level] is `reader` or `writer`; null stops sharing. */
suspend fun LibraryClient.setAccess(slug: String, who: Grantee, level: String?): LibraryAccess =
    ask({ libraryAccessPath(slug) }, { accessBody(who, level) }, ::readLibraryAccess)

suspend fun LibraryClient.leaveLibrary(slug: String) = ask({ libraryLeavePath(slug) }) {}

suspend fun LibraryClient.leaveAlbum(id: String) = ask({ albumLeavePath(id) }) {}

// Photos collected from guests.

/** The album's link with its token; null when it has none. */
suspend fun LibraryClient.collectLink(album: String): CollectAnswer? = try {
    read({ collectPath(album) }, how = ::readCollectAnswer)
} catch (e: ServerException) {
    if (e.status == 404) null else throw e
}

suspend fun LibraryClient.makeCollectLink(album: String, ends: String?, review: Boolean, guestsSee: Boolean): CollectAnswer =
    ask({ collectPath(album) }, { makeCollectBody(ends, review, guestsSee) }, ::readCollectAnswer)

suspend fun LibraryClient.changeCollectLink(album: String, link: String, change: CollectChange): CollectLink =
    ask({ collectLinkPath(album, link) }, { collectChangeBody(change) }, ::readCollectLinkAnswer)

suspend fun LibraryClient.removeCollectLink(album: String, link: String) = ask({ collectRemovePath(album, link) }) {}

suspend fun LibraryClient.waiting(album: String): List<WaitingAsset> = read({ waitingPath(album) }, how = ::readWaiting)

/** Puts waiting photos into the album and the library. A long list goes in parts; gives those it was done for. */
suspend fun LibraryClient.letIn(album: String, ids: List<String>): List<String> =
    ids.chunked(AT_ONCE).flatMap { part -> ask({ letInPath(album) }, { assetsBody(part) }, ::readAssetsAnswer) }

/** Puts waiting photos into the trash, as [letIn] does. */
suspend fun LibraryClient.leaveOut(album: String, ids: List<String>): List<String> =
    ids.chunked(AT_ONCE).flatMap { part -> ask({ leaveOutPath(album) }, { assetsBody(part) }, ::readAssetsAnswer) }

/** The most photos the server takes in one such request. */
private const val AT_ONCE = 1000
