import Foundation

/// The routes of the app contract the app itself calls (the uploads are made by the system).
/// Decisions are made by the status and the error's `code`, never by its text.
struct ServerError: Error, LocalizedError {
    var status: Int
    var code: String?
    var message: String
    /// `Retry-After` in seconds, where the server sent one.
    var retryAfter: Int64?
    /// On a refused login, the sign-in service of the server, where there is one. Who it signs in
    /// has no password here, and the server's answer to theirs is the same as to a wrong one.
    var service: String? = nil

    /// The server wants who a sign-in service signs in to sign in there again, which only its page can.
    var signInAgain: Bool { status == 403 && code == "sign_in_again" }

    /// The words of a wait: "Too many attempts. Try again in 2 minutes."
    static func wait(_ seconds: Int64?) -> String {
        guard let seconds, seconds > 0 else { return "Too many attempts. Wait a moment and try again." }
        let time = Duration.seconds(seconds).formatted(.units(allowed: [.hours, .minutes, .seconds], width: .wide, maximumUnitCount: 1,
                                                              fractionalPart: .hide(rounded: .up)))
        return "Too many attempts. Try again in \(time)."
    }

    /// The server no longer takes this phone's token: the person must log in again. fotela names
    /// a code with every 401, so a 401 without one is not fotela's and says nothing of the token.
    var needsLogin: Bool { status == 401 && codeNeedsLogin(code: code) }

    /// A 401 from something between the phone and the server, such as a proxy asking for its
    /// own password.
    var notFotelas401: Bool { status == 401 && code == nil }

    var errorDescription: String? {
        switch (status, code) {
        // The app's own refusal: no server answered.
        case (0, _): message.prefix(1).uppercased() + message.dropFirst()
        case (401, "wrong_login"):
            "The login name or the password is wrong." + (service.map { " If you sign in with \($0), scan a code instead." } ?? "")
        case (401, nil): "Something between this phone and the server refused the request (401). The server itself did not answer."
        case (401, _): "The server asks to log in again."
        case (403, "wrong_host"): "The server is not set up to be reached by this address (its --origin)."
        case (403, "sign_in_again"): "Do this on fotela's web page. You sign in again there first."
        case (409, "no_account"): "The server has no account yet. Set one up on the server first."
        case (409, "too_many_devices"): "This account already has 50 devices. Remove one on the server's page."
        case (429, _): Self.wait(retryAfter)
        default: "The server answered \(status)\(code.map { " (\($0))" } ?? ""): \(message)"
        }
    }
}

extension ServerError {
    /// What an answer of 400 or more says. One that is not fotela's, such as a proxy's page, has only
    /// its status.
    init(_ response: URLResponse, body: Data) {
        let http = response as? HTTPURLResponse
        let answer = readErrorAnswer(body: String(decoding: body, as: UTF8.self))
        self.init(status: http?.statusCode ?? 0, code: answer.code, message: answer.error ?? "no error text",
                  retryAfter: http?.value(forHTTPHeaderField: "Retry-After").flatMap(Int64.init))
    }

    /// What it says of the account's own password, on a request that carries it or should have.
    var aboutCurrentPassword: CurrentPasswordFailure {
        currentPasswordFailure(status: UInt16(clamping: status), code: code, retryAfter: retryAfter)
    }
}

struct Library: Decodable, Sendable, Identifiable, Hashable {
    var library_id: String
    var slug: String
    var name: String
    var level: String
    var uploads: Bool
    var id: String { library_id }
    var takesUploads: Bool { uploads && level != "reader" }
}

extension DeviceInfo: Identifiable {
    public var id: String { deviceId }
}

struct Server: Sendable {
    var base: URL
    var token: String?

    private struct Discovery: Decodable { var versions: [Int]; var features: [String] }
    private struct Libraries: Decodable { var libraries: [Library] }
    private struct Session: Decodable { struct Account: Decodable { var login: String }; var account: Account? }

    /// `GET /api/v1`: the server must speak version 1 and take uploads.
    func discover() async throws {
        let d: Discovery = try await send("GET", "api/v1")
        guard d.versions.contains(1), d.features.contains("uploads") else {
            throw ServerError(status: 0, code: nil, message: "this server does not speak version 1 with uploads; update one of the two")
        }
    }

    func logIn(login: String, password: String, deviceName: String) async throws -> DeviceLogin {
        do {
            return try await logIn(body: deviceLoginBody(login: login, password: password, deviceName: deviceName))
        } catch var error as ServerError where error.code == "wrong_login" {
            // Without an answer nothing is said of a service: the login was refused either way.
            error.service = try? await signInService()
            throw error
        }
    }

    private func signInService() async throws -> String? {
        try readSignInService(json: String(decoding: try await raw("GET", sessionPath()), as: UTF8.self))
    }

    /// With the code of a link of "Add a phone", which works once.
    func logIn(code: String, deviceName: String) async throws -> DeviceLogin {
        try await logIn(body: deviceCodeBody(code: code, deviceName: deviceName))
    }

    private func logIn(body: String) async throws -> DeviceLogin {
        try readDeviceLogin(json: String(decoding: try await raw("POST", devicesPath(), body: Data(body.utf8)), as: UTF8.self))
    }

    /// Whether the server knows this phone's token. Throws when the server does not answer.
    func session() async throws -> Bool {
        let s: Session = try await send("GET", "api/v1/session")
        return s.account != nil
    }

    func libraries() async throws -> [Library] {
        let l: Libraries = try await send("GET", "api/v1/libraries")
        return l.libraries
    }

    /// `POST /api/v1/libraries/{slug}/has`: which of these content hashes (at most 1000) the
    /// library lacks, has purged for good, or holds in the trash. Request and answer are the core's.
    func has(slug: String, hashes: [String]) async throws -> HasAnswer {
        let body = Data(try hasRequestBody(hashes: hashes).utf8)
        let data = try await raw("POST", try hasPath(slug: slug), body: body)
        return try readHasAnswer(json: String(decoding: data, as: UTF8.self))
    }

    /// `GET /api/v1/devices`: this account's own devices, in the order the server gives them.
    func devices() async throws -> [DeviceInfo] {
        try readDevices(json: String(decoding: try await raw("GET", devicesPath()), as: UTF8.self))
    }

    /// `DELETE /api/v1/devices/{id}`: takes a device's token away, so it must log in again. The
    /// body is empty but carries `Content-Type: application/json`, which `raw` sets for a body.
    func revoke(deviceID: String) async throws {
        let _: Empty = try await send("DELETE", "api/v1/devices/\(deviceID)", body: Data())
    }

    /// A device deleting itself with its own token is how an app logs out.
    func logOut(deviceID: String) async throws {
        try await revoke(deviceID: deviceID)
    }

    private struct Empty: Decodable {}

    private func send<T: Decodable>(_ method: String, _ path: String, body: Data? = nil) async throws -> T {
        let data = try await raw(method, path, body: body)
        if data.isEmpty, let empty = Empty() as? T { return empty }
        return try JSONDecoder().decode(T.self, from: data)
    }

    /// The answer's body for a status in 200–299; a `ServerError` from its status and code otherwise.
    private func raw(_ method: String, _ path: String, body: Data? = nil) async throws -> Data {
        var request = URLRequest(url: base.appending(path: path))
        request.httpMethod = method
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.timeoutInterval = 15
        if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = body
        }
        let (data, response) = try await URLSession.shared.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else { throw ServerError(response, body: data) }
        return status == 204 ? Data() : data
    }
}
