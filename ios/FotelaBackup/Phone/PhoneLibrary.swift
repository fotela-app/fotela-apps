import AVFoundation
import Observation
import os
import Photos
import UIKit

/// One photo or video in the phone's own library, as the Photos tab draws it. Read from PhotoKit,
/// never from the server: it is there whether sync is set up or not.
struct PhoneItem: Identifiable, Hashable, @unchecked Sendable {
    /// Read only, so safe to pass between threads.
    let asset: PHAsset
    /// "YYYY-MM-DD" in the phone's time zone; nil for an item with no date.
    let day: String?
    let aspect: Double?
    let durationMs: UInt64?
    let favorite: Bool
    let live: Bool

    var id: String { asset.localIdentifier }
    /// The event log's key of the file sync sends first, as `Upload.resources` picks it: the photo,
    /// or the video.
    var syncKey: String {
        let type: PHAssetResourceType = asset.mediaType == .video ? .video : .photo
        return resourceKey(asset: id, resource: String(type.rawValue))
    }
    var month: String { day.map { String($0.prefix(7)) } ?? PhoneLibrary.undatedKey }

    static func == (a: PhoneItem, b: PhoneItem) -> Bool { a.id == b.id }
    func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

/// Which of the phone's photos are marked as not on the server yet: those sync is meant to send
/// (all of them with "everything", those taken after the cutoff with "from now on") whose file the
/// event log does not know to be there.
struct SyncMarks: Equatable {
    let onServer: Set<String>
    /// Nil with "everything".
    let cutoff: Date?

    /// Nil while sync is not set up, or its scope not chosen: then nothing is marked.
    init?(settings: Settings?, onServer: Set<String>) {
        guard let settings, let chosen = settings.cutoff else { return nil }
        self.onServer = onServer
        cutoff = settings.scope == .everything ? nil : chosen
    }

    func unsynced(_ item: PhoneItem) -> Bool {
        if let cutoff, (item.asset.creationDate ?? .distantPast) <= cutoff { return false }
        return !onServer.contains(item.syncKey)
    }
}

/// One day as the list draws it: its heading and its justified rows.
struct PhoneDay: Identifiable {
    let id: String
    let month: String
    let title: String
    let items: [PhoneItem]
    let rows: [Row]
}

struct PhoneMonth: Identifiable {
    /// "YYYY-MM", or `PhoneLibrary.undatedKey`.
    let id: String
    let days: [PhoneDay]
}

/// The phone's photos and videos, newest first, by day: read off the main thread, laid out for the
/// width of the screen, and read again when the library on the phone changes.
@MainActor
@Observable
final class PhoneLibrary {
    private(set) var items: [PhoneItem] = []
    private(set) var months: [PhoneMonth] = []
    /// Whether the library has been read at least once.
    private(set) var loaded = false
    /// Bumped whenever `months` is made again.
    private(set) var revision = 0
    @ObservationIgnored private var width: CGFloat = 0
    @ObservationIgnored private var generation = 0
    @ObservationIgnored private var observer: ChangeObserver?
    nonisolated static let undatedKey = "undated"
    private static let logger = Logger(subsystem: "app.fotela.ios", category: "phone")

    /// Reads the library and follows its changes. Only once access is given: a read before that
    /// would make iOS ask on its own, at a moment the person did not choose.
    func start() {
        let access = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        guard access == .authorized || access == .limited else { return }
        if observer == nil {
            let observer = ChangeObserver { [weak self] in Task { @MainActor in self?.reload() } }
            PHPhotoLibrary.shared().register(observer)
            self.observer = observer
        }
        reload()
    }

    func setWidth(_ new: CGFloat) {
        guard new != width else { return }
        width = new
        relayout()
    }

    func reload() {
        generation += 1
        let mine = generation
        let width = width
        Task {
            let (items, months, read, laid) = await Task.detached(priority: .userInitiated) {
                let start = ContinuousClock.now
                let items = Self.read()
                let read = ContinuousClock.now
                let months = width > 0 ? Self.layout(items, width: width) : []
                return (items, months, read - start, ContinuousClock.now - read)
            }.value
            Self.logger.notice("phone library: \(items.count, privacy: .public) items, read in \(read, privacy: .public), laid out in \(laid, privacy: .public)")
            guard mine == generation else { return }
            self.items = items
            self.months = width == self.width ? months : []
            loaded = true
            if width != self.width { relayout() } else { revision += 1 }
        }
    }

