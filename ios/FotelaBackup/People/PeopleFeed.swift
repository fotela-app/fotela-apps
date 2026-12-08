import Observation

/// What the People screens read: whether the library finds faces, how far it has got, how many
/// questions wait, and the named people. A 404 from the face route, or faces turned off, means
/// nothing of faces is shown at all.
@MainActor
@Observable
final class PeopleFeed {
    private(set) var state: FacesState?
    private(set) var people: [NamedPerson] = []
    private(set) var loaded = false
    private(set) var problem: String?

    var enabled: Bool { state?.enabled == true }
    var finding: Bool { state?.progress.running == true }
    var counts: FaceCounts { state?.counts ?? FaceCounts(people: 0, suggestions: 0, groups: 0, few: 0, skipped: 0, unmatched: 0) }

    /// How many questions wait for an answer; those skipped are not counted, being left for later.
    var open: UInt64 { counts.suggestions + counts.groups + counts.few + counts.unmatched }

    /// Whether there is anything to review: open questions, or only skipped ones.
    var anyQuestions: Bool { open > 0 || counts.skipped > 0 }

    /// Reads the face state and, while faces are on, the people. Keeps what it has when a reread
    /// fails, as the page does.
    func read(client: LibraryClient, slug: String) async {
        do {
            let read = try await client.facesState(slug: slug)
            state = read
            people = read.enabled ? try await client.namedPeople(slug: slug) : []
            problem = nil
        } catch is CancellationError {
            return
        } catch let error as ServerError where error.status == 404 {
            // Faces are not for this account: nothing of them is shown.
            state = nil
            people = []
            problem = nil
        } catch {
            problem = LibraryState.message(error)
        }
        loaded = true
    }

    /// Reads once, then every 3 seconds while faces are being found, and once more when that ends.
    func watch(client: LibraryClient, slug: String) async {
        await read(client: client, slug: slug)
        while !Task.isCancelled, finding {
            try? await Task.sleep(for: .seconds(3))
            if Task.isCancelled { return }
            await read(client: client, slug: slug)
        }
    }
}
