import UIKit

/// Loads thumbnails with the bearer token. Only the HTTP cache keeps them on disk.
@MainActor
final class Thumbnails {
    private let client: LibraryClient
    private let session: URLSession
    private let memory = NSCache<NSString, UIImage>()

    init(client: LibraryClient) {
        self.client = client
        // A review goes through thousands of face crops: keep the recent ones, not all of them.
        memory.countLimit = 500
        memory.totalCostLimit = 64 << 20
        let configuration = URLSessionConfiguration.default
        configuration.urlCache = URLCache(memoryCapacity: 64 << 20, diskCapacity: 512 << 20)
        configuration.requestCachePolicy = .useProtocolCachePolicy
        session = URLSession(configuration: configuration)
    }

    /// nil when no thumbnail can be made of the item, and on any error.
    /// `trash`: the asset is in the trash, so the address says so (`?trash=1`).
    func image(for item: TimelineItem, edge: UInt32, trash: Bool = false) async -> UIImage? {
        guard item.thumb, let path = try? (trash ? trashThumbnailPath(assetId: item.id, edge: edge, version: item.version)
                                                 : thumbnailPath(assetId: item.id, edge: edge, version: item.version)) else { return nil }
        return await load(path, key: Self.key(item, edge: edge, trash: trash))
    }

    /// The item's thumbnail if it is in memory now, without asking the server.
    func cached(for item: TimelineItem, edge: UInt32, trash: Bool = false) -> UIImage? {
        item.thumb ? memory.object(forKey: Self.key(item, edge: edge, trash: trash)) : nil
    }

    /// A square crop of one face, asked for at twice the size it is shown at, as the page asks it.
    /// nil on any error, so a face that cannot be cut keeps its placeholder.
    func face(_ face: Face, size: CGFloat) async -> UIImage? {
        let path = faceCropPath(asset: face.asset, faceBox: face.faceBox, size: UInt32(max(1, size * 2)))
        return await load(path, key: path as NSString)
    }

    private static func key(_ item: TimelineItem, edge: UInt32, trash: Bool) -> NSString {
        "\(item.id)/\(item.version)/\(edge)\(trash ? "/trash" : "")" as NSString
    }

    private func load(_ path: String, key: NSString) async -> UIImage? {
        if let hit = memory.object(forKey: key) { return hit }
        guard let (data, response) = try? await session.data(for: client.request(path)),
              let status = (response as? HTTPURLResponse)?.statusCode, (200..<300).contains(status),
              let image = await Self.decode(data) else { return nil }
        memory.setObject(image, forKey: key, cost: image.cgImage.map { $0.bytesPerRow * $0.height } ?? data.count)
        return image
    }

    /// Read and decoded off the main thread. A picture left to be decoded when first drawn is
    /// decoded on it, a frame's worth of time for every few thumbnails that scroll into view.
    private nonisolated static func decode(_ data: Data) async -> UIImage? {
        await UIImage(data: data)?.byPreparingForDisplay()
    }
}
