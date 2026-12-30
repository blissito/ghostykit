package studio.ghosty.kit.text

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Los pocos iconos del paquete, dibujados aquí: no arrastra una biblioteca de iconos. */
internal object Glyphs {
    val copy by lazy { of("M9 9h10a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2V10a1 1 0 0 1 1-1z", "M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1") }
    val check by lazy { of("M5 12.5l4.5 4.5L19 7.5") }
    val box by lazy { of(BOX) }
    val boxChecked by lazy { of(BOX, "M8 12.3l2.8 2.8L16.3 9.6") }
    val export by lazy { of("M12 15V3M7.5 7.5L12 3l4.500 4.500", "M4 14v5a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-5") }

    private const val BOX = "M6 3.500h12a2.500 2.500 0 0 1 2.500 2.500v12a2.500 2.500 0 0 1-2.500 2.500H6A2.500 2.500 0 0 1 3.500 18V6A2.500 2.500 0 0 1 6 3.500z"

    private fun of(vararg paths: String): ImageVector = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
        paths.forEach { addPath(addPathNodes(it), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) }
    }.build()
}

@Composable
internal fun Glyph(icon: ImageVector, label: String?, tint: Color, modifier: Modifier) = Image(icon, label, modifier, colorFilter = ColorFilter.tint(tint))
