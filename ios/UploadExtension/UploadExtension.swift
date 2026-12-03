import ExtensionFoundation
import Foundation
import Photos

/// The Photos background upload extension. The system calls it when it sees fit, also while the
/// phone is locked; the uploads themselves are made by the system.
///
/// iOS 27 calls the job protocol (`PHBackgroundResourceUploadJobExtension`, async); iOS 26.1 to
/// 26.x only knows the older one (`PHBackgroundResourceUploadExtension`, deprecated in 27). One
/// type cannot adopt both: each brings its own `configuration`, and the 27 one cannot be named
/// on 26. So the entry point adopts neither. It hands the system the configuration of whichever
/// protocol this iOS speaks, made by a small adopter of that protocol, and both adopters do the
/// same `Run`. The 26 path is NOT TESTED: no phone here runs 26.
@main
struct UploadExtension: AppExtension {
    init() {}

    var configuration: Configuration {
        if #available(iOS 27.0, *) {
            Configuration(JobAdopter().configuration)
        } else {
            Configuration(LegacyAdopter().configuration)
        }
    }

    /// Whichever protocol's own configuration, behind one type.
    struct Configuration: AppExtensionConfiguration {
        private let inner: any AppExtensionConfiguration

        init(_ inner: any AppExtensionConfiguration) {
            self.inner = inner
        }

        nonisolated func accept(connection: NSXPCConnection) -> Bool {
            inner.accept(connection: connection)
        }
    }
}

/// What one call of either protocol does.
enum Run {
    static func process() -> PHBackgroundResourceUploadProcessingResult {
        EventLog.append(Event(t: Date(), who: "ext", kind: .wake))
        guard let settings = Settings.load(), let token = Token.load() else {
            EventLog.append(Event(t: Date(), who: "ext", kind: .note, detail: "no settings or no token: nothing to do"))
            return .completed
        }
        return JobPump(settings: settings, token: token, who: "ext").run()
    }

    static func terminate() {
        EventLog.append(Event(t: Date(), who: "ext", kind: .terminate))
    }
}

@available(iOS 27.0, *)
struct JobAdopter: PHBackgroundResourceUploadJobExtension {
    init() {}

    func processJobs() async -> PHBackgroundResourceUploadProcessingResult {
        Run.process()
    }

    func willTerminate() async {
        Run.terminate()
    }
}

@available(iOS, introduced: 26.1, deprecated: 27.0)
struct LegacyAdopter: PHBackgroundResourceUploadExtension {
    init() {}

    func process() -> PHBackgroundResourceUploadProcessingResult {
        Run.process()
    }

    func notifyTermination() {
        Run.terminate()
    }
}
