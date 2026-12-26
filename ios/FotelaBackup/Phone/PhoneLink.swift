import Foundation
import Photos

/// Finds the server's copy of a phone photo that sync found already there, before the server
/// named the asset in `has`: the file is hashed on the phone, without downloading it from iCloud,
/// and `has` says which asset holds it. The answer is kept in the event log, so it is asked once.
enum PhoneLink {
    enum Outcome {
        /// The server's asset that holds the file.
        case found(String)
        /// The server answered that it has no file with this content.
        case absent
        /// Not asked or not answered: sync not set up, the file not on the phone, or the server
        /// not reached.
        case unknown
    }

    static func lookUp(_ photo: PhoneItem) async -> Outcome {
        guard let settings = Settings.load(), let token = Token.load(),
              let resource = Upload.resources(of: photo.asset).first,
              let hash = try? await Originals.hash(resource), !Task.isCancelled,
              let answer = try? await Server(base: settings.server, token: token).has(slug: settings.slug, hashes: [hash])
        else { return .unknown }
        guard let id = answer.found[hash] else { return .absent }
        // In the log of the account that asked, also if the person logged in elsewhere meanwhile.
        EventLog.of(settings).append(Event(t: Date(), who: "app", kind: .present, asset: resource.assetLocalIdentifier,
                              resource: String(resource.type.rawValue), name: resource.originalFilename,
                              assetId: id, detail: "the server has it (looked up when opened)"))
        return .found(id)
    }
}
