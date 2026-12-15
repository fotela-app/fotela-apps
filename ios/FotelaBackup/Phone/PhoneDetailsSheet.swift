import ImageIO
import Photos
import SwiftUI

/// The details of a photo fotela has no copy of, or none it can show, as this iPhone knows them: the same sheet as a
/// fotela photo's, with its time, camera, file and place, and none of what only fotela keeps
/// (people, title, albums, tags). Nothing is fetched from iCloud and nothing is sent.
struct PhoneDetailsSheet: View {
    /// Why fotela has no copy of it.
    enum Reason: Equatable {
        /// Sync will send it.
        case waiting
        /// Taken before the day sync sends photos from.
        case before(Date)
        /// Sync is not set up.
        case syncOff
        /// Sync sent it, and fotela no longer has it.
        case gone
        /// fotela's copy is in its trash.
        case trashed
        /// fotela could not be asked, so whether it has a copy is not known.
        case unknown
    }

    let item: PhoneItem
    let reason: Reason
    let onClose: () -> Void

    @State private var file = PhoneFileFacts()

    private var asset: PHAsset { item.asset }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                DetailsHeader(onClose: onClose)
                Label(note, systemImage: "iphone")
                    .scaledFont(15)
                    .foregroundStyle(Palette.muted)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 4)
                VStack(spacing: 0) {
                    timeRow
                    let camera = DetailsSheet.cameraText(file.make, file.model)
                    if !camera.isEmpty {
                        DetailsRow(symbol: "camera") { Text(camera) } trailing: {}
                    }
                    if let name = file.name {
                        DetailsRow(symbol: "doc") {
                            VStack(alignment: .leading, spacing: 1) {
                                Text(name)
                                Text(fileText).monospacedDigit().scaledFont(13).foregroundStyle(Palette.muted)
                            }
                        } trailing: {}
                    }
                    if let place = asset.location?.coordinate {
                        DetailsPlaceRow(lat: place.latitude, lon: place.longitude)
                    }
                }
                .background(Palette.field, in: RoundedRectangle(cornerRadius: 14))
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 24)
        }
        .background(Palette.surface)
        .task(id: item.id) { file = await PhoneFileFacts.read(asset) }
    }

    private var note: String {
        switch reason {
        case .waiting:
            "On this iPhone only, not sent to fotela yet. Who is in it, its title, albums and tags come once it has been sent."
        case .before(let day):
            "On this iPhone only. Sync sends the photos taken from \(day.formatted(date: .abbreviated, time: .omitted)) on, so this one stays here."
        case .syncOff:
            "On this iPhone only. Set up sync to send it to fotela."
        case .gone:
            "On this iPhone only: fotela has no copy of it now."
        case .trashed:
            "On this iPhone. fotela’s copy is in its trash."
        case .unknown:
            "On this iPhone. fotela could not be reached, so its details there cannot be shown now."
        }
    }

    /// The time it was taken: where it was taken when the photo says its offset, otherwise in this
    /// iPhone's time zone.
    @ViewBuilder private var timeRow: some View {
        if let date = asset.creationDate {
            DetailsRow(symbol: "calendar") {
                VStack(alignment: .leading, spacing: 1) {
                    if let offset = file.offsetMinutes {
                        Text(DetailsSheet.timeText(date.addingTimeInterval(TimeInterval(offset) * 60))).monospacedDigit()
                        Text(DetailsSheet.offsetText(offset)).monospacedDigit().scaledFont(13).foregroundStyle(Palette.muted)
                    } else {
                        Text(Self.localTime(date)).monospacedDigit()
                        Text("In this iPhone’s time zone").scaledFont(13).foregroundStyle(Palette.muted)
                    }
                }
            } trailing: {}
        }
    }

    private var fileText: String {
        var parts = ["\(asset.pixelWidth) × \(asset.pixelHeight)"]
        if let size = file.size {
            parts.append(ByteCountFormatter.string(fromByteCount: Int64(size), countStyle: .file))
        }
        if asset.mediaType == .video {
            parts.append(Duration.seconds(asset.duration).formatted(.time(pattern: .minuteSecond)))
        }
        return parts.joined(separator: " · ")
    }

    private static func localTime(_ date: Date) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "d MMM yyyy, HH:mm:ss"
        return f.string(from: date)
    }
}

/// What the original file of a phone photo says about itself: its name, size, camera, and the
/// offset from UTC of the time it was taken.
struct PhoneFileFacts: Sendable {
    var name: String?
    var size: Int?
    var make: String?
    var model: String?
    var offsetMinutes: Int32?

    /// Read from the file sync would send. A photo's file is read only when it is on the phone:
    /// one kept in iCloud gives its name alone. A video's is not read.
    nonisolated static func read(_ asset: PHAsset) async -> PhoneFileFacts {
        let resources = PHAssetResource.assetResources(for: asset)
        let type: PHAssetResourceType = asset.mediaType == .video ? .video : .photo
        guard let resource = resources.first(where: { $0.type == type }) ?? resources.first else { return PhoneFileFacts() }
        var facts = PhoneFileFacts(name: resource.originalFilename)
        guard asset.mediaType == .image else { return facts }

        let folder = FileManager.default.temporaryDirectory.appending(path: "phone-details-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: folder) }
        let target = folder.appending(path: "file")
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = false
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try await PHAssetResourceManager.default().writeData(for: resource, toFile: target, options: options)
        } catch {
            return facts
        }
        facts.size = (try? target.resourceValues(forKeys: [.fileSizeKey]))?.fileSize
        guard let source = CGImageSourceCreateWithURL(target as CFURL, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any] else { return facts }
        let tiff = properties[kCGImagePropertyTIFFDictionary] as? [CFString: Any]
        facts.make = tiff?[kCGImagePropertyTIFFMake] as? String
        facts.model = tiff?[kCGImagePropertyTIFFModel] as? String
        let exif = properties[kCGImagePropertyExifDictionary] as? [CFString: Any]
        facts.offsetMinutes = (exif?[kCGImagePropertyExifOffsetTimeOriginal] as? String).flatMap(offset)
        return facts
    }

    /// "+01:00" or "-03:30" in minutes; nil for anything else.
    nonisolated static func offset(_ text: String) -> Int32? {
        let parts = text.dropFirst().split(separator: ":")
        guard let sign = text.first, sign == "+" || sign == "-", parts.count == 2,
              let hours = Int32(parts[0]), let minutes = Int32(parts[1]), hours <= 14, minutes < 60 else { return nil }
        return (sign == "-" ? -1 : 1) * (hours * 60 + minutes)
    }
}
