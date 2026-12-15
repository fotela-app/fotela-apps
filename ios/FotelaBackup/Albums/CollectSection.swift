import SwiftUI

/// Collecting photos with a link, inside the album's share sheet: anyone with the link adds photos,
/// no account. The token lives only here (and in the "Show it large" sheet), never stored.
struct CollectSection: View {
    let state: LibraryState
    let client: LibraryClient
    let albumId: String

    @State private var answer: CollectAnswer?
    @State private var hidden = false
    @State private var problem: String?
    @State private var newEnd: EndChoice = .days30
    @State private var newReview = true
    @State private var waiting: [WaitingAsset] = []
    @State private var leaving = false
    @State private var showing = false
    @State private var removing = false

    private static let offered: [EndChoice] = [.tomorrow, .week, .days30, .date(date: ""), .never]

    private var shown: LinkState { linkState(link: answer?.link, now: nowSeconds()) }
    private var address: String? {
        guard let answer else { return nil }
        return collectAddress(server: client.base.absoluteString, answer: answer)
    }

    var body: some View {
        if state.canWrite && !hidden {
            VStack(alignment: .leading, spacing: 10) {
                content
            }
            .padding(.top, 18)
            .task(id: state.generation) { await load() }
            .sheet(isPresented: $showing) {
                if let address { LargeCollectCode(address: address) }
            }
            .confirmationDialog("Remove the link?", isPresented: $removing, titleVisibility: .visible) {
                Button("Remove the link", role: .destructive) { remove() }
            } message: {
                Text("It stops working for good. Photos already added stay.")
            }
        }
    }

