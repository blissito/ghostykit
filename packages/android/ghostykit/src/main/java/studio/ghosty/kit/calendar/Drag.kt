package studio.ghosty.kit.calendar

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.roundToInt

/**
 * Mantener presionado, arrastrar y soltar en otro lugar (otro día). El tablero sabe qué se lleva el dedo, dónde va y sobre qué lugar está; la
 * copia que sigue al dedo la pinta [DragBoardBox] encima de sus filas, o [DragGhost] más arriba si el tablero vive dentro de algo que recorta.
 */
@Stable
class DragBoard<T : Any, K : Any> {
    /** Lo que se está moviendo. */
    var item by mutableStateOf<T?>(null)
        private set
    /** Dónde va la esquina de la copia, en coordenadas de la raíz. */
    internal var corner by mutableStateOf(Offset.Zero)
    private var finger by mutableStateOf(Offset.Zero)
    private val zones = mutableStateMapOf<K, Rect>()
    internal var frame by mutableStateOf(Rect.Zero)

    /** El lugar bajo el dedo. */
    val over: K? by derivedStateOf { if (item == null) null else zones.entries.firstOrNull { it.value.contains(finger) }?.key }

    /** Qué tan cerca de la orilla va el dedo: −1 (arriba) … 1 (abajo); 0 = en medio. */
    internal val edge: Float get() {
        if (item == null || frame.isEmpty) return 0f
        val band = frame.height * 0.14f
        return when {
            finger.y < frame.top + band -> -((frame.top + band - finger.y) / band).coerceAtMost(1f)
            finger.y > frame.bottom - band -> ((finger.y - frame.bottom + band) / band).coerceAtMost(1f)
            else -> 0f
        }
    }

    internal fun put(key: K, r: Rect?) { if (r == null) zones.remove(key) else if (zones[key] != r) zones[key] = r }
    internal fun lift(item: T, corner: Offset, finger: Offset) { this.corner = corner; this.finger = finger; this.item = item }
    internal fun move(by: Offset) { corner += by; finger += by }
    internal fun drop() { item = null }
}

/** El tablero: [content] con lo que se arrastra y sus lugares, y [ghost], la copia que sigue al dedo (`null` = la pinta un [DragGhost] de más arriba). Con [scroll], se recorre solo en las orillas. */
@Composable
fun <T : Any, K : Any> DragBoardBox(board: DragBoard<T, K>, modifier: Modifier = Modifier, scroll: ScrollableState? = null, ghost: (@Composable (T) -> Unit)? = null, content: @Composable BoxScope.() -> Unit) {
    val density = LocalDensity.current
    if (scroll != null && board.item != null) LaunchedEffect(board, scroll) {
        var last = withFrameNanos { it }
        while (true) { val now = withFrameNanos { it }; val v = board.edge; if (v != 0f) scroll.scrollBy(v * SPEED * density.density * (now - last) / 1e9f); last = now }
    }
    Box(modifier.onGloballyPositioned { board.frame = it.boundsInRoot() }) {
        content()
        if (ghost != null) DragGhost(board, ghost = ghost)
    }
}

/** La copia que sigue al dedo, sola. Va encima de lo que no debe taparla ni recortarla: por ejemplo, sobre un [CalendarPager] cuyas páginas son tableros. */
@Composable
fun <T : Any, K : Any> DragGhost(board: DragBoard<T, K>, modifier: Modifier = Modifier, ghost: @Composable (T) -> Unit) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        board.item?.let { item ->
            Box(Modifier.graphicsLayer { val p = board.corner - origin; translationX = p.x; translationY = p.y; scaleX = LIFT; scaleY = LIFT }) { ghost(item) }
        }
    }
}

/** Un lugar donde se puede soltar. */
fun <T : Any, K : Any> Modifier.dropZone(board: DragBoard<T, K>, key: K): Modifier = composed {
    DisposableEffect(board, key) { onDispose { board.put(key, null) } }
    onGloballyPositioned { board.put(key, it.boundsInRoot()) }
}

/**
 * Algo que se levanta al mantenerlo presionado y se suelta sobre un [dropZone]. Vibra al levantarlo y al pasar de un lugar a otro. El original se
 * queda en su lugar, apagado. Para quien usa el lector de pantalla, la app pone aparte una acción («Mover al martes»).
 */
fun <T : Any, K : Any> Modifier.dragItem(board: DragBoard<T, K>, item: T, enabled: Boolean = true, onDrop: (K) -> Unit): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val drop by rememberUpdatedState(onDrop)
    val latest by rememberUpdatedState(item)
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val away = board.item == item
    if (!enabled) return@composed this
    onGloballyPositioned { at[0] = it }
        .graphicsLayer { alpha = if (away) 0.35f else 1f }
        .pointerInput(board) {
            var over: K? = null
            detectDragGesturesAfterLongPress(
                onDragStart = { start ->
                    val corner = at[0]?.takeIf { it.isAttached }?.positionInRoot() ?: return@detectDragGesturesAfterLongPress
                    board.lift(latest, corner, corner + start); over = board.over
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                },
                onDrag = { change, by ->
                    change.consume(); board.move(by)
                    val now = board.over
                    if (now != over) { over = now; if (now != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
                },
                onDragEnd = { val to = board.over; board.drop(); if (to != null) drop(to) },
                onDragCancel = { board.drop() },
            )
        }
}

/**
 * Mantener presionado y arrastrar hacia arriba o abajo por pasos iguales, como en una línea de horas: [stepPx] es lo que mide un paso (15 minutos,
 * por ejemplo). [onSteps] dice por cuál va (`null` = ya no se arrastra) y [onDrop] cuántos se movió al soltar; cero no avisa.
 */
fun Modifier.dragBySteps(key: Any?, stepPx: Float, enabled: Boolean = true, onSteps: (Int?) -> Unit, onDrop: (Int) -> Unit): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val steps by rememberUpdatedState(onSteps)
    val drop by rememberUpdatedState(onDrop)
    if (!enabled || stepPx <= 0f) return@composed this
    pointerInput(key, stepPx) {
        var px = 0f
        var last = 0
        detectDragGesturesAfterLongPress(
            onDragStart = { px = 0f; last = 0; steps(0); haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
            onDrag = { change, by ->
                change.consume(); px += by.y
                val now = stepsOf(px, stepPx)
                if (now != last) { last = now; steps(now); haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            },
            onDragEnd = { steps(null); if (last != 0) drop(last) },
            onDragCancel = { steps(null) },
        )
    }
}

internal fun stepsOf(px: Float, stepPx: Float): Int = (px / stepPx).roundToInt()

private const val LIFT = 1.04f
private const val SPEED = 620f
