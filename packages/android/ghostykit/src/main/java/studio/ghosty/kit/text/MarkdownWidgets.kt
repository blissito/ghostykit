package studio.ghosty.kit.text

import android.content.ClipData
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** Un botón de icono de 40 dp. */
@Composable
private fun GlyphButton(icon: ImageVector, label: String, style: MarkdownStyle, lit: Boolean = false, act: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(style.theme.radii.control)).clickable(role = Role.Button, onClick = act).size(40.dp),
        contentAlignment = Alignment.Center,
    ) { Glyph(icon, label, if (lit) style.link else style.ink2, Modifier.size(17.dp)) }
}

/** Copiar, con palomita y un golpecito. */
@Composable
private fun CopyButton(text: () -> String, label: String, style: MarkdownStyle) {
    val clipboard = LocalClipboard.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
    Crossfade(copied, label = "copy") { done ->
        GlyphButton(if (done) Glyphs.check else Glyphs.copy, if (done) style.theme.labels.copied else label, style, lit = done) {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            scope.launch { clipboard.setClipEntry(ClipData.newPlainText(label, text()).toClipEntry()); copied = true }
        }
    }
}

/** Código: su lenguaje arriba, copiar, y se recorre de lado (una línea larga no ensancha la respuesta ni se parte). */
@Composable
internal fun CodeBlockCard(code: String, language: String?, style: MarkdownStyle) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(style.theme.radii.block)).background(style.theme.colors.fill)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(language.orEmpty(), Modifier.weight(1f), style.label.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, color = style.ink2))
            CopyButton({ code }, style.theme.labels.copyCode, style)
        }
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            BasicText(
                code,
                softWrap = false,
                style = style.body.copy(fontFamily = style.theme.typography.codeFamily, fontSize = style.codeSize, lineHeight = style.codeSize * 1.45f, color = style.ink),
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 2.dp),
            )
        }
    }
}

/** Dónde quedaron las filas; lo lee el dibujo, que corre después del layout. */
private class TableGeometry {
    var rowBottoms = IntArray(0)
}

/**
 * Una tabla: encabezado en mayúsculas sobre relleno hundido y filas con línea fina. Con muchas columnas se recorre de lado; con pocas, se
 * estiran a lo ancho.
 */
@Composable
internal fun MarkdownTable(data: TableData, style: MarkdownStyle) {
    val columns = data.rows.maxOfOrNull { it.size } ?: 0
    if (columns == 0) return
    val colors = style.theme.colors
    val shape = RoundedCornerShape(style.theme.radii.block)
    val geometry = remember { TableGeometry() }
    val headerStyle = style.label.copy(
        fontSize = 11.sp, lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 0.44.sp, color = colors.inkSoft,
    )
    val cellStyle = style.label.copy(fontSize = 13.sp, lineHeight = 18.sp, color = style.ink)
    // El encabezado en mayúsculas, calculado una vez por tabla (no en cada cuadro).
    val headers = remember(data) {
        data.rows.take(data.headerRows).map { row -> row.map { AnnotatedString(it.text.uppercase()) } }
    }
    val plainRows = remember(data) { data.rows.map { row -> List(columns) { c -> row.getOrNull(c)?.text.orEmpty() } } }
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, colors.line, shape)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fullWidth = constraints.maxWidth
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Layout(
                    content = {
                        data.rows.forEachIndexed { r, row ->
                            val header = r < data.headerRows
                            for (c in 0 until columns) {
                                BasicText(
                                    if (header) headers[r].getOrElse(c) { AnnotatedString("") } else row.getOrElse(c) { AnnotatedString("") },
                                    style = when {
                                        header -> headerStyle
                                        c == 0 -> cellStyle.copy(fontWeight = FontWeight.SemiBold)
                                        // La última, más suave: suele ser la de «detalle».
                                        c == columns - 1 && columns > 2 -> cellStyle.copy(color = style.ink2)
                                        else -> cellStyle
                                    },
                                    maxLines = if (header) 2 else Int.MAX_VALUE,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = if (header) 9.dp else 10.dp),
                                )
                            }
                        }
                    },
                    modifier = Modifier.drawBehind {
                        val rows = geometry.rowBottoms
                        if (data.headerRows > 0 && rows.size >= data.headerRows) {
                            drawRect(colors.fill, size = Size(size.width, rows[data.headerRows - 1].toFloat()))
                        }
                        val stroke = 1.dp.toPx()
                        for (i in 0 until rows.size - 1) {
                            drawLine(colors.line, Offset(0f, rows[i].toFloat()), Offset(size.width, rows[i].toFloat()), stroke)
                        }
                    },
                ) { measurables, _ ->
                    val minCell = 92.dp.roundToPx()
                    val maxCell = 260.dp.roundToPx()
                    val widths = IntArray(columns) { minCell }
                    measurables.forEachIndexed { i, m ->
                        val c = i % columns
                        widths[c] = maxOf(widths[c], m.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(maxCell))
                    }
                    // Si sobran pixeles, se reparten: una tabla de dos columnas llena la tarjeta.
                    val total = widths.sum()
                    if (total in 1 until fullWidth) {
                        val extra = fullWidth - total
                        var given = 0
                        for (c in 0 until columns) {
                            val share = if (c == columns - 1) extra - given else extra * widths[c] / total
                            widths[c] += share
                            given += share
                        }
                    }
                    val placeables = measurables.mapIndexed { i, m -> m.measure(Constraints.fixedWidth(widths[i % columns])) }
                    val rowCount = placeables.size / columns
                    val bottoms = IntArray(rowCount)
                    var y = 0
                    for (r in 0 until rowCount) {
                        var h = 0
                        for (c in 0 until columns) h = maxOf(h, placeables[r * columns + c].height)
                        y += h
                        bottoms[r] = y
                    }
                    geometry.rowBottoms = bottoms
                    layout(widths.sum(), y) {
                        for (r in 0 until rowCount) {
                            val top = if (r == 0) 0 else bottoms[r - 1]
                            var x = 0
                            for (c in 0 until columns) {
                                placeables[r * columns + c].place(x, top)
                                x += widths[c]
                            }
                        }
                    }
                }
            }
        }
        TableActions(plainRows, style)
    }
}

