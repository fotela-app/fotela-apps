package app.fotela.library

import uniffi.fotela_app_core.DeviceInfo
import uniffi.fotela_app_core.ServerState
import uniffi.fotela_app_core.SignInAsking
import uniffi.fotela_app_core.devicePath
import uniffi.fotela_app_core.devicesPath
import uniffi.fotela_app_core.newPasswordBody
import uniffi.fotela_app_core.ownNameBody
import uniffi.fotela_app_core.ownNamePath
import uniffi.fotela_app_core.ownPasswordPath
import uniffi.fotela_app_core.readDevices
import uniffi.fotela_app_core.readServer
import uniffi.fotela_app_core.readSignInAsking
import uniffi.fotela_app_core.serverPath
import uniffi.fotela_app_core.signInApproveBody
import uniffi.fotela_app_core.signInApprovePath
import uniffi.fotela_app_core.signInLookBody
import uniffi.fotela_app_core.signInLookPath

// The requests about the account this phone is logged in with, and about the server.

suspend fun LibraryClient.setOwnName(name: String) = ask({ ownNamePath() }, { ownNameBody(name) }) {}

/**
 * Sets a password. A phone that logged in with the password needs no [current] one, any other does;
 * [currentPasswordFailure] tells what a refusal says about it. Every other device and browser is
 * logged out; this phone stays.
 */
suspend fun LibraryClient.setNewPassword(new: String, current: String? = null) =
    ask({ ownPasswordPath() }, { newPasswordBody(new, current) }) {}

/** The phones and programs logged in to this account, this one among them. */
suspend fun LibraryClient.devices(): List<DeviceInfo> = read({ devicesPath() }, how = ::readDevices)

/** Logs a device out. */
suspend fun LibraryClient.removeDevice(id: String) {
    val path = core { devicePath(id) }
    asking { server.delete(path) }
}

/** For an administrator: the server's version, what it takes of its computer, and its libraries. */
suspend fun LibraryClient.serverState(): ServerState = read({ serverPath() }, how = ::readServer)

/** What the browser asks that shows the code; 404 when it no longer does. */
suspend fun LibraryClient.lookAtSignIn(code: String): SignInAsking = ask({ signInLookPath() }, { signInLookBody(code) }, ::readSignInAsking)

/** Signs the browser in that shows [number], or with none refuses it. */
suspend fun LibraryClient.answerSignIn(code: String, number: UInt?) = ask({ signInApprovePath() }, { signInApproveBody(code, number) }) {}
