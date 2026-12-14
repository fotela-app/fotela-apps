import Foundation
import Photos

/// Finds the server's copy of a phone photo that sync found already there, before the server
/// named the asset in `has`: the file is hashed on the phone, without downloading it from iCloud,
/// and `has` says which asset holds it. The answer is kept in the event log, so it is asked once.
enum PhoneLink {
    static func lookUp(_ photo: PhoneItem) async -> String? {
        guard let settings = Settings.load(), let token = Token.load(),
              let resource = Upload.resources(of: photo.asset).first,
              let hash = try? await Originals.hash(resource), !Task.isCancelled,
              let answer = try? await Server(base: settings.server, token: token).has(slug: settings.slug, hashes: [hash]),
              let id = answer.found[hash] else { return nil }
        EventLog.append(Event(t: Date(), who: "app", kind: .present, asset: resource.assetLocalIdentifier,
                              resource: String(resource.type.rawValue), name: resource.originalFilename,
                              assetId: id, detail: "the server has it (looked up when opened)"))
        return id
    }
}
