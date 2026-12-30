import ImageIO
import MarkdownUI
import SwiftUI

/// La imagen sola en su párrafo: acotada y, si la app lo pide, se puede tocar. La que la app no autoriza no se baja.
struct BoundedImage: ImageProvider {
    let theme: GhostykitTheme
    let tap: (@MainActor (URL) -> Void)?
    @ViewBuilder func makeImage(url: URL?) -> some View {
        if let url, theme.images(url) {
            AsyncImage(url: url) { p in
                if let i = p.image {
                    i.resizable().scaledToFit().frame(maxWidth: 250, maxHeight: 250, alignment: .leading).clipShape(RoundedRectangle(cornerRadius: theme.radius, style: .continuous))
                        .contentShape(Rectangle()).onTapGesture { MainActor.assumeIsolated { tap?(url) } }
                } else if p.error != nil {
                    // Se dice: una imagen que no cargó parece un hueco del diseño.
                    Label("No pude cargar la imagen", systemImage: "photo").font(theme.face.font(13)).foregroundStyle(theme.inkFaint)
                } else {
                    RoundedRectangle(cornerRadius: theme.radius, style: .continuous).fill(theme.fill).frame(width: 250, height: 140).overlay { ProgressView().controlSize(.small) }
                }
            }
        }
    }
}

/// La que va DENTRO de un texto. Se compone como letra, así que su tamaño se arregla en los píxeles.
struct BoundedInlineImage: InlineImageProvider {
    let allow: @Sendable (URL) -> Bool
    func image(with url: URL, label: String) async throws -> Image {
        guard allow(url) else { throw URLError(.cancelled) }
        let (d, _) = try await URLSession.shared.data(from: url)
        let small: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceThumbnailMaxPixelSize: 750]
        guard let s = CGImageSourceCreateWithData(d as CFData, nil), let i = CGImageSourceCreateThumbnailAtIndex(s, 0, small as CFDictionary) else { throw URLError(.cannotDecodeContentData) }
        return Image(decorative: i, scale: 3)
    }
}
