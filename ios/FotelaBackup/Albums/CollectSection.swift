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
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Collect photos with a link").font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.muted)
                    Text(current == .on ? "On · anyone with it can add, no account" : "Off · nobody can add with it")
                        .font(.system(size: 15, weight: .semibold)).foregroundStyle(Palette.ink)
                }
                Spacer()
                Toggle("Link on", isOn: Binding(get: { link.on && current == .on }, set: { send(.on(value: $0)) }))
                    .labelsHidden().tint(Palette.accent).disabled(current == .ended)
            }
            .padding(.horizontal, 4)
            if let problem { problemLine(problem) }
            if let address {
                HStack(spacing: 10) {
                    ShareLink(item: address) {
                        Label("Send the link…", systemImage: "square.and.arrow.up").font(.system(size: 15, weight: .semibold))
                    }
                    .buttonStyle(.wideSoft)
                    Button { showing = true } label: {
                        Label("Show it large", systemImage: "qrcode").font(.system(size: 15, weight: .semibold))
                    }
                    .buttonStyle(.wideSoft)
                }
            }
            VStack(spacing: 0) {
                Toggle(isOn: Binding(get: { link.review }, set: { send(.review(value: $0)) })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Look before they appear").fontWeight(.semibold).foregroundStyle(Palette.ink)
                        Text("Guests’ photos wait until you let them in").font(.system(size: 13)).foregroundStyle(Palette.muted)
                    }
                }
                .tint(Palette.accent).padding(.horizontal, 16).padding(.vertical, 12)
                Toggle(isOn: Binding(get: { link.guestsSee }, set: { send(.guestsSee(value: $0)) })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Guests see the album").fontWeight(.semibold).foregroundStyle(Palette.ink)
                        Text("Off: a guest sees only what they added").font(.system(size: 13)).foregroundStyle(Palette.muted)
                    }
                }
                .tint(Palette.accent).padding(.horizontal, 16).padding(.vertical, 12)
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
                    .font(.system(size: 13)).foregroundStyle(Palette.muted).padding(.horizontal, 4)
            } else if current == .ended {
                Text("This link ended on \(Self.endText(link)). Choose a new end to use it again.")
                    .font(.system(size: 13)).foregroundStyle(Palette.muted).padding(.horizontal, 4)
            }
            Button { removing = true } label: {
                Text("Remove the link").foregroundStyle(Palette.danger).font(.system(size: 16, weight: .semibold))
            }
            .buttonStyle(.widePlain)
        } else {
            Text("Collect photos with a link").font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.muted)
                .padding(.horizontal, 4)
            if let problem { problemLine(problem) }
            VStack(spacing: 0) {
                EndPicker(title: "Link ends", offered: Self.offered, choice: $newEnd)
                    .padding(.horizontal, 16).padding(.vertical, 8)
                Toggle(isOn: $newReview) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Look before they appear").fontWeight(.semibold).foregroundStyle(Palette.ink)
                        Text("Guests’ photos wait until you let them in").font(.system(size: 13)).foregroundStyle(Palette.muted)
                    }
                }
                .tint(Palette.accent).padding(.horizontal, 16).padding(.vertical, 12)
            }
            .background(Palette.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            Text("Anyone with the link can add photos, with no account. Tomorrow, a week, 30 days, a date of your own, or never.")
                .font(.system(size: 13)).foregroundStyle(Palette.muted).padding(.horizontal, 4)
            Button { make() } label: { Text("Make the link").font(.system(size: 16, weight: .semibold)) }
                .buttonStyle(.wideFill)
        }
    }

    private func problemLine(_ text: String) -> some View {
        Text(text).font(.system(size: 14)).foregroundStyle(Palette.danger).padding(.horizontal, 4)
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
                Button { dismiss() } label: { Image(systemName: "xmark").font(.system(size: 14, weight: .semibold)) }
                    .buttonStyle(.glass).buttonBorderShape(.circle)
                    .accessibilityLabel("Close")
            }
            QRCodeImage(text: address, size: 300)
            Text(address).font(.system(size: 14, design: .monospaced)).foregroundStyle(Palette.muted)
                .textSelection(.enabled).multilineTextAlignment(.center)
            Spacer()
        }
        .padding(16)
        .background(Palette.surface)
        .presentationDetents([.large])
    }
}
