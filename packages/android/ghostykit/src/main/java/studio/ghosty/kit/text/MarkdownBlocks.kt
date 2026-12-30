package studio.ghosty.kit.text

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as TextNode
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser
import java.util.IdentityHashMap

/** El tema, ya resuelto para pintar. */
@Immutable
internal data class MarkdownStyle(val body: TextStyle, val ink: Color, val theme: GhostykitStyle, val fill: Boolean, val actions: MarkdownActions) {
    val ink2 get() = theme.colors.inkSoft
    val link get() = theme.colors.link
    val spacing get() = theme.typography.blockSpacing
    /** Rótulos y tablas. */
    val label get() = body.copy(fontFamily = theme.typography.labelFamily ?: body.fontFamily)
    /** Código (en línea y en bloque): 0.87 em de la prosa. */
    val codeSize get() = body.fontSize * 0.87f

    fun heading(level: Int): TextStyle {
        val scale = when (level) { 1 -> 1.33f; 2 -> 1.2f; else -> 1.07f }
        return body.copy(
            fontFamily = theme.typography.headingFamily ?: body.fontFamily,
            fontWeight = theme.typography.headingWeight,
            fontSize = body.fontSize * scale,
            lineHeight = body.fontSize * scale * 1.3f,
        )
    }

    fun wide(): Modifier = if (fill) Modifier.fillMaxWidth() else Modifier
}

@Composable
internal fun rememberMarkdownStyle(fill: Boolean, actions: MarkdownActions): MarkdownStyle {
    val theme = GhostykitTheme.style
    return remember(theme, fill, actions) { MarkdownStyle(theme.typography.body.copy(color = theme.colors.ink), theme.colors.ink, theme, fill, actions) }
}

/**
 * Lo ya partido y parseado, compartido por proceso: al volver a una conversación las filas se crean de nuevo y sin esto todo el Markdown se
 * volvería a parsear en el hilo principal. Se llena fuera de él con [prewarmMarkdown]. Los árboles no se modifican después de parsear.
 */
internal object MarkdownCache {
    private val blocks = lruOf<String, List<String>>(96)
    private val chunks = lruOf<String, ParsedChunk>(768)

    fun blocks(markdown: String): List<String> =
        synchronized(blocks) { blocks[markdown] } ?: splitMarkdownBlocks(markdown).also { synchronized(blocks) { blocks[markdown] = it } }

    fun chunk(markdown: String): ParsedChunk =
        synchronized(chunks) { chunks[markdown] } ?: parseChunk(markdown).also { synchronized(chunks) { chunks[markdown] = it } }

    private fun <K, V> lruOf(max: Int) = object : LinkedHashMap<K, V>(max, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
    }
}

/** Parte y parsea respuestas en un hilo de fondo, para que pintarlas sea barato. Las últimas son las que se ven primero. */
fun prewarmMarkdown(texts: List<String>) {
    texts.asReversed().asSequence().filter(String::isNotBlank).take(24).forEach { text -> runCatching { MarkdownCache.blocks(text).forEach(MarkdownCache::chunk) } }
}

/** Un documento de un bloque ya parseado y las tareas (`- [x]`) que se le quitaron al texto. */
internal class ParsedChunk(val document: Node, val tasks: Map<ListItem, Boolean>)

private val parser: Parser = Parser.builder()
    .extensions(listOf(TablesExtension.create(), StrikethroughExtension.create()))
    .build()

internal fun parseChunk(markdown: String): ParsedChunk {
    val document = parser.parse(markdown)
    val tasks = IdentityHashMap<ListItem, Boolean>()
    fun walk(node: Node) {
        if (node is ListItem) {
            val text = (node.firstChild as? Paragraph)?.firstChild as? TextNode
            val literal = text?.literal.orEmpty()
            val match = Regex("^\\[([ xX])]\\s").find(literal)
            if (text != null && match != null) {
                tasks[node] = match.groupValues[1] != " "
                text.literal = literal.substring(match.value.length)
            }
        }
        var child = node.firstChild
        while (child != null) { walk(child); child = child.next }
    }
    walk(document)
    return ParsedChunk(document, tasks)
}

