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

    /// `POST` with a JSON body; the answer's body for a status in 200–299 (empty for 204), a
    /// `ServerError` from its status and code otherwise.
    func post(_ path: String, body: String) async throws -> Data {
        var request = request(path)
        request.httpMethod = "POST"
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(body.utf8)
        let (data, response) = try await URLSession.shared.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            let f = try? JSONDecoder().decode(Failure.self, from: data)
            throw ServerError(status: status, code: f?.code, message: f?.error ?? "no error text")
        }
        return status == 204 ? Data() : data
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

    /// Every page of a paged route, one after another, while the server says there is more.
    func allPages(_ path: (String?) throws -> String) async throws -> [TimelineItem] {
        var all: [TimelineItem] = []
        var after: String?
        while true {
            let page = try readPage(json: try await text(try path(after)))
            all += page.items
            guard page.more, let next = page.next else { return all }
            after = next
        }
    }

    func asset(_ id: String) async throws -> AssetDetail {
        try readAsset(json: try await text(assetPath(assetId: id)))
    }

    func albums(slug: String) async throws -> [Album] {
        try readAlbums(json: try await text(try albumsPath(slug: slug)))
    }

    func album(_ id: String) async throws -> Album {
        try readAlbum(json: try await text(albumPath(albumId: id)))
    }

    func albumItems(_ id: String) async throws -> [TimelineItem] {
        try await allPages { albumAssetsPath(albumId: id, after: $0, limit: 200) }
    }

    func tags(slug: String) async throws -> [TagCount] {
        try readTags(json: try await text(try tagsPath(slug: slug)))
    }

    func collection(slug: String, filter: Filter) async throws -> [TimelineItem] {
        try await allPages { try collectionPath(slug: slug, filter: filter, after: $0, limit: 200) }
    }

    func trash(slug: String, after: String?) async throws -> TrashPage {
        try readTrashPage(json: try await text(try trashPath(slug: slug, after: after, limit: 200)))
    }

    func people() async throws -> [Person] {
        try readPeople(json: try await text(peoplePath()))
    }

    /// `GET …/faces`: whether this library finds faces, how far it has got and what waits for an
    /// answer. A 404 means faces are not for this account, and nothing of them is shown.
    func facesState(slug: String) async throws -> FacesState {
        try readFacesState(json: try await text(try facesPath(slug: slug)))
    }

    /// `GET …/people`: the library's named people, the most faces first. Not `people()`, which is
    /// the accounts an album can be shown to.
    func namedPeople(slug: String) async throws -> [NamedPerson] {
        try readNamedPeople(json: try await text(try libraryPeoplePath(slug: slug))).people
    }

    /// `GET …/faces/queue`: the questions to ask next, each list 50 long at most, as the page asks.
    func faceQueue(slug: String) async throws -> FaceQueue {
        try readFaceQueue(json: try await text(try faceQueuePath(slug: slug, limit: 50)))
    }

    /// Whether the server finds photos by describing them: `GET /api/v1` lists the feature `search`.
    func canSearch() async throws -> Bool {
        try serverCanSearch(json: try await text(discoveryPath()))
    }

    /// `GET …/search/state`: whether search can be used in the library, and why not.
    func searchState(slug: String) async throws -> SearchState {
        try readSearchState(json: try await text(try searchStatePath(slug: slug)))
    }

    /// One page of the photos nearest to `words`. The words go only into the request, never a log.
    func searchPhotos(slug: String, words: String, filters: SearchFilters, after: String?) async throws -> SearchPage {
        var request = request(try photoSearchPath(slug: slug, words: words, filters: filters, after: after))
        request.cachePolicy = .reloadIgnoringLocalCacheData
        // A search waits a second for a resting helper, then for the model: longer than a page read.
        request.timeoutInterval = 60
        let (data, response) = try await URLSession.shared.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            let f = try? JSONDecoder().decode(Failure.self, from: data)
            throw ServerError(status: status, code: f?.code, message: f?.error ?? "no error text")
        }
        return try readSearchPage(json: String(decoding: data, as: UTF8.self))
    }

    /// Who the token belongs to, from `GET /api/v1/session`: the display name, and whether the
    /// account is an administrator. Nil when the server knows no account for it.
    func account() async throws -> (name: String, administrator: Bool)? {
        struct Session: Decodable {
            struct Account: Decodable { var name: String?; var login: String; var role: String? }
            var account: Account?
        }
        let s = try JSONDecoder().decode(Session.self, from: try await get("api/v1/session"))
        return s.account.map { ($0.name ?? $0.login, $0.role == "administrator") }
    }

    /// `GET /api/v1/server`, for an administrator: the server's version, uptime, resources and
    /// libraries.
    func serverState() async throws -> ServerState {
        try readServer(json: try await text(serverPath()))
    }

    /// Sends one change, already given its op id; retrying with the same id records it at most once.
    func send(_ change: Change, opId: String, slug: String) async throws -> ChangeAnswer {
        var request = request(try changePath(slug: slug, change: change))
        request.httpMethod = "POST"
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(try changeBody(opId: opId, change: change).utf8)
        let (data, response) = try await URLSession.shared.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            let f = try? JSONDecoder().decode(Failure.self, from: data)
            throw ServerError(status: status, code: f?.code, message: f?.error ?? "no error text")
        }
        return try readChangeAnswer(json: String(decoding: data, as: UTF8.self))
    }

    /// Downloads an original into a temporary file named as on the server, for sharing.
    func downloadOriginal(_ item: TimelineItem) async throws -> URL {
        let (temp, response) = try await URLSession.shared.download(for: request(originalPath(assetId: item.id, liveVideo: false)))
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            try? FileManager.default.removeItem(at: temp)
            throw ServerError(status: status, code: nil, message: "the original could not be read")
        }
        let folder = FileManager.default.temporaryDirectory.appending(path: "share-\(item.id)")
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var name = (item.name ?? "").replacingOccurrences(of: "/", with: "_")
        if name.isEmpty || name == "." || name == ".." { name = item.id }
        let target = folder.appending(path: name)
        try FileManager.default.moveItem(at: temp, to: target)
        return target
    }
}
