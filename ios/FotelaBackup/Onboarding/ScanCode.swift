import AVFoundation
import SwiftUI
import VisionKit

/// Whether the scanner is open on a login screen, or why it cannot be.
@MainActor @Observable
final class CodeScan {
    fileprivate var scanning = false
    fileprivate var refusal: CameraRefusal?

    fileprivate func open() async {
        refusal = await CameraRefusal.ask()
        scanning = refusal == nil
    }

    fileprivate func unavailable() async {
        scanning = false
        refusal = await CameraRefusal.ask() ?? .cannotScan
    }
}

extension View {
    /// Where the scanner of `scan` comes up. Outside a `NavigationStack`: inside one SwiftUI may make
    /// a full-screen cover anew when the phone turns dark, and the question over it is lost.
    func scans(_ scan: CodeScan, model: AppModel, onDone: @escaping () -> Void) -> some View {
        fullScreenCover(isPresented: Bindable(scan).scanning) {
            ScannerView(model: model, onUnavailable: { Task { await scan.unavailable() } },
                        onCancel: { scan.scanning = false }, onDone: {
                scan.scanning = false
                onDone()
            })
        }
        // A link opened meanwhile asks its own question, over the login screen.
        .onChange(of: model.openedInSetup?.id) { _, opened in if opened != nil { scan.scanning = false } }
    }
}

/// "Scan a code": logging in with the code the page shows under "Add a phone". The camera is asked
/// for when the button is tapped, not before; where it cannot be used the button says so and the
/// login below stays.
struct ScanCodeButton: View {
    let model: AppModel
    let scan: CodeScan
    @Environment(\.openURL) private var openURL

    var body: some View {
        VStack(spacing: 10) {
            Button { Task { await scan.open() } } label: {
                Label("Scan a code", systemImage: "qrcode.viewfinder")
            }
            .buttonStyle(.wideFill)
            .disabled(model.busy)
            if let refusal = scan.refusal {
                Text(refusal.text)
                    .font(.callout)
                    .foregroundStyle(Palette.ink)
                    .padding(.horizontal, 16)
                if refusal == .refused {
                    Button("Open Settings") {
                        if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                    }
                    .buttonStyle(.wideSoft)
                }
            } else {
                Text("On your computer, open fotela, click your name, then find Add a phone.")
                    .scaledFont(13)
                    .foregroundStyle(Palette.muted)
                    .padding(.horizontal, 16)
            }
        }
        .multilineTextAlignment(.center)
        .padding(.horizontal, 16)
    }
}

/// Why the scanner cannot be opened.
enum CameraRefusal {
    case refused, restricted, cannotScan

    var text: String {
        switch self {
        case .refused: "fotela may not use the camera. Allow it in Settings, or log in below."
        case .restricted: "The camera is switched off for apps on this phone, by Screen Time or by whoever manages it. Log in below."
        case .cannotScan: "fotela cannot scan on this phone. Point the Camera app at the code, or log in below."
        }
    }

    /// Asks for the camera the first time. Nil when it may be used.
    @MainActor static func ask() async -> CameraRefusal? {
        #if DEBUG
        switch ProcessInfo.processInfo.environment["FOTELA_DEBUG_CAMERA"] {
        case "refused": return .refused
        case "restricted": return .restricted
        default: if !DebugScan.texts.isEmpty { return nil }
        }
        #endif
        guard DataScannerViewController.isSupported else { return .cannotScan }
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized: return nil
        case .notDetermined: return await AVCaptureDevice.requestAccess(for: .video) ? nil : .refused
        case .restricted: return .restricted
        default: return .refused
        }
    }
}

/// The camera, reading QR codes until one is a code of "Add a phone" this phone can use, then the
/// question over it. Any other code gets a sentence and the scanner goes on.
private struct ScannerView: View {
    let model: AppModel
    let onUnavailable: () -> Void
    let onCancel: () -> Void
    let onDone: () -> Void

    private struct Asked: Identifiable {
        let id = UUID()
        let link: AddPhoneLink
    }

    @State private var asked: Asked?
    /// What was wrong with the last code read.
    @State private var hint: String?
    /// The code that did not work, not asked about again while it is still in view.
    @State private var spent: AddPhoneLink?
    @Environment(\.scenePhase) private var phase

