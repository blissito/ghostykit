package studio.ghosty.kit.agui

/**
 * Lector de SSE para AG-UI (docs/protocol.md de ghostykit §2): cada evento es un `data:` con JSON
 * y SIN línea `event:`. Puro (línea a línea) para probarlo con streams grabados.
 *
 * Un `data:` repartido en varias líneas se junta con `\n` (regla de SSE). Los comentarios
 * (`: ping`) salen como [Frame.Ping]: el vigilante de silencio necesita verlos.
 */
class AgUiSseDecoder {
    sealed interface Frame {
        data class Data(val json: String) : Frame
        data object Ping : Frame
    }

    private val data = StringBuilder()
    private var hasData = false

    /** Una línea sin el salto; devuelve el frame que cierra (línea vacía) o un ping. */
    fun feed(line: String): Frame? {
        val clean = line.removeSuffix("\r")
        return when {
            clean.isEmpty() -> flush()
            clean.startsWith(":") -> Frame.Ping
            clean.startsWith("data:") -> {
                if (hasData) data.append('\n')
                data.append(clean.removePrefix("data:").removePrefix(" "))
                hasData = true
                null
            }
            // `event:`, `id:`, `retry:` no existen en AG-UI: se ignoran.
            else -> null
        }
    }

    /** Fin del cuerpo: lo que quedó sin línea vacía también cuenta. */
    fun finish(): Frame? = flush()

    private fun flush(): Frame? {
        if (!hasData) return null
        val out = Frame.Data(data.toString())
        data.clear()
        hasData = false
        return out
    }

    companion object {
        /** Un cuerpo SSE completo → los JSON de sus eventos (para pruebas y streams grabados). */
        fun decodeAll(body: String): List<String> {
            val decoder = AgUiSseDecoder()
            val out = mutableListOf<String>()
            body.split("\n").forEach { line -> (decoder.feed(line) as? Frame.Data)?.let { out += it.json } }
            (decoder.finish() as? Frame.Data)?.let { out += it.json }
            return out
        }
    }
}
