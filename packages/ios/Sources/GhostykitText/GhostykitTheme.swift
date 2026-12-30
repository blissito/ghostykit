import SwiftUI

/// Cómo se ve el texto del agente. Cada app pone lo suyo una vez: `.environment(\.ghostykitTheme, .init(ink: …))`.
/// Aquí no hay marca: los valores de fábrica son los del sistema.
public struct GhostykitTheme: Equatable {
    public enum Face: Hashable, Sendable {
        case system(Font.Design), custom(String)
        func font(_ size: CGFloat, _ weight: Font.Weight = .regular) -> Font {
            switch self {
            case .system(let d): .system(size: size, weight: weight, design: d)
            case .custom(let n): .custom(n, size: size).weight(weight)
            }
        }
    }
    /// El texto, lo que acompaña y lo más tenue.
    public var ink, inkMuted, inkFaint: Color
    /// Ligas y acentos.
    public var accent: Color
    /// Fondo de tarjetas (código, tablas) y del código dentro de un renglón.
    public var fill, codeFill: Color
    public var line: Color
    public var face: Face
    public var size: CGFloat
    /// Aire entre renglones (en `em`) y entre párrafos (en puntos).
    public var leading, gap: CGFloat
    public var radius: CGFloat
    /// Qué imágenes de una respuesta se bajan. De fábrica, ninguna: una dirección escrita por un modelo puede servir para sacar
    /// datos del teléfono, así que la app dice cuáles son de fiar.
    public var images: @Sendable (URL) -> Bool

    public init(ink: Color = .primary, inkMuted: Color = .secondary, inkFaint: Color = .secondary, accent: Color = .accentColor,
                fill: Color = .gray.opacity(0.12), codeFill: Color = .gray.opacity(0.18), line: Color = .gray.opacity(0.25),
                face: Face = .system(.default), size: CGFloat = 16.5, leading: CGFloat = 0.25, gap: CGFloat = 20, radius: CGFloat = 12,
                images: @escaping @Sendable (URL) -> Bool = { _ in false }) {
        self.ink = ink; self.inkMuted = inkMuted; self.inkFaint = inkFaint; self.accent = accent; self.fill = fill; self.codeFill = codeFill
        self.line = line; self.face = face; self.size = size; self.leading = leading; self.gap = gap; self.radius = radius; self.images = images
    }

    public static func == (a: Self, b: Self) -> Bool {
        a.ink == b.ink && a.inkMuted == b.inkMuted && a.inkFaint == b.inkFaint && a.accent == b.accent && a.fill == b.fill && a.codeFill == b.codeFill
            && a.line == b.line && a.face == b.face && a.size == b.size && a.leading == b.leading && a.gap == b.gap && a.radius == b.radius
    }
}

private struct ThemeKey: EnvironmentKey { static let defaultValue = GhostykitTheme() }
private struct ImageTapKey: EnvironmentKey { static let defaultValue: (@MainActor (URL) -> Void)? = nil }
extension EnvironmentValues {
    public var ghostykitTheme: GhostykitTheme { get { self[ThemeKey.self] } set { self[ThemeKey.self] = newValue } }
    /// Tocar una imagen de la respuesta (abrirla en grande). Sin esto no se puede tocar.
    public var ghostykitImageTap: (@MainActor (URL) -> Void)? { get { self[ImageTapKey.self] } set { self[ImageTapKey.self] = newValue } }
}
