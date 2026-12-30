package studio.ghosty.kit.text

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlin.math.max

// El texto del agente entra en TRAMOS de ~20 letras cortados en límite de palabra, uno cada ~130 ms (≈ 130 letras/s), parejo aunque
// la red llegue a ráfagas o la respuesta entera en un solo delta. Cada tramo entra con opacidad 0→1 LINEAL de 400 ms y se queda en 1:
// nada de desplazamiento ni desenfoque. Los tramos se solapan: de ahí la ola. Lo ya revelado no se vuelve a animar.

/** Un tramo ya soltado que todavía está entrando: dónde empieza (en el texto fuente) y cuándo. */
internal data class RevealChunk(val start: Int, val atMillis: Long)

/**
 * El estado del revelado de UNA respuesta. Vive FUERA de la fila (en [RevealMemory]): si la fila sale de la pantalla y vuelve, o si lo
 * escrito en vivo pasa a ser lo guardado, sigue justo donde iba, sin volver a empezar.
 *
 * ⚠️ [now] y [chunks] sólo se leen al DIBUJAR: el reloj avanza cada cuadro sin recomponer ni volver a parsear el Markdown. Sólo
 * [released] (≈ 8 veces por segundo) recompone.
 */
@Stable
class PacedReveal(initialReleased: Int) {
    /** Letras del texto fuente ya soltadas. */
    var released by mutableIntStateOf(initialReleased)
        internal set
    /** Tramos que siguen fundiendo, en orden de salida. */
    internal var chunks by mutableStateOf<List<RevealChunk>>(emptyList())
    /** Reloj de cuadros (ms), el mismo con el que se sellaron los tramos. */
    internal var now by mutableLongStateOf(0L)
    private var lastRelease = Long.MIN_VALUE / 2

    /** Alfa (0…1) de un tramo en este instante; lineal. */
    internal fun alphaOf(chunk: RevealChunk, at: Long = now): Float =
        ((at - chunk.atMillis).toFloat() / FADE_MILLIS).coerceIn(0f, 1f)

    /** ¿Queda algo por soltar o fundiendo? */
    fun isSettled(textLength: Int): Boolean = released >= textLength && chunks.isEmpty()

    /**
     * Suelta tramos al ritmo hasta alcanzar a [text]. Se relanza cada vez que llega más texto
     * o cambia [live]; el estado sigue en el objeto, así que relanzar no pierde el paso.
     *
     * @param replay el texto ya está completo pero se suelta al ritmo de una respuesta en vivo (la que
     *   llega entera en un solo delta): sin esto entraría de golpe.
     */
    suspend fun run(text: String, live: Boolean, replay: Boolean = false) {
        // Turno cerrado: lo que falte entra de una, como UN tramo con su fade de 400 ms, para
        // que un párrafo entero no brote seco.
        if (!live && !replay && released < text.length) {
            val t = withFrameMillis { it }
            chunks = chunks.filter { t - it.atMillis < FADE_MILLIS } + RevealChunk(released, t)
            released = text.length
            lastRelease = t
        }
        // El efecto se relanza cada vez que crece el texto: su primer cuadro es el último cambio.
        // Si se queda quieto (el agente se puso a usar herramientas), la última palabra se suelta
        // aunque no la siga un espacio. Sin esto «Reviso tus archivos.» se veía «Reviso tus»
        // mientras corrían los pasos.
        var changedAt: Long? = null
        while (true) {
            val t = withFrameMillis { it }
            if (changedAt == null) changedAt = t
            var s = released
            val backlog = text.length - s
            // Muy atrasado (> ~300 letras): tramos más seguidos, en proporción.
            val every = if (backlog > BACKLOG_CHARS) max(30L, INTERVAL_MILLIS * BACKLOG_CHARS / backlog) else INTERVAL_MILLIS
            var fresh: RevealChunk? = null
            if (t - lastRelease >= every) {
                val still = live && t - changedAt >= STILL_MILLIS && s < text.length
                val end = if (still) text.length else chunkEnd(text, s, onlyWholeWords = live && !replay)
                if (end != null && end > s) {
                    fresh = RevealChunk(s, t)
                    s = end
                    lastRelease = t
                }
            }
            val active = chunks.filter { t - it.atMillis < FADE_MILLIS }.let { if (fresh != null) it + fresh else it }
            if (s != released) released = s
            if (active != chunks) chunks = active
            now = t
            // Todo soltado y sin fade en curso: duerme hasta que llegue más texto (el efecto se
            // relanza al cambiar el largo o `live`). Con una palabra a medias sigue despierto
            // hasta que el texto se quede quieto.
            if (s >= text.length && active.isEmpty()) return
        }
    }

    companion object {
        const val FADE_MILLIS = 400L
        const val INTERVAL_MILLIS = 130L
        const val CHARS_PER_CHUNK = 20
        const val BACKLOG_CHARS = 300L
        /** Sin texto nuevo por este rato, lo que falte se suelta completo. */
        const val STILL_MILLIS = 600L

        /**
         * El final del siguiente tramo desde [from]: ~20 letras cortadas en el primer límite de
         * palabra después (con el espacio que sigue, sin pasar de un salto de línea, que abre
         * bloque). `null` si mientras el turno vive no hay una palabra COMPLETA que soltar
         * (la última puede venir a medias).
         */
        fun chunkEnd(text: String, from: Int, onlyWholeWords: Boolean): Int? {
            if (from >= text.length) return null
            var i = from
            var lastBoundary: Int? = null
            while (i < text.length) {
                while (i < text.length && text[i].isWhitespace()) i++
                while (i < text.length && !text[i].isWhitespace()) i++
                if (i >= text.length) break
                while (i < text.length && text[i].isWhitespace() && text[i] != '\n') i++
                lastBoundary = i
                if (i - from >= CHARS_PER_CHUNK) return i
            }
            return if (onlyWholeWords) lastBoundary else text.length
        }
    }
}

/**
 * Los revelados de una plática, por mensaje. Se guarda junto a la lista (`remember { RevealMemory() }`), no en cada fila: lo que ya entró no
 * vuelve a entrar al regresar con el dedo.
 */
@Stable
class RevealMemory {
    private val all = HashMap<String, PacedReveal>()

    /** El de [id]. Nace vacío si [live] (se está escribiendo frente a la persona); lo guardado nace entero: devuelve `null`. */
    fun of(id: String, live: Boolean): PacedReveal? = all[id] ?: if (live) PacedReveal(0).also { all[id] = it } else null
}

/** Mueve el revelado mientras la fila esté en pantalla. Con las animaciones del sistema apagadas, el texto aparece según llega. */
@Composable
internal fun DrivePacing(reveal: PacedReveal, text: String, live: Boolean, replay: Boolean) {
    val still = rememberStill()
    LaunchedEffect(reveal, text, live, still) {
        // El servidor pudo cambiar el texto por uno más corto
        if (reveal.released > text.length) reveal.released = text.length
        if (still) {
            reveal.released = text.length
            reveal.chunks = emptyList()
            return@LaunchedEffect
        }
        reveal.run(text, live, replay)
    }
}

/** ¿La persona apagó las animaciones? */
@Composable
internal fun rememberStill(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}
