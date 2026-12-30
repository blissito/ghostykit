import MarkdownUI
import SwiftUI

/// Markdown completo (títulos, listas, código, tablas, citas) con swift-markdown-ui, partido en bloques: mientras una respuesta se
/// escribe, sólo se vuelve a pintar el bloque que cambia.
public struct MarkdownText: View {
    let markdown: String
    /// Respuesta que se está escribiendo (`PacedText`). `nil` = texto quieto.
    var fades: Fades?
    var selectable = true
    @Environment(\.ghostykitTheme) private var given
    /// La letra crece con el tamaño de texto del teléfono, como el resto de la app.
    @ScaledMetric(relativeTo: .body) private var unit = 1.0
    private var theme: GhostykitTheme { var t = given; t.size *= unit; return t }

    public init(_ markdown: String) { self.markdown = markdown }
    init(_ markdown: String, fades: Fades?, selectable: Bool) { self.markdown = markdown; self.fades = fades; self.selectable = selectable }

    /// Saca cada imagen a su PROPIO párrafo: dentro de un texto se compone como letra y no se puede acotar ni tocar.
    static func imagesApart(_ text: String) -> String {
        guard text.contains("![") else { return text }
        var out = ""
        var rest = Substring(text)
        while let open = rest.range(of: "![") {
            guard let mid = rest.range(of: "](", range: open.upperBound..<rest.endIndex),
                  let close = rest.range(of: ")", range: mid.upperBound..<rest.endIndex) else { break }
            let before = rest[rest.startIndex..<open.lowerBound]
            out += before.trimmingCharacters(in: .whitespaces)
            if !before.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { out += "\n\n" }
            out += rest[open.lowerBound..<close.upperBound] + "\n\n"
            rest = rest[close.upperBound...]
        }
        return out + rest
    }

    private static func isItem(_ s: String) -> Bool {
        let l = s.trimmingCharacters(in: .whitespaces)
        return l.hasPrefix("- ") || l.hasPrefix("* ") || l.hasPrefix("+ ") || isNumbered(l)
    }
    /// `12. ` o `12) `, sin expresión regular: corre en cada cuadro.
    private static func isNumbered(_ l: String) -> Bool {
        let d = l.prefix { $0.isASCII && $0.isNumber }
        guard !d.isEmpty else { return false }
        let r = l.dropFirst(d.count)
        return (r.first == "." || r.first == ")") && r.dropFirst().first?.isWhitespace == true
    }

    /// Parte el Markdown en BLOQUES de primer nivel.
    ///
    /// ⚠️ No es partir por `\n\n`: dentro de un bloque de código las líneas en blanco son código, y una lista con aire entre sus puntos
    /// es UNA lista (partirla renumeraba cada punto desde 1). Un cerco (```) abierto mantiene todo junto hasta que cierra.
    static func blocks(_ text: String) -> [String] {
        var out: [String] = []
        var now: [String] = []
        var fenced = false
        func close() {
            let b = now.joined(separator: "\n").trimmingCharacters(in: .newlines)
            if !b.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { out.append(b) }
            now = []
        }
        for line in text.components(separatedBy: "\n") {
            if line.trimmingCharacters(in: .whitespaces).hasPrefix("```") {
                fenced.toggle()
                now.append(line)
                if !fenced { close() }
                continue
            }
            if fenced { now.append(line); continue }
            if line.trimmingCharacters(in: .whitespaces).isEmpty { close(); continue }
            if now.isEmpty, isItem(line), let last = out.last, isItem(last), kind(last) == kind(line) { now = [out.removeLast(), ""] }
            now.append(line)
        }
        if fenced { now.append("```") }   // cerco a medias: todavía no llega el que cierra
        close()
        return out
    }

    /// Un bloque con su id ESTABLE: su posición y su clase. Sólo es «otro» si cambia de sitio o de clase.
    private struct Piece: Identifiable {
        let i: Int
        let text: String
        let kind: Character
        /// Letra donde empieza y donde acaba.
        let start, end: Int
        var id: String { "\(i)-\(kind)" }
    }

