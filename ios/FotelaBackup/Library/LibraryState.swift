import Observation
import SwiftUI

/// What every screen that reads the library shares: the libraries this account sees, the one being
/// viewed, how to ask the server, the thumbnails, and a counter that goes up after every change so
/// that what is on screen loads again (this version keeps no copy of the library).
///
/// The library viewed is a choice of its own, kept on the phone. Backup always goes to the library
/// chosen at login (`Settings.slug`), whatever is viewed.
@MainActor
@Observable
final class LibraryState {
    private(set) var libraries: [LibraryInfo] = []
    private(set) var client: LibraryClient?
    private(set) var thumbnails: Thumbnails?
    /// The account's display name, from the session; nil until known.
    private(set) var accountName: String?
    /// Whether the account is an administrator, from the session; false until known.
    private(set) var administrator = false
    /// Whether a sign-in service signs this account in: the server then has no password of theirs.
    private(set) var outside = false
    private(set) var problem: String?
    private(set) var loadedOnce = false
    /// Goes up after every change made from this phone, and on pull to refresh.
    private(set) var generation = 0
    /// The answers about faces on their way to the server, one queue for every screen that asks
    /// about them (the review and the viewer). What it records, the screens read again.
    let outbox: FaceOutbox
    /// For a state made by `viewing(_:)`: the library it always views, and the state it was made
    /// from, which hears of every change made through it.
    private var pinned: String?
    private weak var parent: LibraryState?

    @ObservationIgnored @AppStorage("photos.slug") private var chosen = ""
    private var chosenNow = ""
    @ObservationIgnored @AppStorage("photos.onPhone") private var onPhoneKept = true
    /// Whether the Photos tab shows the phone's own photos rather than a library on the server.
    /// The phone's, until the Photos tab's menu picks a library; always the phone's while no server
    /// is set up.
    private(set) var onPhone = true

    /// The library viewed: the one chosen, else the backup library, else the first.
    var slug: String? {
        if let pinned { return libraries.contains(where: { $0.slug == pinned }) ? pinned : nil }
        if libraries.contains(where: { $0.slug == chosenNow }) { return chosenNow }
        if let backup = backupSlug, libraries.contains(where: { $0.slug == backup }) { return backup }
        return libraries.first?.slug
    }

    var current: LibraryInfo? { libraries.first { $0.slug == slug } }

    /// Whether this account may change the library viewed (favourites, tags, albums, trash).
    var canWrite: Bool { ["writer", "owner"].contains(current?.level ?? "") }

    private var backupSlug: String?

    init() {
        outbox = FaceOutbox()
        chosenNow = chosen
        onPhone = onPhoneKept
        outbox.onDrained = { [weak self] in self?.changed() }
    }

    private init(pinned slug: String, parent: LibraryState) {
        outbox = parent.outbox
        pinned = slug
        self.parent = parent
        libraries = parent.libraries
        client = parent.client
        thumbnails = parent.thumbnails
        accountName = parent.accountName
        administrator = parent.administrator
        outside = parent.outside
        loadedOnce = parent.loadedOnce
        generation = parent.generation
    }

    /// The same account, viewing `slug` whatever library is viewed here: for the phone's photos,
    /// whose copies are in the library sync sends to. Changes made through it reach every screen.
    func viewing(_ slug: String) -> LibraryState {
        slug == self.slug && pinned == nil ? self : LibraryState(pinned: slug, parent: self)
    }

    /// Reads the libraries and the account again for these settings (nil after logging out).
    func load(settings: Settings?) async {
        guard let settings, let token = Token.load() else {
            libraries = []
            client = nil
            thumbnails = nil
            accountName = nil
            administrator = false
            outside = false
            loadedOnce = false
            problem = nil
            // Logged out: the answers waiting are nobody's to send, and the library chosen to
            // view was that account's; the next one starts on its own backup library.
            outbox.clear()
            chosen = ""
            chosenNow = ""
            return
        }
        backupSlug = settings.slug
        let client = LibraryClient(base: settings.server, token: token)
        if self.client?.token != token || self.client?.base != settings.server {
            self.client = client
            thumbnails = Thumbnails(client: client)
        }
        do {
            let found = try await client.libraries().filter { ["reader", "writer", "owner"].contains($0.level) }
            let account = try? await client.account()
            // A newer load (other settings, logout) has taken over: do not overwrite it.
            if Task.isCancelled { return }
            libraries = found
            accountName = account?.name
            administrator = account?.administrator ?? false
            outside = account?.outside ?? false
            problem = nil
        } catch {
            if Task.isCancelled || error is CancellationError { return }
            problem = Self.message(error)
        }
        loadedOnce = true
        generation += 1
    }

    func choose(_ slug: String) {
        chosen = slug
        chosenNow = slug
        generation += 1
    }

    /// Whether the Photos tab shows the phone's own photos (true) or the library viewed.
    func showOnPhone(_ on: Bool) {
        onPhone = on
        onPhoneKept = on
    }

    /// Something changed on the server: screens read again.
    func changed() {
        generation += 1
        parent?.changed()
    }

    /// Reads the libraries (their counts change after a change) and the account (its name) again,
    /// and bumps the counter.
    func refresh() async {
        if let client, let found = try? await client.libraries(), self.client?.token == client.token {
            libraries = found.filter { ["reader", "writer", "owner"].contains($0.level) }
        }
        if let client, let account = try? await client.account(), self.client?.token == client.token {
            accountName = account.name
            administrator = account.administrator
            outside = account.outside
        }
        generation += 1
        if let parent { await parent.refresh() }
    }

    static func message(_ error: Error) -> String {
        if let e = error as? ServerError, e.status == 401 { return "The server asks to log in again. Open your account at the top of Photos." }
        return error.localizedDescription
    }
}
