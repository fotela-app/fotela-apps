import Foundation
import Photos
import Testing
@testable import FotelaBackup

/// Which server a sent photo is on, and which answers count as fotela's.
struct SyncAnswersTests {
    private let folder: URL = {
        let url = FileManager.default.temporaryDirectory.appending(path: "sync-answers-\(UUID().uuidString)", directoryHint: .isDirectory)
        try! FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }()

    private func settings(_ server: String, _ login: String, device: String = "D1", slug: String = "family") -> Settings {
        Settings(server: URL(string: server)!, login: login, deviceID: device, slug: slug, libraryName: "Family")
    }

    private func log(_ settings: Settings?) -> EventLog.Log {
        EventLog.Log(file: EventLog.file(for: settings, in: folder))
    }

    private let photo = resourceKey(asset: "A", resource: "1")

    private func sent(_ outcome: String? = "imported") -> Event {
        Event(t: Date(), who: "fg", kind: .sent, asset: "A", resource: "1", name: "a.jpg", outcome: outcome, isFinal: true)
    }

    // MARK: a server that takes no photos now

    @Test func after_an_answer_that_says_nothing_of_the_photo_no_other_is_sent_until_the_time_it_names_or_for_half_a_minute() {
        #expect(ForegroundUpload.pause(status: 503, headers: ["retry-after": "300", "fotela-code": "look_only"]) == 300)
        #expect(ForegroundUpload.pause(status: 502, headers: [:]) == 30)
        #expect(ForegroundUpload.pause(status: 200, headers: ["content-type": "text/html"]) == 30)
        #expect(ForegroundUpload.pause(status: 503, headers: ["retry-after": "Mon, 28 Dec 2026 10:00:00 GMT"]) == 30)
        #expect(ForegroundUpload.pause(status: 503, headers: ["retry-after": "0"]) == 30)
        #expect(ForegroundUpload.pause(status: 503, headers: ["retry-after": "864000"]) == 3600)
    }

    @Test func fotelas_word_about_a_photo_and_a_cut_connection_hold_nothing_back() {
        #expect(ForegroundUpload.pause(status: 201, headers: ["fotela-outcome": "imported"]) == nil)
        #expect(ForegroundUpload.pause(status: 422, headers: ["fotela-outcome": "rejected"]) == nil)
        #expect(ForegroundUpload.pause(status: nil, headers: [:]) == nil)
    }

    // MARK: one log for each login on each server

    @Test func a_photo_sent_for_one_account_is_still_wanted_by_another_server_login_or_library_and_not_after_logging_in_again() {
        let lee = settings("https://one.example", "lee")
        log(lee).append(sent())
        #expect(!Ledger(events: log(lee).readAll()).wanted(key: photo))
        for other in [settings("https://two.example", "lee"), settings("https://one.example", "kim"),
                      settings("https://one.example", "lee", slug: "other"), nil] {
            #expect(Ledger(events: log(other).readAll()).wanted(key: photo))
        }
        // Logged out and in again: another device, the same server, login and library.
        #expect(!Ledger(events: log(settings("https://one.example", "lee", device: "D2")).readAll()).wanted(key: photo))
        // The same server written another way.
        #expect(!Ledger(events: log(settings("HTTPS://One.example:443/", "lee")).readAll()).wanted(key: photo))
    }

    @Test func the_log_every_account_shared_goes_to_the_account_logged_in_at_the_update_and_no_other() throws {
        let shared = folder.appending(path: "events.jsonl")
        try appendEvent(path: shared.path, event: sent())
        let first = settings("https://one.example", "lee")
        #expect(!Ledger(events: log(first).readAll()).wanted(key: photo))
        #expect(!FileManager.default.fileExists(atPath: shared.path))
        #expect(Ledger(events: log(settings("https://two.example", "lee")).readAll()).wanted(key: photo))
        #expect(!Ledger(events: log(first).readAll()).wanted(key: photo))
    }

    @Test func with_nobody_logged_in_at_the_update_the_shared_log_is_put_aside_for_whoever_logs_in_next() throws {
        try appendEvent(path: folder.appending(path: "events.jsonl").path, event: sent())
        #expect(Ledger(events: log(nil).readAll()).wanted(key: photo))
        #expect(Ledger(events: log(settings("https://two.example", "lee")).readAll()).wanted(key: photo))
        #expect(FileManager.default.fileExists(atPath: folder.appending(path: "events-before-0.1.0.jsonl").path))
    }

