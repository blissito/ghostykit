import SwiftUI

/// Días, semanas o meses que se pasan con el dedo, con el paginado del sistema. `page` es un desplazamiento desde hoy; sólo se arman las
/// páginas a la vista. Cambiar `page` desde fuera (una flecha, «hoy») también se anima.
public struct Pager<Content: View>: View {
    @Binding var page: Int
    let range: ClosedRange<Int>
    let locked: Bool
    let animation: Animation
    @ViewBuilder let content: (Int) -> Content
    @State private var position: Int?

    /// `locked`: mientras se arrastra algo dentro de la página, para que no se pase la hoja.
    public init(page: Binding<Int>, range: ClosedRange<Int>, locked: Bool = false, animation: Animation = .spring(response: 0.38, dampingFraction: 0.86), @ViewBuilder content: @escaping (Int) -> Content) {
        _page = page; self.range = range; self.locked = locked; self.animation = animation; self.content = content
        _position = State(initialValue: page.wrappedValue)
    }

    public var body: some View {
        ScrollView(.horizontal) {
            LazyHStack(spacing: 0) { ForEach(Array(range), id: \.self) { i in content(i).containerRelativeFrame(.horizontal).id(i) } }.scrollTargetLayout()
        }
        .scrollTargetBehavior(.paging).scrollIndicators(.hidden).scrollDisabled(locked).scrollPosition(id: $position)
        .onChange(of: position) { _, new in if let new, new != page { page = new } }
        .onChange(of: page) { _, new in if position != new { withAnimation(animation) { position = new } } }
    }
}