    static func kind(_ b: String) -> Character {
        let l = b.trimmingCharacters(in: .whitespaces)
        if l.hasPrefix("```") { return "c" }
        if l.hasPrefix("|") { return "t" }
        if l.hasPrefix(">") { return "q" }
        if l.hasPrefix("#") { return "h" }
        if isNumbered(l) { return "n" }
        if isItem(l) { return "l" }
        if l.hasPrefix("![") { return "i" }
        return "p"
    }

    /// Una tabla que apenas empieza: sin su renglón de guiones se vería con las barras crudas. Espera a tenerlo.
    static func isHalfTable(_ b: String) -> Bool {
        kind(b) == "t" && !b.split(separator: "\n").dropFirst().contains { l in l.contains("-") && l.allSatisfy { "|-: ".contains($0) } && l.filter { $0 == "|" }.count >= (b.prefix { $0 != "\n" }).filter { $0 == "|" }.count }
    }

    private func pieces() -> [Piece] {
        let t = Self.imagesApart(markdown)
        var from = t.startIndex
        var last = 0
        return Self.blocks(t).enumerated().map { i, b in
            var a = last, z = last + b.count
            if let r = t.range(of: b, range: from..<t.endIndex) {
                a = t.distance(from: t.startIndex, to: r.lowerBound)
                z = t.distance(from: t.startIndex, to: r.upperBound)
                from = r.upperBound
            }
            last = z
            return Piece(i: i, text: b, kind: Self.kind(b), start: a, end: z)
        }
    }