    var body: some View {
        ZStack {
            camera.ignoresSafeArea().accessibilityHidden(true)
            RoundedRectangle(cornerRadius: 28)
                .strokeBorder(.white, lineWidth: 3)
                .frame(width: 268, height: 268)
                .accessibilityHidden(true)
            VStack(spacing: 0) {
                HStack {
                    Button("Cancel", action: onCancel)
                        .scaledFont(17)
                        .foregroundStyle(.white)
                        .padding(.horizontal, 18)
                        .frame(minHeight: 44)
                        .background(Color(red: 40 / 255, green: 39 / 255, blue: 37 / 255).opacity(0.8), in: Capsule())
                    Spacer()
                }
                .padding(.horizontal, 16)
                Spacer()
                VStack(spacing: 6) {
                    Text("Point at the code on your computer")
                        .scaledFont(22, weight: .bold)
                        .foregroundStyle(.white)
                        .accessibilityAddTraits(.isHeader)
                    Text(hint ?? "Click your name, then find Add a phone")
                        .scaledFont(15)
                        .foregroundStyle(Color(red: 228 / 255, green: 225 / 255, blue: 218 / 255))
                }
                .multilineTextAlignment(.center)
                .padding(.horizontal, 32)
                .padding(.top, 48)
                .padding(.bottom, 24)
                .frame(maxWidth: .infinity)
                .background(alignment: .bottom) {
                    LinearGradient(colors: [.clear, .black.opacity(0.8)], startPoint: .top, endPoint: .bottom)
                        .ignoresSafeArea()
                }
            }
        }
        // Larger words would cover what the camera sees.
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
        .background(Color.black.ignoresSafeArea())
        // Swiped down, the question is cancelled as by its button; "Scan again" has already emptied `asked`.
        .sheet(item: Binding(get: { asked }, set: { if $0 == nil && asked != nil { onCancel() } })) { question in
            CodeLoginSheet(model: model, link: question.link, onScanAgain: {
                spent = question.link
                asked = nil
            }, onCancel: onCancel, onDone: onDone)
        }
    }

    @ViewBuilder private var camera: some View {
        // Stopped under the question and in the background; started again, it reads what is in view anew.
        let scanning = asked == nil && phase == .active
        #if DEBUG
        if DebugScan.texts.isEmpty {
            CodeReader(scanning: scanning, onRead: read, onUnavailable: onUnavailable)
        } else {
            DebugScan(scanning: scanning, onRead: read)
        }
        #else
        CodeReader(scanning: scanning, onRead: read, onUnavailable: onUnavailable)
        #endif
    }

    private func read(_ text: String) {
        guard asked == nil else { return }
        switch readFotelaLink(text: text) {
        case .phone(let link):
            if link == spent {
                say("That code did not log this phone in. Show a new one on the computer.")
            } else if let refusal = model.refusal(of: link) {
                say(refusal.text)
            } else {
                hint = nil
                asked = Asked(link: link)
            }
        case .signIn:
            say("That code signs a browser in, with a phone that is logged in. This phone needs another: click your name, then find Add a phone.")
        case .other:
            say("That is not a code to log a phone in. To get the right one, click your name, then find Add a phone.")
        }
    }

    private func say(_ text: String) {
        guard hint != text else { return }
        hint = text
        AccessibilityNotification.Announcement(text).post()
    }
}

/// VisionKit's scanner, for QR codes only. A code is told once while it stays in view.
private struct CodeReader: UIViewControllerRepresentable {
    let scanning: Bool
    let onRead: (String) -> Void
    let onUnavailable: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let scanner = DataScannerViewController(recognizedDataTypes: [.barcode(symbologies: [.qr])],
                                                recognizesMultipleItems: false, isGuidanceEnabled: false,
                                                isHighlightingEnabled: true)
        scanner.delegate = context.coordinator
        return scanner
    }

    func updateUIViewController(_ scanner: DataScannerViewController, context: Context) {
        context.coordinator.reader = self
        if scanning == scanner.isScanning { return }
        guard scanning else { return scanner.stopScanning() }
        context.coordinator.last = nil
        do {
            try scanner.startScanning()
        } catch {
            Task { onUnavailable() }
        }
    }

    static func dismantleUIViewController(_ scanner: DataScannerViewController, coordinator: Coordinator) {
        scanner.stopScanning()
    }

    final class Coordinator: DataScannerViewControllerDelegate {
        var reader: CodeReader
        var last: String?

        init(_ reader: CodeReader) { self.reader = reader }

        func dataScanner(_ dataScanner: DataScannerViewController, didAdd addedItems: [RecognizedItem], allItems: [RecognizedItem]) {
            read(addedItems)
        }

        func dataScanner(_ dataScanner: DataScannerViewController, didUpdate updatedItems: [RecognizedItem], allItems: [RecognizedItem]) {
            read(updatedItems)
        }

        func dataScanner(_ dataScanner: DataScannerViewController, becameUnavailableWithError error: DataScannerViewController.ScanningUnavailable) {
            reader.onUnavailable()
        }

        private func read(_ items: [RecognizedItem]) {
            for case .barcode(let code) in items {
                guard let text = code.payloadStringValue, text != last else { continue }
                last = text
                reader.onRead(text)
            }
        }
    }
}

#if DEBUG
/// `FOTELA_DEBUG_SCAN`: what the scanner "reads" on the simulator, which has no camera: texts
/// separated by spaces, one every two seconds, the last of them staying in view.
private struct DebugScan: View {
    static let texts = (ProcessInfo.processInfo.environment["FOTELA_DEBUG_SCAN"] ?? "").split(separator: " ").map(String.init)

    let scanning: Bool
    let onRead: (String) -> Void
    @State private var next = 0

    var body: some View {
        Color(red: 35 / 255, green: 33 / 255, blue: 31 / 255)
            .task(id: scanning) {
                while scanning {
                    guard (try? await Task.sleep(for: .seconds(2))) != nil else { return }
                    let text = Self.texts[min(next, Self.texts.count - 1)]
                    next += 1
                    onRead(text)
                }
            }
    }
}
#endif