    @Test func a_logs_name_says_neither_the_server_the_login_nor_the_library() {
        let name = EventLog.file(for: settings("https://photos.example:8445", "someone", slug: "holidays"), in: folder).lastPathComponent
        #expect(!name.contains("photos") && !name.contains("someone") && !name.contains("holidays"))
        #expect(name.hasPrefix("events-") && name.hasSuffix(".jsonl"))
    }

    // MARK: jobs of an account logged out of

    @Test func a_job_is_another_servers_only_when_its_address_says_so() {
        let server = URL(string: "https://one.example")!
        func request(_ url: String) -> URLRequest { URLRequest(url: URL(string: url)!) }
        #expect(JobPump.goes(request("https://one.example/api/v1/libraries/family/uploads"), to: server))
        #expect(JobPump.goes(request("https://ONE.example:443/api/v1/libraries/family/uploads"), to: server))
        #expect(!JobPump.goes(request("https://two.example/api/v1/libraries/family/uploads"), to: server))
        #expect(!JobPump.goes(request("http://one.example/api/v1/libraries/family/uploads"), to: server))
        #expect(!JobPump.goes(request("https://one.example:8445/api/v1/libraries/family/uploads"), to: server))
        // A request the system does not give back: every job was this account's before.
        #expect(JobPump.goes(nil, to: server))
    }

    // MARK: an answer in fotela's place

    @Test func an_upload_answered_2xx_without_fotelas_word_is_not_sent_and_its_photo_stays_wanted() {
        let html = ["content-type": "text/html"]
        let problem = ForegroundUpload.problem(error: nil, status: 200, headers: html)
        #expect(problem != nil)
        let failed = Event(t: Date(), who: "fg", kind: .failed, asset: "A", resource: "1", isFinal: true, detail: problem)
        let ledger = Ledger(events: [failed])
        #expect(ledger.wanted(key: photo))
        #expect(ledger.filesOnServer().isEmpty)
        #expect(ledger.failures().count == 1)

        #expect(ForegroundUpload.problem(error: nil, status: 201, headers: ["Fotela-Outcome": "imported"]) == nil)
        #expect(ForegroundUpload.problem(error: nil, status: 200, headers: ["fotela-outcome": "duplicate"]) == nil)
        #expect(ForegroundUpload.problem(error: nil, status: 502, headers: [:]) == "the server answered 502")
        #expect(ForegroundUpload.problem(error: nil, status: nil, headers: [:]) == "no answer")
        #expect(ForegroundUpload.problem(error: URLError(.notConnectedToInternet), status: nil, headers: [:]) != nil)
    }

    @Test func a_job_the_system_says_succeeded_counts_as_sent_only_when_its_answer_is_fotelas_or_cannot_be_read() {
        #expect(JobPump.kind(of: .succeeded, headers: ["Fotela-Outcome": "imported", "Date": "x"]).0 == .sent)
        #expect(JobPump.kind(of: .succeeded, headers: ["content-type": "text/html", "date": "x"]).0 == .failed)
        // Before iOS 26.4 the answer cannot be read, and the system's word is all there is.
        #expect(JobPump.kind(of: .succeeded, headers: nil).0 == .sent)
        #expect(JobPump.kind(of: .succeeded, headers: [:]).0 == .sent)
        #expect(JobPump.kind(of: .failed, headers: nil).0 == .failed)
        if #available(iOS 26.4, *) { #expect(JobPump.kind(of: .cancelled, headers: nil).0 == .note) }
    }

    // MARK: a 401 that is not fotela's

    @Test func only_fotelas_log_in_means_the_phone_must_log_in_again() {
        #expect(ServerError(status: 401, code: "log_in", message: "log in first").needsLogin)
        let between = ServerError(status: 401, code: nil, message: "no error text")
        #expect(!between.needsLogin)
        #expect(between.notFotelas401)
        #expect(!ServerError(status: 401, code: "wrong_login", message: "").needsLogin)
        #expect(!ServerError(status: 403, code: "log_in", message: "").needsLogin)
        #expect(between.errorDescription != ServerError(status: 401, code: "log_in", message: "").errorDescription)
    }
}
