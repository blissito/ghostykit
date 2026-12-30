package studio.ghosty.kit.text

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle

/** Lo que la app decide de un Markdown. */
@Stable
class MarkdownActions(
    /** Abrir una liga; de origen, el navegador (sólo `https`, `http`, `mailto` y `tel`). */
    val onLink: ((String) -> Unit)? = null,
    /** Tocar una imagen. */
    val onImage: ((url: String, bitmap: Bitmap) -> Unit)? = null,
    /** De dónde salen las imágenes. `null` = no se baja nada: sólo se ve su texto alternativo. */
    val loadImage: (suspend (url: String) -> Bitmap?)? = ::loadMarkdownImage,
    /** Con él, las tablas llevan el botón de exportar. */
    val onExportTable: ((rows: List<List<String>>) -> Unit)? = null,
)

/**
 * El Markdown de un agente, pintado nativo.
 *
 * ⚠️ El texto se parte en BLOQUES (párrafos, listas, código, tablas) y cada bloque es su propio composable con identidad estable (su índice).
 * Mientras se escribe sólo cambia el último: los anteriores reciben el mismo `String` y Compose se los salta.
 *
 * Con [reveal] (la respuesta que se está escribiendo) se pinta sólo lo ya soltado y cada tramo funde con su reloj; sin él, todo de una: al
 * abrir una plática guardada nada se anima.
 *
 * @param writing todavía llega texto: la última palabra espera a estar completa.
 * @param selectable mantener presionado selecciona texto; apágalo si ese gesto ya abre un menú de la app.
 * @param fillWidth ocupa todo el ancho; apagado, mide lo que mide el texto (una burbuja).
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    reveal: PacedReveal? = null,
    writing: Boolean = false,
    selectable: Boolean = true,
    fillWidth: Boolean = true,
    actions: MarkdownActions = DefaultActions,
) {
    val style = rememberMarkdownStyle(fillWidth, actions)
    if (reveal != null) DrivePacing(reveal, markdown, writing, replay = true)
    val shownText = if (reveal != null) markdown.take(reveal.released) else markdown
    val pacing = reveal != null && !reveal.isSettled(markdown.length)
    // En vivo cada tramo cambia el texto: no se guarda en el caché (lo llenaría de borradores).
    val blocks = remember(shownText) { if (pacing) splitMarkdownBlocks(shownText) else MarkdownCache.blocks(shownText) }
    // Dónde acaba cada bloque en el texto fuente: el fade por tramo se cuenta desde ahí.
    val ends = remember(shownText, blocks) { blockEnds(shownText, blocks) }
    // Los bloques que ya estaban al nacer la vista se quedan quietos; los que llegan después entran con el fade del tramo.
    val alreadyShown = remember { blocks.size }
    val content = @Composable {
        Column(style.wide(), verticalArrangement = Arrangement.spacedBy(style.spacing)) {
            blocks.forEachIndexed { index, block ->
                // Sin su renglón de guiones se verían las barras crudas: la tabla espera a tenerlo
                if (pacing && isHalfTable(block)) return@forEachIndexed
                key(index) {
                    MarkdownChunk(
                        markdown = block,
                        style = style,
                        fades = if (reveal != null) BlockFades(reveal, ends[index]) else null,
                        fadeIn = reveal != null && index >= alreadyShown,
                        cached = !pacing,
                    )
                }
            }
        }
    }
    if (selectable) SelectionContainer(modifier) { content() } else Box(modifier) { content() }
}

private val DefaultActions = MarkdownActions()

/** Los tramos de la respuesta y la letra (del texto fuente) donde acaba este bloque. */
@Stable
internal class BlockFades(val reveal: PacedReveal, val blockEnd: Int) {
    override fun equals(other: Any?) = other is BlockFades && other.reveal === reveal && other.blockEnd == blockEnd
    override fun hashCode() = 31 * System.identityHashCode(reveal) + blockEnd
}

/** El final de cada bloque en [source] (los bloques son trozos literales del texto, en orden). */
private fun blockEnds(source: String, blocks: List<String>): IntArray {
    val ends = IntArray(blocks.size)
    var from = 0
    blocks.forEachIndexed { i, block ->
        val at = source.indexOf(block, from)
        val end = if (at >= 0) at + block.length else (from + block.length).coerceAtMost(source.length)
        ends[i] = end
        from = end
    }
    return ends
}

/**
 * Parte en bloques: respeta las vallas ``` (un código con una
 * línea en blanco no se parte en dos) y mantiene juntos los elementos de una lista separados por
 * aire (si no, serían varias listas de un elemento con su propia viñeta).
 */