    @ViewBuilder private var content: some View {
        let current = shown
        if let link = answer?.link, current != .noLink {
            if let problem { problemLine(problem) }
            VStack(spacing: 0) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Collect photos with a link").scaledFont(15, weight: .semibold).foregroundStyle(Palette.ink)
                        Text(current == .on ? "On · anyone with it can add, no account" : "Off · nobody can add with it")
                            .scaledFont(13).foregroundStyle(Palette.muted)
                    }
                    Spacer()
                    Toggle("Link on", isOn: Binding(get: { link.on && current == .on }, set: { send(.on(value: $0)) }))
                        .labelsHidden().tint(Palette.accent).disabled(current == .ended)
                }
                .padding(.horizontal, 16).padding(.vertical, 12)
                if current == .on {
                    if let address {
                        hairline
                        ViewThatFits(in: .horizontal) {
                            HStack(spacing: 14) {
                                QRCodeImage(text: address, size: 104)
                                linkButtons(address)
                            }
                            VStack(spacing: 14) {
                                QRCodeImage(text: address, size: 104)
                                linkButtons(address)
                            }
                        }
                        .padding(.horizontal, 16).padding(.vertical, 12)
                    }
                    hairline
                    Toggle(isOn: Binding(get: { link.review }, set: { send(.review(value: $0)) })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Look before they appear").fontWeight(.semibold).foregroundStyle(Palette.ink)
                            Text("Guests’ photos wait until you let them in").scaledFont(13).foregroundStyle(Palette.muted)
                        }
                    }
                    .tint(Palette.accent).padding(.horizontal, 16).padding(.vertical, 12)
                    hairline
                    Toggle(isOn: Binding(get: { link.guestsSee }, set: { send(.guestsSee(value: $0)) })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Guests see the album").fontWeight(.semibold).foregroundStyle(Palette.ink)
                            Text("Off: a guest sees only what they added").scaledFont(13).foregroundStyle(Palette.muted)
                        }
                    }
                    .tint(Palette.accent).padding(.horizontal, 16).padding(.vertical, 12)
                }
                hairline
                EndPicker(title: "Link ends", offered: Self.offered, choice: Binding(
                    get: { Self.choice(of: link) },
                    set: { choice in
                        do { send(.ends(ends: try Ends.time(choice))) } catch { problem = LibraryState.message(error) }
                    }))
                    .padding(.horizontal, 16).padding(.vertical, 8)
            }
            .background(Palette.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            if current == .off {
                let since = Dates.utcText(link.changed).map { $0.formatted(.relative(presentation: .named)) } ?? ""
                Text("Off since \(since). The link takes no photos, also from a guest who has the page open. Turn it on and the same link works again.")
                    .scaledFont(13).foregroundStyle(Palette.muted).padding(.horizontal, 4)
            } else if current == .ended {
                Text("This link ended on \(Self.endText(link)). Choose a new end to use it again.")
                    .scaledFont(13).foregroundStyle(Palette.muted).padding(.horizontal, 4)
            }
            if !waiting.isEmpty { waitingCard }
            Button { removing = true } label: {
                Text("Remove the link").foregroundStyle(Palette.danger).scaledFont(16, weight: .semibold)
            }
            .buttonStyle(.widePlain)
        } else {
            Text("Collect photos with a link").scaledFont(13, weight: .semibold).foregroundStyle(Palette.muted)
                .padding(.horizontal, 4)
            if let problem { problemLine(problem) }
            VStack(spacing: 0) {
                EndPicker(title: "Link ends", offered: Self.offered, choice: $newEnd)
                    .padding(.horizontal, 16).padding(.vertical, 8)
                Toggle(isOn: $newReview) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Look before they appear").fontWeight(.semibold).foregroundStyle(Palette.ink)
                        Text("Guests’ photos wait until you let them in").scaledFont(13).foregroundStyle(Palette.muted)
                    }
                }
                .tint(Palette.accent).padding(.horizontal, 16).padding(.vertical, 12)
            }
            .background(Palette.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            Text("Anyone with the link can add photos, with no account. Tomorrow, a week, 30 days, a date of your own, or never.")
                .scaledFont(13).foregroundStyle(Palette.muted).padding(.horizontal, 4)
            Button { make() } label: { Text("Make the link").scaledFont(16, weight: .semibold) }
                .buttonStyle(.wideFill)
        }
    }

    private var hairline: some View {
        Rectangle().fill(Palette.line).frame(height: 1 / 3).padding(.leading, 16)
    }

    /// Send and show large: two round icon buttons, centred in the room beside the code.
    private func linkButtons(_ address: String) -> some View {
        HStack(spacing: 20) {
            ShareLink(item: address) { IconCircle(symbol: "square.and.arrow.up", size: 56) }
                .accessibilityLabel("Send the link")
            Button { showing = true } label: {
                IconCircle(symbol: "arrow.up.left.and.arrow.down.right", filled: false, size: 56)
            }
            .accessibilityLabel("Show it large")
        }
        .frame(maxWidth: .infinity)
    }

    private var waitingCard: some View {
        let summary = waitingSummary(assets: waiting)
        let who = summary.guests.joined(separator: ", ")
        let items = Array(waitingItems(assets: waiting).prefix(3))
        return VStack(alignment: .leading, spacing: 12) {
            Group {
                if summary.count == 1 {
                    Text("\(Text("1 photo").fontWeight(.semibold)) from \(Text(who).fontWeight(.semibold)) is waiting")
                } else {
                    Text("\(Text("\(summary.count) photos").fontWeight(.semibold)) from \(Text(who).fontWeight(.semibold)) are waiting")
                }
            }
            .scaledFont(15).foregroundStyle(Palette.warnInk)
            HStack(spacing: 6) {
                ForEach(items, id: \.id) { item in
                    WaitingThumb(item: item, thumbnails: state.thumbnails)
                }
            }
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) { waitingButtons }
                VStack(spacing: 8) { waitingButtons }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(Palette.warn, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .confirmationDialog(waiting.count == 1 ? "Leave out this photo?" : "Leave out \(waiting.count) photos?",
                            isPresented: $leaving, titleVisibility: .visible) {
            Button("Leave out", role: .destructive) { waitingAct(letIn: false) }
        } message: {
            Text(waiting.count == 1 ? "It is in the Trash for 30 days." : "They are in the Trash for 30 days.")
        }
    }

    @ViewBuilder private var waitingButtons: some View {
        Button { waitingAct(letIn: true) } label: { waitingLabel("Add all") }
        NavigationLink { WaitingView(state: state, albumId: albumId) } label: { waitingLabel("Look") }
        Button { leaving = true } label: { waitingLabel("Leave out") }
    }

    private func waitingLabel(_ text: String) -> some View {
        Text(text).scaledFont(15, weight: .semibold).foregroundStyle(Palette.warnInk).lineLimit(1)
            .padding(.horizontal, 8)
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(Palette.warnInk.opacity(0.12), in: Capsule())
            .contentShape(Capsule())
    }

    private func problemLine(_ text: String) -> some View {
        Text(text).scaledFont(14).foregroundStyle(Palette.danger).padding(.horizontal, 4)
    }

    private func waitingAct(letIn: Bool) {
        let ids = waiting.map(\.id)
        guard !ids.isEmpty else { return }
        problem = nil
        Task {
            do {
                for start in stride(from: 0, to: ids.count, by: 1000) {
                    let part = Array(ids[start..<min(start + 1000, ids.count)])
                    if letIn { _ = try await client.letIn(albumId, ids: part) }
                    else { _ = try await client.leaveOut(albumId, ids: part) }
                }
                state.changed()
                await load()
            } catch {
                await refuse(error)
                if (error as? ServerError)?.status != 404 { await load() }
            }
        }
    }

    /// The link's current end as a choice: its date, or never.
    private static func choice(of link: CollectLink) -> EndChoice {
        guard let ends = link.ends else { return .never }
        return .date(date: Ends.day(ends) ?? String(ends.prefix(10)))
    }

    private static func endText(_ link: CollectLink) -> String {
        guard let ends = link.ends else { return "Never" }
        return Ends.text(ends, Date.FormatStyle(date: .abbreviated, time: .omitted))
    }

    private func load() async {
        do {
            answer = try await client.collectLink(albumId)
            hidden = false
            do {
                waiting = try await client.waiting(albumId)
            } catch is CancellationError {
                return
            } catch {
                waiting = []
            }
        } catch is CancellationError {
            return
        } catch let error as ServerError where error.status == 403 {
            hidden = true
        } catch {
            problem = LibraryState.message(error)
        }
    }

    private func refuse(_ error: Error) async {
        guard let error = error as? ServerError else { problem = LibraryState.message(error); return }
        switch error.status {
        case 400: problem = "The server did not accept this change."
        case 403: problem = "You can no longer add to this album."
        case 404:
            problem = "The link is no longer there."
            await load()
        default: problem = LibraryState.message(error)
        }
    }

    private func make() {
        problem = nil
        Task {
            do {
                answer = try await client.makeCollectLink(albumId, end: newEnd, review: newReview, guestsSee: false)
                problem = nil
                state.changed()
            } catch {
                await refuse(error)
                if (error as? ServerError)?.status != 404 { await load() }
            }
        }
    }

    private func send(_ change: CollectChange) {
        guard let current = answer else { return }
        problem = nil
        Task {
            do {
                let link = try await client.changeCollectLink(albumId, linkId: current.link.linkId, change)
                answer = CollectAnswer(link: link, token: current.token, shareOrigin: current.shareOrigin)
                problem = nil
                state.changed()
            } catch {
                await refuse(error)
                if (error as? ServerError)?.status != 404 { await load() }
            }
        }
    }

    private func remove() {
        guard let current = answer else { return }
        problem = nil
        Task {
            do {
                try await client.removeCollectLink(albumId, linkId: current.link.linkId)
                answer = nil
                problem = nil
                state.changed()
            } catch {
                await refuse(error)
                if (error as? ServerError)?.status != 404 { await load() }
            }
        }
    }
}

/// The link as a code to scan, drawn on the phone, with the address to select.
private struct LargeCollectCode: View {
    let address: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 18) {
            HStack {
                Spacer()
                Button { dismiss() } label: { Image(systemName: "xmark").scaledFont(14, weight: .semibold) }
                    .buttonStyle(.glass).buttonBorderShape(.circle)
                    .accessibilityLabel("Close")
            }
            QRCodeImage(text: address, size: 300)
            Text(address).scaledFont(14, design: .monospaced).foregroundStyle(Palette.muted)
                .textSelection(.enabled).multilineTextAlignment(.center)
            Spacer()
        }
        .padding(16)
        .background(Palette.surface)
        .presentationDetents([.large])
    }
}

/// One waiting photo's thumbnail in the waiting card.
private struct WaitingThumb: View {
    let item: TimelineItem
    let thumbnails: Thumbnails?
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Palette.tile
            if let image { Image(uiImage: image).resizable().scaledToFill() }
        }
        .frame(width: 52, height: 52)
        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
        .accessibilityHidden(true)
        .task(id: item.id) { image = await thumbnails?.image(for: item, edge: 256) }
    }
}
