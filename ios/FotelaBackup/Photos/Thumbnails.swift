import UIKit

/// Loads thumbnails with the bearer token. Only the HTTP cache keeps them on disk.
@MainActor
final class Thumbnails {
    private let client: LibraryClient
    private let session: URLSession
    private let memory = NSCache<NSString, UIImage>()

    init(client: LibraryClient) {
        self.client = client
        let configuration = URLSessionConfiguration.default
        configuration.urlCache = URLCache(memoryCapacity: 64 << 20, diskCapacity: 512 << 20)
        configuration.requestCachePolicy = .useProtocolCachePolicy
        session = URLSession(configuration: configuration)
    }

    /// nil when no thumbnail can be made of the item, and on any error.
    func image(for item: TimelineItem, edge: UInt32) async -> UIImage? {
        guard item.thumb, let path = try? thumbnailPath(assetId: item.id, edge: edge, version: item.version) else { return nil }
        let key = path as NSString
        if let hit = memory.object(forKey: key) { return hit }
        guard let (data, response) = try? await session.data(for: client.request(path)),
              let status = (response as? HTTPURLResponse)?.statusCode, (200..<300).contains(status),
              let image = UIImage(data: data) else { return nil }
        memory.setObject(image, forKey: key)
        return image
    }
}