/**
 * Un bloque del markdown. Si es prosa sola (un párrafo sin imágenes o un título) funde por
 * tramos ([FadingText]); lo demás (listas, código, tablas) entra entero con el fade del bloque
 * cuando llega con la respuesta escribiéndose ([fadeIn]).
 */
@Composable
internal fun MarkdownChunk(markdown: String, style: MarkdownStyle, fades: BlockFades?, fadeIn: Boolean, cached: Boolean = true) {
    val parsed = remember(markdown) { if (cached) MarkdownCache.chunk(markdown) else parseChunk(markdown) }
    val onLink = style.actions.onLink ?: rememberLinkOpener()
    val only = parsed.document.firstChild?.takeIf { it.next == null }
    when {
        only is Paragraph && !containsImage(only) -> FadingText(
            text = remember(parsed, style) { buildInlines(only, style, onLink) },
            style = style.body,
            wide = style.wide(),
            fades = fades,
        )
        only is Heading -> FadingText(
            text = remember(parsed, style) { buildInlines(only, style, onLink) },
            style = style.heading(only.level),
            wide = style.wide(),
            fades = fades,
        )
        else -> AppearingBlock(fadeIn, style) { MarkdownBlocks(parsed.document, parsed, style, onLink) }
    }
}

@Composable
private fun MarkdownBlocks(parent: Node, parsed: ParsedChunk, style: MarkdownStyle, onLink: (String) -> Unit, spacing: Int = 10) {
    Column(style.wide(), verticalArrangement = Arrangement.spacedBy(spacing.dp)) {
        var node = parent.firstChild
        while (node != null) {
            MarkdownBlock(node, parsed, style, onLink)
            node = node.next
        }
    }
}

@Composable
private fun MarkdownBlock(node: Node, parsed: ParsedChunk, style: MarkdownStyle, onLink: (String) -> Unit) {
    when (node) {
        is Paragraph -> MarkdownParagraph(node, style, onLink)
        is Heading -> InlineText(buildInlines(node, style, onLink), style.heading(node.level), style.wide().padding(top = 4.dp))
        is FencedCodeBlock -> CodeBlockCard(
            code = node.literal.trimEnd('\n'),
            language = node.info?.trim()?.substringBefore(' ')?.takeIf { it.isNotEmpty() },
            style = style,
        )
        is IndentedCodeBlock -> CodeBlockCard(node.literal.trimEnd('\n'), null, style)
        is BulletList, is OrderedList -> MarkdownList(node, parsed, style, onLink)
        is BlockQuote -> Row(style.wide().height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(style.link.copy(alpha = 0.5f)))
            Spacer(Modifier.width(11.dp))
            MarkdownBlocks(
                node,
                parsed,
                remember(style) { style.copy(body = style.body.copy(fontStyle = FontStyle.Italic, color = style.ink2), ink = style.ink2) },
                onLink,
                spacing = 8,
            )
        }
        is TableBlock -> MarkdownTable(remember(node, style) { tableRows(node, style, onLink) }, style)
        is ThematicBreak -> Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(style.theme.colors.line))
        is HtmlBlock -> InlineText(AnnotatedString(node.literal.trimEnd()), style.body.copy(color = style.ink2), style.wide())
        else -> MarkdownBlocks(node, parsed, style, onLink)
    }
}

/**
 * Párrafo. ⚠️ Una imagen dentro de un párrafo con texto («1. **Gatito** ![…](…)», justo como las
 * escribe el agente) sale a su PROPIO renglón: dentro del texto no se podría tocar ni acotar.
 */
