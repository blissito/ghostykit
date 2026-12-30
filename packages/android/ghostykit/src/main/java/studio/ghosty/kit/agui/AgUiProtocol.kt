package studio.ghosty.kit.agui

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * El cable AG-UI 1.0 tal como lo fija docs/protocol.md de ghostykit: un `POST` con
 * `RunAgentInput` y la respuesta como stream de eventos estándar. No hay dialecto propio.
 */

/** Un evento AG-UI: su `type` y el JSON completo (los campos se leen donde se usan). */
data class AgUiEvent(val type: String, val json: JSONObject) {
    val runId: String? get() = json.optString("runId").takeIf(String::isNotBlank)

    companion object {
        /** `null` si el JSON viene roto o sin `type`: se salta en vez de tumbar el stream. */
        fun parse(raw: String): AgUiEvent? = runCatching {
            val json = JSONObject(raw)
            val type = json.optString("type").takeIf(String::isNotBlank) ?: return null
            AgUiEvent(type, json)
        }.getOrNull()
    }
}

/** Una pieza del stream de un POST: conectado (con la hora del servidor), un evento o un ping. */
sealed interface AgUiStreamItem {
    /** 200 recibido. `serverDateMs` = cabecera `Date` (reloj del servidor de respaldo, §4). */
    data class Opened(val serverDateMs: Long?) : AgUiStreamItem
    data class Event(val event: AgUiEvent) : AgUiStreamItem
    data object Ping : AgUiStreamItem
}

/**
 * Error HTTP antes del stream (§6): `{"error":"<code>","message":"<para personas>"}`.
 * `run_active` / `interrupt_pending` (409) = reconectar en vez de mandar.
 */
class AgUiHttpException(
    val status: Int,
    val code: String?,
    message: String,
    val retryAfterSeconds: Long? = null,
    /** Lo que dijo el servidor para la persona, si dijo algo. */
    val said: String? = null,
) : IOException(message) {
    val shouldReconnect: Boolean get() = status == 409 && (code == "run_active" || code == "interrupt_pending")
    val isRetryableRestart: Boolean get() = status in 502..504
}

/** La respuesta a una aprobación (`resume[]` del siguiente POST, §4). */
data class AgUiResume(
    val interruptId: String,
    val status: String,
    val approved: Boolean? = null,
    /** Con `optionId` gana esa opción de la tarjeta («permitir siempre»). */
    val optionId: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("interruptId", interruptId)
        .put("status", status)
        .apply {
            approved?.let { value ->
                put("payload", JSONObject().put("approved", value).apply { optionId?.let { put("optionId", it) } })
            }
        }

    companion object {
        fun approve(id: String, optionId: String? = null) = AgUiResume(id, "resolved", true, optionId)
        fun reject(id: String, optionId: String? = null) = AgUiResume(id, "resolved", false, optionId)
        /** Vencida o ignorada por un mensaje nuevo: «no» (el servidor no ejecuta). */
        fun cancelled(id: String) = AgUiResume(id, "cancelled")
    }
}

/**
 * Una parte de contenido AG-UI de un adjunto (§1): imagen o documento por URL (`url`) o, si no se
 * pudo subir, inline en base64 (`inline` = true, `url` es el base64).
 */
data class AgUiPart(
    val type: String,
    val url: String,
    val mimeType: String?,
    val filename: String?,
    val inline: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("type", type)
        .put("source", JSONObject().put("type", if (inline) "data" else "url").put("value", url).apply {
            if (inline) mimeType?.let { put("mimeType", it) }
        })
        .apply {
            mimeType?.let { put("mimeType", it) }
            filename?.let { put("filename", it) }
        }

    companion object {
        fun forFile(url: String, mimeType: String, name: String?): AgUiPart =
            AgUiPart(typeOf(mimeType), url, mimeType, name)

        fun inline(base64: String, mimeType: String, name: String?): AgUiPart =
            AgUiPart(typeOf(mimeType), base64, mimeType, name, inline = true)

        private fun typeOf(mimeType: String) = if (mimeType.startsWith("image/")) "image" else "document"
    }
}

