#if os(iOS)
import SwiftUI

/// Mantener presionado y arrastrar dentro de algo que se recorre, para mover una cita en su propia rejilla. Con el reconocedor de UIKit,
/// una vez tomada, la página ya no se mueve; con `LongPressGesture.sequenced` de SwiftUI las dos cosas se pelean.
/// Para soltar en OTRO día de una lista basta `draggable`/`dropDestination` del sistema.
@available(iOS 18.0, *)
public struct LongPressDrag: UIGestureRecognizerRepresentable {
    let onBegan: (CGPoint) -> Void
    /// Cuánto se ha movido el dedo desde que tomó la cita.
    let onChanged: (CGSize) -> Void
    /// `true` = la soltó; `false` = se canceló y hay que regresarla.
    let onEnded: (Bool) -> Void

    public init(onBegan: @escaping (CGPoint) -> Void, onChanged: @escaping (CGSize) -> Void, onEnded: @escaping (Bool) -> Void) {
        self.onBegan = onBegan; self.onChanged = onChanged; self.onEnded = onEnded
    }

    public final class Coordinator { var start = CGPoint.zero }
    public func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }
    public func makeUIGestureRecognizer(context: Context) -> UILongPressGestureRecognizer {
        let g = UILongPressGestureRecognizer()
        g.minimumPressDuration = 0.35
        return g
    }
    public func handleUIGestureRecognizerAction(_ r: UILongPressGestureRecognizer, context: Context) {
        let p = r.location(in: r.view?.window)
        switch r.state {
        case .began: context.coordinator.start = p; onBegan(context.converter.localLocation)
        case .changed: onChanged(CGSize(width: p.x - context.coordinator.start.x, height: p.y - context.coordinator.start.y))
        case .ended: onEnded(true)
        case .cancelled, .failed: onEnded(false)
        default: break
        }
    }
}
#endif