internal fun splitMarkdownBlocks(markdown: String): List<String> {
    val blocks = ArrayList<String>()
    val current = StringBuilder()
    var inCode = false
    var lastLine: String? = null
    // Viñetas o números, del último punto de primer nivel: dos listas de distinta clase no se pegan
    var kind: Char? = null

    fun close() {
        val text = current.toString().trim('\n', '\r')
        if (text.isNotBlank()) blocks += text
        current.setLength(0)
        lastLine = null
        kind = null
    }

    fun append(line: String) {
        if (current.isNotEmpty()) current.append('\n')
        current.append(line)
        if (line.isNotBlank()) lastLine = line
        if (line.firstOrNull()?.isWhitespace() == false) listKind(line)?.let { kind = it }
    }

    val lines = markdown.split('\n')
    for ((i, line) in lines.withIndex()) {
        val trimmed = line.trim()
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            inCode = !inCode
            append(line)
            if (!inCode) close()
            continue
        }
        if (!inCode && trimmed.isEmpty()) {
            // Aire entre dos elementos de lista: es la MISMA lista.
            var next: String? = null
            for (j in i + 1 until lines.size) if (lines[j].isNotBlank()) { next = lines[j]; break }
            if (isListLine(lastLine) && (next?.startsWith("  ") == true || listKind(next).let { it != null && (kind == null || it == kind) })) append(line) else close()
            continue
        }
        append(line)
    }
    close()
    return blocks
}

private fun isListLine(line: String?) = listKind(line) != null

/** `-` = viñeta, `1` = número, `null` = no es un punto de lista. */
private fun listKind(line: String?): Char? {
    val l = line?.trim().orEmpty()
    if (l.isEmpty()) return null
    if (l.startsWith("- ") || l.startsWith("* ") || l.startsWith("+ ")) return '-'
    val digits = l.takeWhile(Char::isDigit)
    if (digits.isEmpty()) return null
    val rest = l.substring(digits.length)
    return if (rest.startsWith(". ") || rest.startsWith(") ")) '1' else null
}

/** Una tabla que apenas empieza: todavía no llega completo su renglón de guiones. */
internal fun isHalfTable(block: String): Boolean {
    if (!block.trimStart().startsWith("|")) return false
    val lines = block.trim().split('\n')
    val bars = lines.first().count { it == '|' }
    return lines.drop(1).none { l -> '-' in l && l.all { it in "|-: " } && l.count { it == '|' } >= bars }
}

/**
 * Entrada de un bloque que no es prosa (lista, código, tabla) en una respuesta que se escribe:
 * sólo opacidad, 400 ms lineal, como los tramos. Sin desenfoque ni desplazamiento: no mueve el
 * layout. Se lee en la fase de capa: no recompone por fotograma.
 */
@Composable
internal fun AppearingBlock(animated: Boolean, style: MarkdownStyle, content: @Composable () -> Unit) {
    val still = rememberStill()
    val progress = remember { Animatable(if (animated && !still) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) progress.animateTo(1f, tween(PacedReveal.FADE_MILLIS.toInt(), easing = LinearEasing))
    }
    Box(style.wide().graphicsLayer { alpha = progress.value }) { content() }
}

/**
 * Prosa con el fade por tramo: a cada letra le toca el tramo en el que cae (por su posición en
 * el texto fuente, contada desde el FINAL del bloque) y su opacidad es
 * `(ahora − cuándo se soltó el tramo) / 400 ms`, lineal.
 *
 * ⚠️ El fade es una capa en la fase de DIBUJO sobre el layout ya medido: por cada tramo que
 * sigue fundiendo se borra `1 − alfa` de sus letras (`DstOut` con la silueta del rango). El
 * texto no se vuelve a medir ni a recomponer por fotograma, sólo se redibuja.
 *
 * El texto visible no trae la sintaxis (`**`, `` ` ``): contando desde el final, la diferencia
 * sólo corre el fade una o dos letras antes de una marca; nunca esconde texto.
 */
@Composable
internal fun FadingText(text: AnnotatedString, style: TextStyle, wide: Modifier, fades: BlockFades?) {
    if (fades == null) {
        InlineText(text, style, wide)
        return
    }
    val reveal = fades.reveal
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    InlineText(
        text = text,
        style = style,
        onTextLayout = { layout[0] = it },
        modifier = wide
            .graphicsLayer {
                compositingStrategy = if (fadingRanges(reveal, fades.blockEnd, text.length).isEmpty()) CompositingStrategy.Auto else CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                val result = layout[0] ?: return@drawWithContent
                val length = result.layoutInput.text.length
                for (range in fadingRanges(reveal, fades.blockEnd, length)) {
                    val alpha = reveal.alphaOf(range.chunk)
                    if (alpha >= 0.999f) continue
                    drawPath(
                        result.getPathForRange(range.start, range.end),
                        color = Color.Black.copy(alpha = 1f - alpha),
                        blendMode = BlendMode.DstOut,
                    )
                }
            },
    )
}

private class FadingRange(val start: Int, val end: Int, val chunk: RevealChunk)

/** Los rangos (en letras visibles del bloque) de los tramos que siguen fundiendo. */
private fun fadingRanges(reveal: PacedReveal, blockEnd: Int, length: Int): List<FadingRange> {
    val chunks = reveal.chunks
    if (chunks.isEmpty() || length == 0) return emptyList()
    val now = reveal.now
    val out = ArrayList<FadingRange>(2)
    chunks.forEachIndexed { i, chunk ->
        if (reveal.alphaOf(chunk, now) >= 0.999f) return@forEachIndexed
        val sourceEnd = chunks.getOrNull(i + 1)?.start ?: Int.MAX_VALUE
        // Letra fuente → letra visible, contando desde el final del bloque.
        val start = (chunk.start - blockEnd + length).coerceIn(0, length)
        val end = (sourceEnd.toLong() - blockEnd + length).coerceIn(0, length.toLong()).toInt()
        if (end > start) out += FadingRange(start, end, chunk)
    }
    return out
}
