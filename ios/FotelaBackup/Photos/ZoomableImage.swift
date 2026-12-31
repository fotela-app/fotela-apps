import SwiftUI
import UIKit

/// A picture that pinches from 1x to 4x, pans when zoomed and toggles 1x / 2.5x on a double tap.
struct ZoomableImage: UIViewRepresentable {
    let image: UIImage
    var onTap: () -> Void = {}
    var onZoomChange: (Bool) -> Void = { _ in }
    var onDismiss: () -> Void = {}
    /// Told true when a hold begins and false when the finger lifts; nil where a hold does nothing.
    var onHold: ((Bool) -> Void)?

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> FittedScrollView {
        let scroll = FittedScrollView()
        scroll.delegate = context.coordinator
        scroll.minimumZoomScale = 1
        scroll.maximumZoomScale = 4
        scroll.showsHorizontalScrollIndicator = false
        scroll.showsVerticalScrollIndicator = false
        scroll.contentInsetAdjustmentBehavior = .never
        scroll.backgroundColor = .clear
        scroll.imageView.contentMode = .scaleAspectFit
        scroll.addSubview(scroll.imageView)

        let double = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.doubleTapped(_:)))
        double.numberOfTapsRequired = 2
        scroll.addGestureRecognizer(double)
        let single = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tapped))
        single.require(toFail: double)
        scroll.addGestureRecognizer(single)
        // Here and not a SwiftUI gesture on the page: that one keeps the pager from turning, and the
        // end of a short hold would count as a tap.
        if onHold != nil {
            let hold = UILongPressGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.held(_:)))
            hold.minimumPressDuration = 0.4
            single.require(toFail: hold)
            scroll.addGestureRecognizer(hold)
        }
        let pan = UIPanGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.panned(_:)))
        pan.delegate = context.coordinator
        scroll.addGestureRecognizer(pan)
        return scroll
    }

    func updateUIView(_ scroll: FittedScrollView, context: Context) {
        context.coordinator.parent = self
        if scroll.imageView.image !== image { scroll.imageView.image = image }
    }

    final class Coordinator: NSObject, UIScrollViewDelegate, UIGestureRecognizerDelegate {
        var parent: ZoomableImage
        private var zoomed = false

        init(_ parent: ZoomableImage) { self.parent = parent }

        func viewForZooming(in scrollView: UIScrollView) -> UIView? {
            (scrollView as? FittedScrollView)?.imageView
        }

        func scrollViewDidZoom(_ scrollView: UIScrollView) {
            (scrollView as? FittedScrollView)?.centre()
            let now = scrollView.zoomScale > 1.01
            if now != zoomed {
                zoomed = now
                parent.onZoomChange(now)
            }
        }

        @objc func tapped() { parent.onTap() }

        @objc func held(_ gesture: UILongPressGestureRecognizer) {
            switch gesture.state {
            case .began: parent.onHold?(true)
            case .ended, .cancelled: parent.onHold?(false)
            default: break
            }
        }

        @objc func doubleTapped(_ gesture: UITapGestureRecognizer) {
            guard let scroll = gesture.view as? FittedScrollView else { return }
            if scroll.zoomScale > 1.01 {
                scroll.setZoomScale(1, animated: true)
            } else {
                let scale: CGFloat = 2.5
                let point = gesture.location(in: scroll.imageView)
                let size = CGSize(width: scroll.bounds.width / scale, height: scroll.bounds.height / scale)
                let rect = CGRect(x: point.x - size.width / 2, y: point.y - size.height / 2, width: size.width, height: size.height)
                scroll.zoom(to: rect, animated: true)
            }
        }

        @objc func panned(_ gesture: UIPanGestureRecognizer) {
            guard gesture.state == .ended, let view = gesture.view else { return }
            let t = gesture.translation(in: view)
            let v = gesture.velocity(in: view)
            if t.y > 100 || v.y > 900 { parent.onDismiss() }
        }

        func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool {
            guard let pan = gesture as? UIPanGestureRecognizer, let view = pan.view as? UIScrollView else { return true }
            let v = pan.velocity(in: view)
            return view.zoomScale <= 1.01 && v.y > 0 && abs(v.y) > abs(v.x) * 1.5
        }

        func gestureRecognizer(_ a: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith b: UIGestureRecognizer) -> Bool { true }
    }
}

/// A scroll view that keeps its picture fitted to its bounds at 1x and centred while zoomed.
final class FittedScrollView: UIScrollView {
    let imageView = UIImageView()
    private var laidOut = CGSize.zero

    override func layoutSubviews() {
        super.layoutSubviews()
        if bounds.size != laidOut, zoomScale == 1 {
            laidOut = bounds.size
            imageView.frame = CGRect(origin: .zero, size: bounds.size)
            contentSize = bounds.size
        }
        centre()
    }

    func centre() {
        var frame = imageView.frame
        frame.origin.x = max(0, (bounds.width - frame.width) / 2)
        frame.origin.y = max(0, (bounds.height - frame.height) / 2)
        imageView.frame = frame
    }
}
