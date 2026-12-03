import Foundation
import Photos

/// Which photos are still to be handed to the system, found the way Apple recommends: once by a
/// query for what was taken after the cutoff, then only from PhotoKit's persistent change
/// history since a stored token. A scan of the library at every run can outlast the run's time
/// budget before a single job is made.
///
/// The list and the token are saved together, before any job is made from the list, so a run
/// that is cut short loses nothing.
struct Discovery: Codable {
    /// `PHAsset.localIdentifier`s, oldest found first.
    var pending: [String] = []
    /// The archived `PHPersistentChangeToken` the list is current to.
    var token: Data?
    /// With backup scope "everything": the photos taken up to the cutoff that the app has not yet
    /// checked against the server's `has`, newest first. A photo moves to `pending` once checked
    /// (or at once, when its original is not on the phone). Only the app works through it.
    var backlog: [String] = []
    /// Whether the photos up to the cutoff were listed into `backlog` (once).
    var backlogListed = false

    init() {}

    init(from decoder: Decoder) throws {
        // A list the prototype saved has neither backlog field.
        let c = try decoder.container(keyedBy: CodingKeys.self)
        pending = try c.decodeIfPresent([String].self, forKey: .pending) ?? []
        token = try c.decodeIfPresent(Data.self, forKey: .token)
        backlog = try c.decodeIfPresent([String].self, forKey: .backlog) ?? []
        backlogListed = try c.decodeIfPresent(Bool.self, forKey: .backlogListed) ?? false
    }

    private static var file: URL { Store.container.appending(path: "discovery.json") }

    static func load() -> Discovery {
        (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode(Discovery.self, from: $0) } ?? Discovery()
    }

    func save() throws {
        try JSONEncoder().encode(self).write(to: Self.file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    static func remove() {
        try? FileManager.default.removeItem(at: file)
    }

    /// Lists every photo taken up to the cutoff into `backlog`, newest first; once.
    mutating func listBacklog(cutoff: Date) {
        guard !backlogListed else { return }
        let options = PHFetchOptions()
        options.predicate = NSPredicate(format: "creationDate <= %@", cutoff as NSDate)
        options.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
        var seen = Set(pending)
        var found: [String] = []
        PHAsset.fetchAssets(with: options).enumerateObjects { asset, _, _ in
            if seen.insert(asset.localIdentifier).inserted { found.append(asset.localIdentifier) }
        }
        backlog = found
        backlogListed = true
    }

    /// Moves checked photos from `backlog` to the end of `pending`, for the job loop.
    mutating func handOver(_ ids: [String]) {
        let moving = Set(ids)
        backlog.removeAll { moving.contains($0) }
        var seen = Set(pending)
        for id in ids where seen.insert(id).inserted { pending.append(id) }
    }

    /// Brings the list up to date with the library. Returns a note for the log when it had to
    /// start again from the cutoff.
    mutating func update(cutoff: Date, library: PHPhotoLibrary = .shared()) -> String? {
        if let data = token,
           let since = try? NSKeyedUnarchiver.unarchivedObject(ofClass: PHPersistentChangeToken.self, from: data) {
            do {
                var seen = Set(pending)
                var gone = Set<String>()
                for change in try library.fetchPersistentChanges(since: since) {
                    let details = try change.changeDetails(for: .asset)
                    for id in details.insertedLocalIdentifiers where !seen.contains(id) {
                        pending.append(id)
                        seen.insert(id)
                    }
                    gone.formUnion(details.deletedLocalIdentifiers)
                    token = try NSKeyedArchiver.archivedData(withRootObject: change.changeToken, requiringSecureCoding: true)
                }
                pending.removeAll { gone.contains($0) }
                backlog.removeAll { gone.contains($0) }
                return nil
            } catch {
                // An expired token, or history without details: start again from the cutoff.
                // Nothing is lost; what is already on the server is skipped by the ledger.
                bootstrap(cutoff: cutoff, library: library)
                return "change history unusable (\(error.localizedDescription)); listed again from the cutoff"
            }
        }
        bootstrap(cutoff: cutoff, library: library)
        return "listed from the cutoff"
    }

    private mutating func bootstrap(cutoff: Date, library: PHPhotoLibrary) {
        // The token first: what arrives while the query runs comes in with the next update.
        token = try? NSKeyedArchiver.archivedData(withRootObject: library.currentChangeToken, requiringSecureCoding: true)
        let options = PHFetchOptions()
        options.predicate = NSPredicate(format: "creationDate > %@", cutoff as NSDate)
        options.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: true)]
        var ids: [String] = []
        PHAsset.fetchAssets(with: options).enumerateObjects { asset, _, _ in ids.append(asset.localIdentifier) }
        var seen = Set<String>()
        pending = (pending + ids).filter { seen.insert($0).inserted }
    }
}
