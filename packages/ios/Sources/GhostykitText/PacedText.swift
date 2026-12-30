import SwiftUI

// El texto del agente entrando parejo aunque la red llegue a ráfagas: lo recibido se guarda y se suelta en TRAMOS de ~20 letras
// cortados en límite de palabra, uno cada ~130 ms. Cada tramo entra con opacidad 0→1 lineal de 400 ms y los tramos se solapan: de
// ahí la ola. Nada de desenfoque ni desplazamiento. Lo ya revelado no se vuelve a animar.

/// Un tramo ya soltado que todavía está entrando: dónde empieza (en letras del texto fuente) y cuándo se soltó.
struct Chunk: Equatable, Sendable {
    let start: Int
    let at: Double
}

/// Lo que el Markdown necesita para pintar los fades por tramo.
struct Fades: Equatable {
    var recent: [Chunk]
    var now: Double
    static let duration = 0.4
}

/// Una respuesta del agente, al ritmo.
public struct PacedText: View {
    public enum Mode: Equatable, Sendable {
        /// Ya estaba (historial): entera, sin animar.
        case still
        /// Se está escribiendo. Si pasa a `still`, lo que falte entra de una, con un solo fade.
        case live
        /// Ya está completa pero acaba de llegar: se suelta al mismo ritmo hasta el final. Para servidores que mandan la respuesta
        /// en una pieza.
        case arriving
    }

    /// El id del mensaje: con él se recuerda lo ya soltado si la vista se rehace a media respuesta.
    let id: String
    let text: String
    let mode: Mode

    public init(id: String, text: String, mode: Mode) { self.id = id; self.text = text; self.mode = mode }

    @Environment(\.accessibilityReduceMotion) private var calm
    /// Letras ya soltadas. `nil` = no se anima.
    @State private var released: Int?
    @State private var recent: [Chunk] = []
    @State private var now: Double = 0
    @State private var last: Double = 0

    private struct Key: Equatable { let count: Int; let mode: Mode }

    static let letters = 20
    static let interval = 0.13
    /// Sin texto nuevo por este rato, lo que falte se suelta completo.
    static let quiet = 0.6

    public var body: some View {
        Group {
            if let released {
                MarkdownText(String(text.prefix(released)), fades: Fades(recent: recent, now: now),
                             // Mientras entra no se selecciona: la capa de selección puede pintar el `Text` por su camino.
                             selectable: mode != .live && released >= text.count && recent.isEmpty)
            } else {
                MarkdownText(text)
            }
        }
        .onAppear {
            guard released == nil, mode != .still, !calm else { return }
            // Lo que ya se soltó antes de que la vista se rehiciera NO se vuelve a revelar.
            let known = Memory.released[id] ?? 0
            if mode == .arriving, known >= text.count { return }
            released = min(text.count, known)
        }
        .task(id: Key(count: text.count, mode: mode)) { await advance() }
    }

    /// El final del siguiente tramo desde `from`: ~20 letras cortadas en el primer límite de palabra después (con el espacio que
    /// sigue). `nil` si todavía no hay una palabra COMPLETA que soltar: mientras se escribe (`open`), la última puede venir a medias.
    static func end(_ c: [Character], from: Int, open: Bool) -> Int? {
        guard from < c.count else { return nil }
        var i = from
        var boundary: Int?
        while i < c.count {
            while i < c.count, c[i].isWhitespace { i += 1 }
            while i < c.count, !c[i].isWhitespace { i += 1 }
            if i >= c.count { break }
            // Sin pasar de un salto de línea, que abre bloque.
            while i < c.count, c[i].isWhitespace, c[i] != "\n" { i += 1 }
            boundary = i
            if i - from >= letters { return i }
        }
        return open ? boundary : c.count
    }

    private func advance() async {
        guard released != nil else { return }
        let c = Array(text)
        if mode == .still, let s = released, s < c.count {
            let t = Date().timeIntervalSinceReferenceDate
            recent = recent.filter { t - $0.at < Fades.duration } + [Chunk(start: s, at: t)]
            released = c.count
            last = t
        }
        // La tarea se rehace cada vez que crece el texto: su arranque es el último cambio. Si se queda quieto (el agente se puso a
        // trabajar), la última palabra se suelta aunque no la siga un espacio.
        let changed = Date().timeIntervalSinceReferenceDate
        while !Task.isCancelled {
            guard var s = released else { return }
            let t = Date().timeIntervalSinceReferenceDate
            let behind = c.count - s
            // Muy atrasado: tramos más seguidos, en proporción.
            let every = behind > 300 ? max(0.03, Self.interval * 300 / Double(behind)) : Self.interval
            var fresh: [Chunk] = []
            let quiet = mode == .live && t - changed > Self.quiet && s < c.count
            if t - last >= every, let end = quiet ? c.count : Self.end(c, from: s, open: mode == .live), end > s {
                fresh.append(Chunk(start: s, at: t))
                s = end
                last = t
            }
            let alive = recent.filter { t - $0.at < Fades.duration } + fresh
            if s != released { released = s }
            if alive != recent { recent = alive }
            now = t
            Memory.keep(id, mode == .still ? nil : s)
            // Todo soltado y sin fade en curso: se duerme hasta que llegue más texto.
            if s >= c.count, alive.isEmpty { return }
            try? await Task.sleep(for: .milliseconds(16))
        }
    }
}

/// Lo soltado de cada respuesta, por id: sobrevive a que la vista se rehaga.
@MainActor private enum Memory {
    static var released: [String: Int] = [:]
    static func keep(_ id: String, _ n: Int?) {
        if n != nil, released[id] == nil, released.count > 400 { released.removeAll() }
        if released[id] != n { released[id] = n }
    }
}

/// Entrada de un bloque que no es prosa (lista, código, tabla) en una respuesta que se escribe: sólo opacidad. No mueve nada.
struct SoftEntry: ViewModifier {
    let on: Bool
    @State private var visible = false
    func body(content: Content) -> some View {
        content.opacity(!on || visible ? 1 : 0).onAppear {
            guard on, !visible else { return }
            withAnimation(.linear(duration: Fades.duration)) { visible = true }
        }
    }
}

/// El fade por tramo: a cada glifo le toca el tramo en el que cae y su opacidad es `(ahora − cuándo se soltó) / 400 ms`.
///
/// ⚠️ El renderer numera GLIFOS y no letras del Markdown: la sintaxis (`**`, `` ` ``) no se pinta. Contando desde el FINAL del bloque
/// la diferencia sólo corre el fade una o dos letras: nunca esconde texto.
@available(iOS 18.0, macOS 15.0, *)
struct SweepRenderer: TextRenderer {
    /// Letra (en el texto fuente) donde acaba este bloque.
    var end: Int
    var recent: [Chunk]
    var now: Double

    func draw(layout: Text.Layout, in ctx: inout GraphicsContext) {
        guard !recent.isEmpty else {
            for line in layout { for run in line { for glyph in run { ctx.draw(glyph) } } }
            return
        }
        var total = 0
        for line in layout { for run in line { total += run.count } }
        var i = 0
        for line in layout {
            for run in line {
                for glyph in run {
                    let o = end - (total - i)
                    var alpha = 1.0
                    if let p = recent.last(where: { $0.start <= o }) { alpha = min(1, max(0, (now - p.at) / Fades.duration)) }
                    if alpha >= 0.999 {
                        ctx.draw(glyph)
                    } else if alpha > 0.001 {
                        var c = ctx
                        c.opacity = alpha
                        c.draw(glyph)
                    }
                    i += 1
                }
            }
        }
    }
}
