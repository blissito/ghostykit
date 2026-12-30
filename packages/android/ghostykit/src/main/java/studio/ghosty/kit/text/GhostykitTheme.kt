package studio.ghosty.kit.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Los colores de lo que pinta el paquete. De origen son neutros: la app pone los suyos. */
@Immutable
data class GhostykitColors(
    val ink: Color = Color(0xFF1C1C1E),
    /** Texto secundario: encabezados de tabla, citas, iconos. */
    val inkSoft: Color = Color(0xFF6B6B70),
    val link: Color = Color(0xFF2F6FDE),
    /** Relleno hundido: código y encabezado de tabla. */
    val fill: Color = Color(0xFFF1F1F3),
    val line: Color = Color(0x1F000000),
) {
    companion object {
        val Dark = GhostykitColors(ink = Color(0xFFF2F2F4), inkSoft = Color(0xFFA0A0A8), link = Color(0xFF8AB4FF), fill = Color(0xFF26262B), line = Color(0x24FFFFFF))
    }
}

/** La letra. En sp: respeta la escala de letra del sistema. */
@Immutable
data class GhostykitTypography(
    val body: TextStyle = TextStyle(fontSize = 16.5.sp, lineHeight = 24.sp),
    /** `null` = la misma de [body]. */
    val headingFamily: FontFamily? = null,
    val headingWeight: FontWeight = FontWeight.SemiBold,
    /** Tablas y rótulos chicos. `null` = la misma de [body]. */
    val labelFamily: FontFamily? = null,
    val codeFamily: FontFamily = FontFamily.Monospace,
    /** El aire entre bloques (párrafos, listas, código, tablas). */
    val blockSpacing: Dp = 20.dp,
)

@Immutable
data class GhostykitRadii(val block: Dp = 12.dp, val control: Dp = 8.dp)

/** Lo que dice el paquete (también para el lector de pantalla). */
@Immutable
data class GhostykitLabels(
    val copyCode: String = "Copiar código",
    val copyTable: String = "Copiar tabla",
    val copied: String = "Copiado",
    val exportTable: String = "Exportar tabla",
    val done: String = "Hecho",
    val pending: String = "Pendiente",
    val image: String = "Imagen",
    val openImage: String = "Abrir imagen",
    val imageFailed: String = "No pude cargar la imagen",
) {
    companion object {
        val English = GhostykitLabels("Copy code", "Copy table", "Copied", "Export table", "Done", "To do", "Image", "Open image", "Couldn't load the image")
    }
}

@Immutable
data class GhostykitStyle(
    val colors: GhostykitColors = GhostykitColors(),
    val typography: GhostykitTypography = GhostykitTypography(),
    val radii: GhostykitRadii = GhostykitRadii(),
    val labels: GhostykitLabels = GhostykitLabels(),
    /** Qué direcciones de imagen son de fiar. De fábrica ninguna: bajar una le avisa a quien la puso. La que no pasa enseña su texto y no se pide. */
    val images: (String) -> Boolean = NoImages,
)

private val NoImages: (String) -> Boolean = { false }

val LocalGhostykitStyle = staticCompositionLocalOf { GhostykitStyle() }

/** El tema va por fuera: envuelve la app (o sólo la plática) con el suyo. */
@Composable
fun GhostykitTheme(
    colors: GhostykitColors = GhostykitTheme.style.colors,
    typography: GhostykitTypography = GhostykitTheme.style.typography,
    radii: GhostykitRadii = GhostykitTheme.style.radii,
    labels: GhostykitLabels = GhostykitTheme.style.labels,
    images: (String) -> Boolean = GhostykitTheme.style.images,
    content: @Composable () -> Unit,
) = CompositionLocalProvider(LocalGhostykitStyle provides GhostykitStyle(colors, typography, radii, labels, images), content = content)

object GhostykitTheme {
    val style: GhostykitStyle @Composable @ReadOnlyComposable get() = LocalGhostykitStyle.current
}