    private func relayout() {
        guard width > 0, loaded else { return }
        generation += 1
        let mine = generation
        let (items, width) = (items, width)
        Task {
            let start = ContinuousClock.now
            let months = await Task.detached(priority: .userInitiated) { Self.layout(items, width: width) }.value
            Self.logger.notice("phone library: \(items.count, privacy: .public) items laid out in \(ContinuousClock.now - start, privacy: .public)")
            guard mine == generation else { return }
            self.months = months
            revision += 1
        }
    }

    func day(_ id: String) -> PhoneDay? {
        let month = id.split(separator: "/", maxSplits: 1).first.map(String.init) ?? id
        return months.first { $0.id == month }?.days.first { $0.id == id }
    }

    /// Every photo and video the phone shows in its own library, hidden ones left out.
    private nonisolated static func read() -> [PhoneItem] {
        let options = PHFetchOptions()
        options.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
        let result = PHAsset.fetchAssets(with: options)
        let calendar = Calendar.current
        var out: [PhoneItem] = []
        out.reserveCapacity(result.count)
        result.enumerateObjects { asset, _, _ in
            let day = asset.creationDate.map { date -> String in
                let c = calendar.dateComponents([.year, .month, .day], from: date)
                return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
            }
            let aspect = asset.pixelWidth > 0 && asset.pixelHeight > 0 ? Double(asset.pixelWidth) / Double(asset.pixelHeight) : nil
            out.append(PhoneItem(
                asset: asset, day: day, aspect: aspect,
                durationMs: asset.mediaType == .video ? UInt64(max(0, asset.duration) * 1000) : nil,
                favorite: asset.isFavorite, live: asset.mediaSubtypes.contains(.photoLive)))
        }
        return out
    }

    /// Consecutive items of one day as that day, its rows justified; months in the order met. The
    /// first day of a month keeps the month's id, where the scrubber lands.
    private nonisolated static func layout(_ items: [PhoneItem], width: CGFloat) -> [PhoneMonth] {
        let rowHeight = rowHeightFor(width: Double(width))
        var months: [PhoneMonth] = []
        var days: [PhoneDay] = []
        var start = 0
        func closeMonth() {
            if let first = days.first { months.append(PhoneMonth(id: first.month, days: days)) }
            days = []
        }
        while start < items.count {
            let day = items[start].day
            var end = start + 1
            while end < items.count, items[end].day == day { end += 1 }
            let group = Array(items[start..<end])
            let month = items[start].month
            if days.first.map({ $0.month != month }) ?? false { closeMonth() }
            // Sorted by date, a month's days come together, and the undated ones together at the end.
            let id = days.isEmpty ? month : "\(month)/\(days.count)"
            days.append(makeDay(id: id, month: month, day: day, items: group, width: width, rowHeight: rowHeight))
            start = end
        }
        closeMonth()
        return months
    }

    private nonisolated static func makeDay(id: String, month: String, day: String?, items: [PhoneItem],
                                            width: CGFloat, rowHeight: Double) -> PhoneDay {
        PhoneDay(id: id, month: month, title: day.map { Dates.dayTitle($0) } ?? "No date", items: items,
                 rows: justify(aspects: items.map(\.aspect), width: Double(width), rowHeight: rowHeight,
                               gap: Double(PictureRows.gap)))
    }
}

/// Tells the library a change happened, a moment after the last of a burst: an import of many
/// photos sends one change for each.
private final class ChangeObserver: NSObject, PHPhotoLibraryChangeObserver, @unchecked Sendable {
    private let changed: @Sendable () -> Void
    private let lock = NSLock()
    private var pending: DispatchWorkItem?

    init(_ changed: @escaping @Sendable () -> Void) { self.changed = changed }

    func photoLibraryDidChange(_ changeInstance: PHChange) {
        lock.lock()
        defer { lock.unlock() }
        pending?.cancel()
        let work = DispatchWorkItem(block: changed)
        pending = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5, execute: work)
    }
}