/** Copiar la tabla (TSV: se pega en columnas en cualquier hoja de cálculo) y, si la app quiere, exportarla. */
@Composable
private fun TableActions(rows: List<List<String>>, style: MarkdownStyle) {
    val line = style.theme.colors.line
    Row(
        Modifier.fillMaxWidth().drawBehind { drawLine(line, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }.padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        style.actions.onExportTable?.let { export -> GlyphButton(Glyphs.export, style.theme.labels.exportTable, style) { export(rows) } }
        CopyButton({ tsv(rows) }, style.theme.labels.copyTable, style)
    }
}

internal fun tsv(rows: List<List<String>>): String =
    rows.joinToString("\n") { row -> row.joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') } }

private sealed interface ImageLoad {
    data object Loading : ImageLoad
    data object Failed : ImageLoad
    class Ready(val bitmap: Bitmap) : ImageLoad
}

/** Una imagen, en su propio renglón y con su tamaño acotado. */
@Composable
internal fun MarkdownImage(url: String, title: String, style: MarkdownStyle) {
    val load = style.actions.loadImage
    if (load == null || !style.theme.images(url)) { BasicText(title.ifBlank { style.theme.labels.image }, style.wide(), style.body.copy(color = style.ink2)); return }
    val shape = RoundedCornerShape(style.theme.radii.block)
    val state by produceState<ImageLoad>(ImageLoad.Loading, url) { value = load(url)?.let(ImageLoad::Ready) ?: ImageLoad.Failed }
    when (val now = state) {
        is ImageLoad.Ready -> {
            val natural = with(LocalDensity.current) { now.bitmap.height.toDp() }
            val open = style.actions.onImage
            Image(
                bitmap = now.bitmap.asImageBitmap(),
                contentDescription = title.ifBlank { style.theme.labels.image },
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .heightIn(max = minOf(250.dp, natural))
                    .aspectRatio(now.bitmap.width.toFloat() / now.bitmap.height.coerceAtLeast(1), matchHeightConstraintsFirst = true)
                    .clip(shape)
                    .then(if (open == null) Modifier else Modifier.clickable(onClickLabel = style.theme.labels.openImage) { open(url, now.bitmap) }),
            )
        }
        ImageLoad.Failed -> BasicText(style.theme.labels.imageFailed, style = style.label.copy(fontSize = 13.sp, color = style.ink2))
        ImageLoad.Loading -> Box(Modifier.fillMaxWidth().height(140.dp).clip(shape).background(style.theme.colors.fill))
    }
}

/** Baja una imagen `https` (o `data:`) reducida a ~1600 px por lado: una foto enorme no debe llenar la memoria. */
suspend fun loadMarkdownImage(url: String): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val bytes = when {
            url.startsWith("data:image", ignoreCase = true) -> Base64.decode(url.substringAfter("base64,", ""), Base64.DEFAULT)
            url.startsWith("https://") -> (URL(url).openConnection() as HttpURLConnection).run {
                connectTimeout = 10_000
                readTimeout = 15_000
                try { if (responseCode in 200..299) inputStream.use { it.readBytes() } else return@runCatching null } finally { disconnect() }
            }
            else -> return@runCatching null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}
