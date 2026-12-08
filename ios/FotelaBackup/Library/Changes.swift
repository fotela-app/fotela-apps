import Foundation
import Security

/// Sends the changes a person makes to the library viewed. A long list goes in parts of at most
/// 1,000; each part gets its own op id, kept across a retry, so a part the server already recorded
/// is not recorded twice.
@MainActor
enum Changes {
    /// Sends `change` to the library viewed and, when it went through, tells every screen to read
    /// again. Returns the asset ids the server left out (not in the library any more). Throws the
    /// first error; parts sent before it stay recorded.
    @discardableResult
    static func apply(_ change: Change, state: LibraryState) async throws -> [String] {
        guard let client = state.client, let slug = state.slug else {
            throw ServerError(status: 0, code: nil, message: "Not logged in")
        }
        var leftOut: [String] = []
        defer { Task { await state.refresh() } }
        for part in splitChange(change: change) {
            let opId = try newOpId(nowMs: UInt64(Date().timeIntervalSince1970 * 1000), random: randomBytes(10))
            let answer: ChangeAnswer
            do {
                answer = try await client.send(part, opId: opId, slug: slug)
            } catch let error as URLError {
                // The answer may have been lost on the way back: the same op id again is safe.
                _ = error
                answer = try await client.send(part, opId: opId, slug: slug)
            }
            leftOut += answer.leftOut
        }
        return leftOut
    }

    /// A new ULID: an op id, and also an album id or a person's id, which the server's rules allow
    /// and the page makes the same way (its `opId()`).
    static func newId() throws -> String {
        try newOpId(nowMs: UInt64(Date().timeIntervalSince1970 * 1000), random: randomBytes(10))
    }

    /// A new album id: ULID text, which the server's album-id rule allows.
    static func newAlbumId() throws -> String { try newId() }

    private static func randomBytes(_ n: Int) -> Data {
        var bytes = [UInt8](repeating: 0, count: n)
        if SecRandomCopyBytes(kSecRandomDefault, n, &bytes) != errSecSuccess {
            var g = SystemRandomNumberGenerator()
            bytes = (0..<n).map { _ in UInt8.random(in: 0...255, using: &g) }
        }
        return Data(bytes)
    }
}