/// Pictures of the phone's photos, from PhotoKit, kept in memory for a while.
@MainActor
final class PhoneImages {
    static let shared = PhoneImages()
    private let manager = PHCachingImageManager()
    private let memory = NSCache<NSString, UIImage>()

    private init() {
        memory.countLimit = 600
        memory.totalCostLimit = 96 << 20
    }

    private static func key(_ asset: PHAsset) -> NSString {
        "\(asset.localIdentifier)/\(asset.modificationDate?.timeIntervalSince1970 ?? 0)" as NSString
    }

    func cached(_ asset: PHAsset) -> UIImage? { memory.object(forKey: Self.key(asset)) }

    /// A thumbnail for the grid, decoded off the main thread.
    func thumbnail(_ asset: PHAsset) async -> UIImage? {
        let key = Self.key(asset)
        if let hit = memory.object(forKey: key) { return hit }
        guard let image = await request(asset, size: CGSize(width: 360, height: 360), mode: .aspectFill, fast: true),
              let ready = await image.byPreparingForDisplay() else { return nil }
        memory.setObject(ready, forKey: key, cost: ready.cgImage.map { $0.bytesPerRow * $0.height } ?? 0)
        return ready
    }

    /// The picture at about the size of the screen, from iCloud if the phone keeps only a small copy.
    func large(_ asset: PHAsset, size: CGSize) async -> UIImage? {
        guard let image = await request(asset, size: size, mode: .aspectFit, fast: false) else { return nil }
        return await image.byPreparingForDisplay() ?? image
    }

    private func request(_ asset: PHAsset, size: CGSize, mode: PHImageContentMode, fast: Bool) async -> UIImage? {
        let options = PHImageRequestOptions()
        // One answer only, so the continuation is resumed once.
        options.deliveryMode = .highQualityFormat
        options.resizeMode = fast ? .fast : .exact
        options.isNetworkAccessAllowed = true
        return await withCheckedContinuation { continuation in
            manager.requestImage(for: asset, targetSize: size, contentMode: mode, options: options) { image, _ in
                continuation.resume(returning: image)
            }
        }
    }

    /// A Live Photo with its video, from iCloud when the phone does not hold it.
    func livePhoto(_ asset: PHAsset, size: CGSize) async -> PHLivePhoto? {
        let options = PHLivePhotoRequestOptions()
        // One answer only, so the continuation is resumed once.
        options.deliveryMode = .highQualityFormat
        options.isNetworkAccessAllowed = true
        return await withCheckedContinuation { continuation in
            manager.requestLivePhoto(for: asset, targetSize: size, contentMode: .aspectFit, options: options) { photo, _ in
                continuation.resume(returning: photo)
            }
        }
    }

    /// A player for a video, streamed from iCloud when the phone does not hold it.
    func playerItem(_ asset: PHAsset) async -> AVPlayerItem? {
        let options = PHVideoRequestOptions()
        options.isNetworkAccessAllowed = true
        options.deliveryMode = .automatic
        return await withCheckedContinuation { continuation in
            manager.requestPlayerItem(forVideo: asset, options: options) { item, _ in
                continuation.resume(returning: item)
            }
        }
    }

    /// The file as the phone shows it (the edited version when there is one), written to a
    /// temporary folder under its own name, for the share sheet.
    nonisolated static func exportFile(_ asset: PHAsset) async throws -> URL {
        let resources = PHAssetResource.assetResources(for: asset)
        let preferred: [PHAssetResourceType] = asset.mediaType == .video
            ? [.fullSizeVideo, .video]
            : [.fullSizePhoto, .photo]
        guard let resource = preferred.lazy.compactMap({ type in resources.first { $0.type == type } }).first
                ?? resources.first else {
            throw CocoaError(.fileNoSuchFile)
        }
        let folder = FileManager.default.temporaryDirectory.appending(path: "phone-share-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var name = resource.originalFilename.replacingOccurrences(of: "/", with: "_")
        if name.isEmpty || name == "." || name == ".." { name = "photo" }
        let target = folder.appending(path: name)
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = true
        try await PHAssetResourceManager.default().writeData(for: resource, toFile: target, options: options)
        return target
    }
}
