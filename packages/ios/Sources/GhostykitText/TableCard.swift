import SwiftUI

/// Una tabla de la respuesta: hasta tres columnas a lo ancho; con más, se recorre de lado. Se arma de las FILAS para poder copiarla.
struct TableCard: View {
    let rows: [[String]]
    let theme: GhostykitTheme
    @State private var all = false
    @State private var copied = false
    /// Más de esto se pliega; copiar lleva todas.
    private static let shown = 10
    private var lines: [[String]] { Array(rows.dropFirst()) }
    private var columns: Int { rows.map(\.count).max() ?? 0 }
    private var wide: Bool { columns <= 3 }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if wide { grid } else { ScrollView(.horizontal, showsIndicators: false) { grid } }
            HStack(spacing: 16) {
                if lines.count > Self.shown { Button(all ? "Ver menos" : "Ver las \(lines.count) filas") { withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) { all.toggle() } } }
                Button(copied ? "Copiada" : "Copiar") { copy(Tabular.tsv(rows)); copied = true }
            }
            .buttonStyle(.plain).font(theme.face.font(13, .semibold)).foregroundStyle(theme.accent)
            .padding(.horizontal, 12).frame(minHeight: 44).frame(maxWidth: .infinity, alignment: .leading)
            .overlay(alignment: .top) { theme.line.frame(height: 1) }
        }
        .background(theme.fill, in: RoundedRectangle(cornerRadius: theme.radius, style: .continuous))
        .task(id: copied) { if copied { try? await Task.sleep(for: .seconds(1.6)); copied = false } }
        .accessibilityElement(children: .contain)
    }

    private func copy(_ s: String) {
        #if canImport(UIKit)
        UIPasteboard.general.string = s
        #else
        NSPasteboard.general.clearContents(); NSPasteboard.general.setString(s, forType: .string)
        #endif
    }

    private var grid: some View {
        VStack(alignment: .leading, spacing: 0) {
            row(rows.first ?? [], head: true)
            ForEach(Array((all ? lines : Array(lines.prefix(Self.shown))).enumerated()), id: \.offset) { _, r in
                row(r, head: false).overlay(alignment: .top) { theme.line.frame(height: 1) }
            }
        }
    }

    @ViewBuilder private func row(_ cells: [String], head: Bool) -> some View {
        let all = ForEach(0..<columns, id: \.self) { i in cell(i < cells.count ? cells[i] : "", i, head) }
        Group {
            if wide { WeightedRow(weights: columns == 3 ? [1.4, 1, 0.9] : columns == 2 ? [1.3, 1] : [1], spacing: 10) { all } }
            else { HStack(alignment: .top, spacing: 10) { ForEach(0..<columns, id: \.self) { i in cell(i < cells.count ? cells[i] : "", i, head).frame(width: i == 0 ? 132 : 108, alignment: .leading) } } }
        }
        .padding(.horizontal, 12).padding(.vertical, 10)
    }

    private func cell(_ text: String, _ i: Int, _ head: Bool) -> some View {
        Text(text).font(theme.face.font(head ? 12 : 13.5, head || i == 0 ? .semibold : .regular).monospacedDigit())
            .foregroundStyle(head ? theme.inkFaint : i > 1 && i == columns - 1 ? theme.inkMuted : theme.ink)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// Columnas a fracciones del ancho, como `grid-template-columns: 1.4fr 1fr .9fr`.
private struct WeightedRow: Layout {
    let weights: [CGFloat]
    let spacing: CGFloat

    private func widths(_ total: CGFloat, _ n: Int) -> [CGFloat] {
        let p = (0..<n).map { $0 < weights.count ? weights[$0] : 1 }
        let sum = max(p.reduce(0, +), 0.001)
        let free = max(0, total - spacing * CGFloat(max(0, n - 1)))
        return p.map { free * $0 / sum }
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let total = proposal.width ?? 320
        let w = widths(total, subviews.count)
        let height = subviews.indices.map {
            subviews[$0].sizeThatFits(ProposedViewSize(width: w[$0], height: nil)).height
        }.max() ?? 0
        return CGSize(width: total, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let w = widths(bounds.width, subviews.count)
        var x = bounds.minX
        for (i, s) in subviews.enumerated() {
            s.place(at: CGPoint(x: x, y: bounds.minY), anchor: .topLeading,
                    proposal: ProposedViewSize(width: w[i], height: nil))
            x += w[i] + spacing
        }
    }
}

enum Tabular {
    /// Una tabla GFM (`| a | b |`) a rows. Salta la línea de `---` y limpia el markdown
    /// en línea de cada celda (negritas, código, enlaces): en la tarjeta y al copiar
    /// lo que importa es el texto.
    static func rows(_ md: String) -> [[String]] {
        var rows: [[String]] = []
        for line in md.components(separatedBy: .newlines) {
            var l = line.trimmingCharacters(in: .whitespaces)
            guard l.hasPrefix("|") || l.contains("|") else { continue }
            if l.hasPrefix("|") { l.removeFirst() }
            if l.hasSuffix("|") && !l.hasSuffix("\\|") { l.removeLast() }
            let cells = split(l).map { clean($0.trimmingCharacters(in: .whitespaces)) }
            // La línea de alineción: sólo guiones, dos puntos y espacios.
            if cells.allSatisfy({ !$0.isEmpty && $0.allSatisfy { "-: ".contains($0) } }) { continue }
            rows.append(cells)
        }
        return rows
    }

    /// Parte por `|` respetando `\|`.
    private static func split(_ l: String) -> [String] {
        var cells: [String] = []
        var now = ""
        var escaped = false
        for c in l {
            if escaped { now.append(c); escaped = false; continue }
            if c == "\\" { escaped = true; continue }
            if c == "|" { cells.append(now); now = ""; continue }
            now.append(c)
        }
        cells.append(now)
        return cells
    }

    static func clean(_ s: String) -> String {
        var t = s
        // [texto](url) → texto
        while let a = t.range(of: "["), let m = t.range(of: "](", range: a.upperBound..<t.endIndex),
              let c = t.range(of: ")", range: m.upperBound..<t.endIndex) {
            t.replaceSubrange(a.lowerBound..<c.upperBound, with: t[a.upperBound..<m.lowerBound])
        }
        for mark in ["**", "__", "`", "~~"] { t = t.replacingOccurrences(of: mark, with: "") }
        return t.replacingOccurrences(of: "<br>", with: " ")
    }

    /// Para pegar en una hoja de cálculo.
    static func tsv(_ rows: [[String]]) -> String { rows.map { $0.map { $0.replacingOccurrences(of: "\t", with: " ") }.joined(separator: "\t") }.joined(separator: "\n") }
}