@Composable
private fun MarkdownParagraph(paragraph: Paragraph, style: MarkdownStyle, onLink: (String) -> Unit) {
    if (!containsImage(paragraph)) {
        InlineText(remember(paragraph, style) { buildInlines(paragraph, style, onLink) }, style.body, style.wide())
        return
    }
    val segments = remember(paragraph, style) { paragraphSegments(paragraph, style, onLink) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { segment ->
            when (segment) {
                is AnnotatedString -> InlineText(segment, style.body, style.wide())
                is Image -> MarkdownImage(segment.destination, segment.title ?: plainText(segment), style)
            }
        }
    }
}

/** Parte el párrafo en tramos de texto e imágenes sueltas, en orden. */
private fun paragraphSegments(paragraph: Paragraph, style: MarkdownStyle, onLink: (String) -> Unit): List<Any> {
    val segments = ArrayList<Any>()
    val pending = ArrayList<Node>()
    fun flush() {
        if (pending.isEmpty()) return
        val text = buildAnnotatedString { pending.forEach { appendInline(it, style, onLink, false) } }.trimmed()
        if (text.isNotEmpty()) segments += text
        pending.clear()
    }
    var node = paragraph.firstChild
    while (node != null) {
        val image = imageOf(node)
        if (image != null) {
            flush()
            segments += image
        } else {
            pending += node
        }
        node = node.next
    }
    flush()
    return segments
}

/** Quita el aire de las orillas sin perder estilos ni enlaces. */
private fun AnnotatedString.trimmed(): AnnotatedString {
    val start = text.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
    val end = text.indexOfLast { !it.isWhitespace() } + 1
    return if (end <= start) AnnotatedString("") else subSequence(start, end)
}

