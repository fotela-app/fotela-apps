import Foundation

/// Reads the server's libraries and timeline. Paths come from the core; only the request is made here.
struct LibraryClient: Sendable {
    var base: URL
    var token: String

    private struct Failure: Decodable { var error: String; var code: String? }

    /// The request for a path the core gave (it may carry a `?query`).
    func request(_ path: String) -> URLRequest {
        var request = URLRequest(url: URL(string: path, relativeTo: base)?.absoluteURL ?? base)
        request.cachePolicy = .useProtocolCachePolicy
        request.timeoutInterval = 15
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        return request
    }

    func get(_ path: String) async throws -> Data {
        var request = request(path)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        let (data, response) = try await URLSession.shared.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            let f = try? JSONDecoder().decode(Failure.self, from: data)
            throw ServerError(status: status, code: f?.code, message: f?.error ?? "no error text")
        }
        return data
    }

    private func text(_ path: String) async throws -> String {
        String(decoding: try await get(path), as: UTF8.self)
    }

    func libraries() async throws -> [LibraryInfo] {
        try readLibraries(json: try await text(librariesPath()))
    }

    func months(slug: String) async throws -> [MonthCount] {
        try readMonths(json: try await text(try monthsPath(slug: slug)))
    }

    func page(slug: String, month: String, after: String?) async throws -> TimelinePage {
        try readPage(json: try await text(try monthPath(slug: slug, month: month, after: after, limit: 200)))
    }

    func undated(slug: String, after: String?) async throws -> TimelinePage {
        try readPage(json: try await text(try undatedPath(slug: slug, after: after, limit: 200)))
    }
}
