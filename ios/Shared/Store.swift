import Foundation
import Security

/// What the app and its upload extension share: the App Group container, the settings in it,
/// and the device token in the keychain. Both processes run this code.
enum Store {
    static let appGroup = "group.app.fotela.ios"

    static var container: URL {
        guard let url = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup) else {
            fatalError("the App Group \(appGroup) is missing from the entitlements")
        }
        return url
    }

    /// An exclusive lock on a file in the container, shared between the app and the extension.
    /// Nil when another process holds it.
    static func lock(_ name: String) -> Int32? {
        let fd = open(container.appending(path: "\(name).lock").path, O_RDWR | O_CREAT, 0o600)
        guard fd >= 0 else { return nil }
        if flock(fd, LOCK_EX | LOCK_NB) != 0 {
            close(fd)
            return nil
        }
        return fd
    }

    static func unlock(_ fd: Int32) {
        flock(fd, LOCK_UN)
        close(fd)
    }
}

/// Where backups go and from when. A file rather than shared defaults, because the extension
/// reads it in another process and must see the app's last write.
struct Settings: Codable, Equatable, Sendable {
    /// The server's base address, such as `https://photos.example:8445`.
    var server: URL
    var login: String
    var deviceID: String
    var slug: String
    var libraryName: String
    /// Photos and videos created after this are backed up. Set when background backup is first
    /// switched on.
    var cutoff: Date?
    /// Whether the photos taken before the cutoff are backed up too. Absent (a prototype's
    /// settings) is `fromNow`.
    var scope: Scope?

    enum Scope: String, Codable, Sendable {
        /// Only what is taken after the cutoff.
        case fromNow
        /// Also everything taken before it: checked with the server's `has` first (Backlog.swift).
        case everything
    }

    private static var file: URL { Store.container.appending(path: "settings.json") }

    static func load() -> Settings? {
        guard let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder.fotela.decode(Settings.self, from: data)
    }

    func save() throws {
        try JSONEncoder.fotela.encode(self).write(to: Self.file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    static func remove() {
        try? FileManager.default.removeItem(at: file)
    }
}

/// Whether the person paused backup: a file of its own beside the settings rather than a field
/// of them, because a change of settings makes the app load the library again. Only the app
/// writes it; the job loop reads it at each run, in the app and in the extension.
enum Pause {
    private static var file: URL { Store.container.appending(path: "paused") }

    static var isOn: Bool { FileManager.default.fileExists(atPath: file.path) }

    static func set(_ on: Bool) throws {
        if on {
            try Data().write(to: file, options: .completeFileProtectionUntilFirstUserAuthentication)
        } else if isOn {
            try FileManager.default.removeItem(at: file)
        }
    }
}

/// Whether the app, open on the screen, is sending photos itself: a file whose modification time
/// the app renews while its loop runs. While it is fresh the job loop makes no new jobs, so no
/// file is sent by both; one the app left behind when it was killed goes stale.
enum AppSending {
    private static var file: URL { Store.container.appending(path: "app-sending") }
    /// How long a renewal holds. The app renews on a timer, a third of this, not per file: one
    /// large export outlasts it.
    static let holds: TimeInterval = 90

    static var isOn: Bool {
        guard let at = (try? FileManager.default.attributesOfItem(atPath: file.path))?[.modificationDate] as? Date else { return false }
        return Date().timeIntervalSince(at) < holds
    }

    static func renew() {
        try? Data().write(to: file, options: .completeFileProtectionUntilFirstUserAuthentication)
    }

    static func end() {
        try? FileManager.default.removeItem(at: file)
    }
}

/// The device token, in the keychain under the App Group so the extension can read it, and
/// readable after the first unlock because the extension runs while the phone is locked.
enum Token {
    private static func query() -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "app.fotela.ios.device-token",
            kSecAttrAccessGroup as String: Store.appGroup,
        ]
    }

    static func load() -> String? {
        var q = query()
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func save(_ token: String) throws {
        remove()
        var q = query()
        q[kSecValueData as String] = Data(token.utf8)
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let status = SecItemAdd(q as CFDictionary, nil)
        guard status == errSecSuccess else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
    }

    static func remove() {
        SecItemDelete(query() as CFDictionary)
    }

    /// Throws when the keychain takes no token. Only while there is none: it is written over.
    static func check() throws {
        try save("probe")
        remove()
    }
}

extension JSONEncoder {
    static var fotela: JSONEncoder {
        let e = JSONEncoder()
        e.dateEncodingStrategy = .iso8601
        e.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return e
    }
}

extension JSONDecoder {
    static var fotela: JSONDecoder {
        let d = JSONDecoder()
        d.dateDecodingStrategy = .iso8601
        return d
    }
}
