import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

/// The QR code of `text`, drawn on this phone by Core Image: black on white with a quiet zone of
/// four modules, scaled up without smoothing. Nothing is fetched.
struct QRCodeImage: View {
    let text: String
    var size: CGFloat = 220

    @State private var made: (text: String, image: CGImage)?

    var body: some View {
        Group {
            if let made, made.text == text {
                Image(decorative: made.image, scale: 1)
                    .interpolation(.none)
                    .resizable()
            } else {
                Color.white
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityElement()
        .accessibilityLabel("QR code of the link")
        .task(id: text) {
            if made?.text != text, let image = Self.draw(text) { made = (text, image) }
        }
    }

    private static func draw(_ text: String) -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let code = filter.outputImage else { return nil }
        let quiet: CGFloat = 4
        let side = code.extent.width + quiet * 2
        let scale: CGFloat = 8
        let padded = code
            .transformed(by: CGAffineTransform(translationX: quiet - code.extent.origin.x, y: quiet - code.extent.origin.y))
            .composited(over: CIImage(color: .white).cropped(to: CGRect(x: 0, y: 0, width: side, height: side)))
            .cropped(to: CGRect(x: 0, y: 0, width: side, height: side))
            .samplingNearest()
            .transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        return CIContext().createCGImage(padded, from: padded.extent)
    }
}