@Composable
private fun MarkdownList(list: Node, parsed: ParsedChunk, style: MarkdownStyle, onLink: (String) -> Unit) {
    val ordered = list as? OrderedList
    var number = ordered?.markerStartNumber ?: 1
    val delimiter = ordered?.markerDelimiter ?: "."
    val bulletTop = with(androidx.compose.ui.platform.LocalDensity.current) { (style.body.lineHeight.toDp() - 5.dp) / 2 }
    Column(style.wide(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var item = list.firstChild
        while (item != null) {
            if (item is ListItem) {
                val task = parsed.tasks[item]
                Row(style.wide()) {
                    Box(Modifier.widthIn(min = 22.dp).padding(end = 6.dp), contentAlignment = Alignment.TopEnd) {
                        when {
                            task != null -> Glyph(
                                if (task) Glyphs.boxChecked else Glyphs.box, if (task) style.theme.labels.done else style.theme.labels.pending,
                                if (task) style.link else style.ink2, Modifier.padding(top = 3.dp).size(18.dp),
                            )
                            ordered != null -> BasicText("$number$delimiter", style = style.body)
                            // Viñeta: punto de tinta, centrado en el primer renglón.
                            else -> Box(
                                Modifier.padding(top = bulletTop, end = 2.dp).size(5.dp)
                                    .background(style.ink, androidx.compose.foundation.shape.CircleShape),
                            )
                        }
                    }
                    MarkdownBlocks(item, parsed, style, onLink, spacing = 4)
                }
                number++
            }
            item = item.next
        }
    }
}

private fun tableRows(table: TableBlock, style: MarkdownStyle, onLink: (String) -> Unit): TableData {
    val rows = ArrayList<List<AnnotatedString>>()
    var headerRows = 0
    fun collect(node: Node) {
        var child = node.firstChild
        while (child != null) {
            if (child is TableRow) {
                val cells = ArrayList<AnnotatedString>()
                var header = false
                var cell = child.firstChild
                while (cell != null) {
                    if (cell is TableCell) {
                        header = header || cell.isHeader
                        cells += buildInlines(cell, style, onLink)
                    }
                    cell = cell.next
                }
                if (header && rows.size == headerRows) headerRows++
                rows += cells
            } else {
                collect(child)
            }
            child = child.next
        }
    }
    collect(table)
    return TableData(rows, headerRows)
}

@Immutable
internal class TableData(val rows: List<List<AnnotatedString>>, val headerRows: Int)

/** El texto que se ve, con todos sus estilos y enlaces. */
internal fun buildInlines(parent: Node, style: MarkdownStyle, onLink: (String) -> Unit): AnnotatedString =
    buildAnnotatedString {
        var child = parent.firstChild
        while (child != null) {
            appendInline(child, style, onLink, false)
            child = child.next
        }
    }.trimmed()

private val BareUrl = Regex("""https?://[^\s<>()\[\]]+[^\s<>()\[\].,;:!?'"]""")

private fun AnnotatedString.Builder.appendInline(node: Node, style: MarkdownStyle, onLink: (String) -> Unit, inLink: Boolean) {
    fun children() {
        var child = node.firstChild
        while (child != null) {
            appendInline(child, style, onLink, inLink || node is Link)
            child = child.next
        }
    }
    when (node) {
        is TextNode -> if (inLink) append(node.literal) else appendAutolinked(node.literal, style, onLink)
        is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { children() }
        is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { children() }
        is Strikethrough -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { children() }
        is Code -> withStyle(
            SpanStyle(fontFamily = style.theme.typography.codeFamily, fontSize = 0.87.em, background = style.theme.colors.fill),
        ) { append(node.literal) }
        is Link -> withLink(linkAnnotation(node.destination, style, onLink)) { children() }
        // Imagen dentro de un título o una celda: su texto alternativo.
        is Image -> children()
        // Un salto simple se respeta, como en cualquier chat: un agente lista «Concepto $monto» renglón por renglón
        // sin viñetas, y unirlos con espacio dejaría un solo párrafo corrido.
        is SoftLineBreak -> append('\n')
        is HardLineBreak -> append('\n')
        is HtmlInline -> if (node.literal.matches(Regex("(?i)<br\\s*/?>"))) append('\n') else append(node.literal)
        else -> children()
    }
}

private fun AnnotatedString.Builder.appendAutolinked(text: String, style: MarkdownStyle, onLink: (String) -> Unit) {
    var last = 0
    for (match in BareUrl.findAll(text)) {
        append(text, last, match.range.first)
        withLink(linkAnnotation(match.value, style, onLink)) { append(match.value) }
        last = match.range.last + 1
    }
    append(text, last, text.length)
}

private fun linkAnnotation(url: String, style: MarkdownStyle, onLink: (String) -> Unit) =
    LinkAnnotation.Url(
        url = url,
        styles = TextLinkStyles(SpanStyle(color = style.link)),
        linkInteractionListener = { onLink(url) },
    )

private val OPENABLE = setOf("https", "http", "mailto", "tel")

/** Abre ligas sin tumbar la app si no hay quién las abra. Lo escribe un agente: sólo esquemas que no abren otra cosa del teléfono. */
@Composable
private fun rememberLinkOpener(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { url: String ->
            val uri = Uri.parse(url)
            if (uri.scheme?.lowercase() in OPENABLE) try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
    }
}

private fun imageOf(node: Node): Image? = when {
    node is Image -> node
    // `[![foto](a)](b)`: la imagen manda; tocarla abre el visor.
    node is Link && node.firstChild is Image && node.firstChild.next == null -> node.firstChild as Image
    else -> null
}

private fun containsImage(node: Node): Boolean {
    var child = node.firstChild
    while (child != null) {
        if (imageOf(child) != null) return true
        child = child.next
    }
    return false
}

private fun plainText(node: Node): String = buildString {
    fun walk(n: Node) {
        if (n is TextNode) append(n.literal)
        var c = n.firstChild
        while (c != null) { walk(c); c = c.next }
    }
    walk(node)
}

@Composable
internal fun InlineText(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier, onTextLayout: ((TextLayoutResult) -> Unit)? = null) {
    BasicText(text = text, style = style, modifier = modifier, onTextLayout = onTextLayout)
}
