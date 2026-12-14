import Foundation
import Photos
import Synchronization

/// Whether a running loop may go on; cleared when the app leaves the foreground.
final class GoFlag: Sendable {
    private let value = Mutex(true)
    var go: Bool { value.withLock { $0 } }
    func stop() { value.withLock { $0 = false } }
}

/// A resource's bytes, written to a file of the app's own and hashed on their way there, so the
/// file is not read a second time to hash it.
enum Originals {
    /// Writes the resource as it is stored in Photos to `url`. With `allowNetwork` an original
    /// that is only in iCloud is downloaded first.
    static func export(_ resource: PHAssetResource, to url: URL, allowNetwork: Bool) async throws -> (hash: String, bytes: Int64) {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? FileManager.default.removeItem(at: url)
        guard FileManager.default.createFile(atPath: url.path, contents: nil) else {
            throw CocoaError(.fileWriteUnknown, userInfo: [NSFilePathErrorKey: url.path])
        }
        let writing = Writing(handle: try FileHandle(forWritingTo: url))
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = allowNetwork
        do {
            try await withCheckedThrowingContinuation { (done: CheckedContinuation<Void, Error>) in
                PHAssetResourceManager.default().requestData(for: resource, options: options) { data in
                    writing.add(data)
                } completionHandler: { error in
                    if let error = error ?? writing.failure { done.resume(throwing: error) } else { done.resume() }
                }
            }
            try writing.handle.close()
        } catch {
            // A write that failed part-way leaves a file the caller never sees.
            try? writing.handle.close()
            try? FileManager.default.removeItem(at: url)
            throw error
        }
        return (writing.hasher.finish(), writing.bytes)
    }

    /// The resource's content hash, read without keeping the bytes, and only if the phone holds the
    /// file: nothing is downloaded from iCloud. Cancelling the task stops the read.
    static func hash(_ resource: PHAssetResource) async throws -> String {
        let hasher = ContentHasher()
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = false
        let manager = PHAssetResourceManager.default()
        let request = Mutex<PHAssetResourceDataRequestID?>(nil)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (done: CheckedContinuation<String, Error>) in
                let id = manager.requestData(for: resource, options: options) { data in
                    hasher.update(bytes: data)
                } completionHandler: { error in
                    if let error { done.resume(throwing: error) } else { done.resume(returning: hasher.finish()) }
                }
                request.withLock { $0 = id }
            }
        } onCancel: {
            if let id = request.withLock({ $0 }) { manager.cancelDataRequest(id) }
        }
    }

    /// The pieces Photos hands over, one after another: written, counted and hashed. After the
    /// first failure to write, the rest are dropped and the failure is the answer.
    private final class Writing: @unchecked Sendable {
        let handle: FileHandle
        let hasher = ContentHasher()
        private(set) var bytes: Int64 = 0
        private(set) var failure: Error?

        init(handle: FileHandle) {
            self.handle = handle
        }

        func add(_ data: Data) {
            guard failure == nil else { return }
            do {
                try handle.write(contentsOf: data)
                hasher.update(bytes: data)
                bytes += Int64(data.count)
            } catch {
                failure = error
            }
        }
    }
}

extension JobPump {
    /// Runs `body` holding the lock the job loop holds, waiting up to a minute for a run of it to
    /// end. Nil when it did not.
    static func locked<T>(_ body: () -> T) async -> T? {
        for _ in 0..<120 {
            if let lock = Store.lock("pump") {
                defer { Store.unlock(lock) }
                return body()
            }
            try? await Task.sleep(for: .milliseconds(500))
        }
        return nil
    }
}