    public var body: some View {
        let theme = theme
        VStack(alignment: .leading, spacing: theme.gap) {
            ForEach(fades == nil ? pieces() : pieces().filter { !Self.isHalfTable($0.text) }) { p in
                if let fades, p.kind == "p" || p.kind == "h" {
                    // Sólo recibe los tramos que caen en él (y el que venía de antes y lo cruza): un bloque ya firme recibe siempre lo
                    // mismo y no se vuelve a pintar en cada cuadro.
                    let before = fades.recent.last { $0.start < p.start }
                    let own = (before.map { [$0] } ?? []) + fades.recent.filter { $0.start >= p.start && $0.start < p.end }
                    Block(text: p.text, theme: theme, selectable: selectable, sweep: Sweep(end: p.end, recent: own, now: own.isEmpty ? 0 : fades.now)).equatable()
                } else {
                    Block(text: p.text, theme: theme, selectable: selectable, sweep: nil).equatable().modifier(SoftEntry(on: fades != nil))
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct Sweep: Equatable { let end: Int; let recent: [Chunk]; let now: Double }

/// UN bloque. ⚠️ `Markdown(texto)` se analiza al construirse y la respuesta viva se rehace en cada cuadro del fade: aparte y comparable,
/// un bloque que no cambió no vuelve a construirse. Sin esto, una respuesta larga baja la app a 20 cuadros por segundo.
private struct Block: View, Equatable {
    let text: String
    let theme: GhostykitTheme
    let selectable: Bool
    let sweep: Sweep?
    @Environment(\.ghostykitImageTap) private var tap

    static func == (a: Self, b: Self) -> Bool { a.text == b.text && a.selectable == b.selectable && a.sweep == b.sweep && a.theme == b.theme }

    var body: some View {
        if let sweep, #available(iOS 18.0, macOS 15.0, *) {
            paint.textRenderer(SweepRenderer(end: sweep.end, recent: sweep.recent, now: sweep.now))
        } else {
            paint
        }
    }

    @ViewBuilder private var paint: some View {
        let md = Markdown(text)
            .markdownTheme(ThemeCache.of(theme))
            .markdownTextStyle {
                FontFamily(theme.face.family)
                FontSize(theme.size)
                ForegroundColor(theme.ink)
            }
            // Los dos caminos de MarkdownUI: la imagen sola en su párrafo y la que va dentro de un texto. Sin acotarlas salen a su
            // tamaño real y desbordan la pantalla.
            .markdownImageProvider(BoundedImage(theme: theme, tap: tap))
            .markdownInlineImageProvider(BoundedInlineImage(allow: theme.images))
        if selectable { md.textSelection(.enabled) } else { md.textSelection(.disabled) }
    }
}

extension GhostykitTheme.Face {
    var family: FontProperties.Family { switch self { case .system(let d): .system(d); case .custom(let n): .custom(n) } }
}

/// El tema de MarkdownUI, armado UNA vez por tema: es igual siempre y se pide en cada bloque.
@MainActor private enum ThemeCache {
    static var last: (GhostykitTheme, MarkdownUI.Theme)?
    static func of(_ t: GhostykitTheme) -> MarkdownUI.Theme {
        if let last, last.0 == t { return last.1 }
        let made = tables(blocks(headings(inline(MarkdownUI.Theme(), t)), t), t)
        last = (t, made)
        return made
    }

    // Por pasos y no encadenado: con todo junto el verificador de tipos de Swift se rinde.
    private static func inline(_ m: MarkdownUI.Theme, _ t: GhostykitTheme) -> MarkdownUI.Theme {
        m.text { ForegroundColor(t.ink) }
            .code {
                FontFamily(.system(.monospaced))
                FontFamilyVariant(.monospaced)
                FontSize(.em(0.87))
                BackgroundColor(t.codeFill)
            }
            .strong { FontWeight(.semibold) }
            .link { ForegroundColor(t.accent) }
    }

    private static func headings(_ m: MarkdownUI.Theme) -> MarkdownUI.Theme {
        m.heading1 { c in c.label.markdownMargin(top: 6, bottom: 4).markdownTextStyle { FontSize(.em(1.33)); FontWeight(.semibold) } }
            .heading2 { c in c.label.markdownMargin(top: 6, bottom: 4).markdownTextStyle { FontSize(.em(1.2)); FontWeight(.semibold) } }
            .heading3 { c in c.label.markdownMargin(top: 4, bottom: 2).markdownTextStyle { FontSize(.em(1.07)); FontWeight(.semibold) } }
    }

    private static func blocks(_ m: MarkdownUI.Theme, _ t: GhostykitTheme) -> MarkdownUI.Theme {
        m.paragraph { c in c.label.relativeLineSpacing(.em(t.leading)).markdownMargin(top: 0, bottom: 0) }
            .listItem { c in
                // `fixedSize`: que pida su alto completo; si no, un punto largo se cortaba con «…».
                c.label.relativeLineSpacing(.em(t.leading)).markdownMargin(top: 6).fixedSize(horizontal: false, vertical: true)
            }
            .bulletedListMarker { _ in Circle().fill(t.ink).frame(width: 5, height: 5).relativeFrame(minWidth: .em(1.1), alignment: .leading) }
            .blockquote { c in
                HStack(alignment: .top, spacing: 11) {
                    RoundedRectangle(cornerRadius: 2).fill(t.accent.opacity(0.5)).frame(width: 3)
                    c.label.markdownTextStyle { FontStyle(.italic); ForegroundColor(t.inkMuted) }
                }
                .fixedSize(horizontal: false, vertical: true)
            }
            .codeBlock { c in code(c, t) }
            .thematicBreak { Divider().overlay(t.line).markdownMargin(top: 8, bottom: 8) }
    }

    private static func code(_ c: CodeBlockConfiguration, _ t: GhostykitTheme) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            if let l = c.language, !l.isEmpty { Text(l).font(.system(size: 11, weight: .semibold)).foregroundStyle(t.inkFaint).padding(.horizontal, 12).padding(.top, 8) }
            // Se recorre de lado por su cuenta: una línea larga no ensancha la plática.
            ScrollView(.horizontal, showsIndicators: false) { c.label.fixedSize(horizontal: true, vertical: false).padding(.horizontal, 12).padding(.vertical, 10) }
                .markdownTextStyle { FontFamily(.system(.monospaced)); FontFamilyVariant(.monospaced); FontSize(.em(0.87)) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(t.fill)
        .clipShape(RoundedRectangle(cornerRadius: t.radius, style: .continuous))
        .markdownMargin(top: 6, bottom: 10)
    }

    private static func tables(_ m: MarkdownUI.Theme, _ t: GhostykitTheme) -> MarkdownUI.Theme {
        m.table { c in TableCard(rows: Tabular.rows(c.content.renderMarkdown()), theme: t).markdownMargin(top: 4, bottom: 10) }
    }
}