/**
 * Arma los `RunAgentInput` que manda la app. `runId` nuevo por request (§1). `forwardedProps` acepta cualquier valor
 * JSON: textos, números, booleanos, listas, mapas, `null`, [JSONObject] y [JSONArray].
 */
object RunAgentInputs {
    fun newRunId(): String = UUID.randomUUID().toString()

    /**
     * Un mensaje del usuario. Sin adjuntos `content` es texto; con adjuntos, partes AG-UI (texto primero).
     * `messageId` lo pone la app: reintentar con el mismo id no duplica el mensaje.
     */
    fun send(
        threadId: String,
        runId: String,
        messageId: String,
        text: String,
        parts: List<AgUiPart> = emptyList(),
        context: Map<String, String> = emptyMap(),
        resume: List<AgUiResume> = emptyList(),
        forwardedProps: Map<String, Any?> = emptyMap(),
    ): JSONObject {
        val content: Any = if (parts.isEmpty()) text else JSONArray().apply {
            if (text.isNotBlank()) put(JSONObject().put("type", "text").put("text", text))
            parts.forEach { put(it.toJson()) }
        }
        val message = JSONObject().put("id", messageId).put("role", "user").put("content", content)
        return base(threadId, runId, JSONArray().put(message), context, forwardedProps, resume)
    }

    /** Abrir o reconectar (§5): sin mensaje nuevo → MESSAGES_SNAPSHOT y el run vivo. */
    fun reconnect(threadId: String, runId: String, context: Map<String, String> = emptyMap(), forwardedProps: Map<String, Any?> = emptyMap()): JSONObject =
        base(threadId, runId, JSONArray(), context, forwardedProps)

    /** Contestar las tarjetas (§4): sin mensaje, con `resume` para TODAS las abiertas. */
    fun resume(threadId: String, runId: String, resume: List<AgUiResume>, context: Map<String, String> = emptyMap(), forwardedProps: Map<String, Any?> = emptyMap()): JSONObject =
        base(threadId, runId, JSONArray(), context, forwardedProps, resume)

    /** Detener (§6): `forwardedProps.cancel` = el `runId` con el que se encargó el run. */
    fun cancel(threadId: String, runId: String, cancelRunId: String, forwardedProps: Map<String, Any?> = emptyMap()): JSONObject =
        base(threadId, runId, JSONArray(), emptyMap(), forwardedProps + ("cancel" to cancelRunId))

    private fun base(threadId: String, runId: String, messages: JSONArray, context: Map<String, String>, props: Map<String, Any?>, resume: List<AgUiResume> = emptyList()): JSONObject =
        JSONObject()
            .put("threadId", threadId)
            .put("runId", runId)
            .put("messages", messages)
            .put("tools", JSONArray())
            .put("context", JSONArray().apply {
                context.forEach { (key, value) -> put(JSONObject().put("description", key).put("value", value)) }
            })
            .put("state", JSONObject())
            .put("forwardedProps", jsonOf(props))
            .apply { if (resume.isNotEmpty()) put("resume", JSONArray().apply { resume.forEach { put(it.toJson()) } }) }
}

/** De valores de Kotlin a JSON. `JSONObject.put(k, null)` borra la llave: aquí un null se manda como null. */
internal fun jsonOf(value: Any?): Any = when (value) {
    null -> JSONObject.NULL
    is Map<*, *> -> JSONObject().apply { value.forEach { (k, v) -> put(k.toString(), jsonOf(v)) } }
    is Iterable<*> -> JSONArray().apply { value.forEach { put(jsonOf(it)) } }
    else -> value
}

/** De JSON a valores de Kotlin, que sí se comparan por contenido (dos [JSONObject] iguales no son `==`). */
internal fun plain(value: Any?): Any? = when (value) {
    null, JSONObject.NULL -> null
    is JSONObject -> value.keys().asSequence().associateWith { plain(value.opt(it)) }
    is JSONArray -> (0 until value.length()).map { plain(value.opt(it)) }
    else -> value
}

/** Fechas ISO de `expiresAt` → epoch ms (con o sin milisegundos). */
internal object IsoTime {
    private val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss.SSSX", "yyyy-MM-dd'T'HH:mm:ssX")

    fun parse(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { return it }
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }.parse(raw)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}
