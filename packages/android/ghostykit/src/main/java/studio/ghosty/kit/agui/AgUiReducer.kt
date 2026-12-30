package studio.ghosty.kit.agui

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Cómo cerró el último run (`RUN_FINISHED.outcome.type`, o `RUN_ERROR`). */
enum class AgUiOutcome { SUCCESS, INTERRUPT, CANCELLED, ERROR }

/**
 * Una aprobación pendiente (un `Interrupt` de AG-UI, §4). `deadlineMs` es el vencimiento en el reloj de ESTE teléfono:
 * `expiresAt − hora del servidor + hora local al recibirlo`, así un reloj desfasado no adelanta ni atrasa la cuenta.
 */
data class AgUiInterrupt(
    val id: String,
    /** Qué pide; `null` si el servidor no lo dijo ni se sabe la herramienta: el texto lo pone la app. */
    val title: String?,
    val tool: String?,
    val toolCallId: String?,
    val reason: String?,
    val expiresAtMs: Long?,
    val deadlineMs: Long?,
    /** `metadata.options`; vacío = Aprobar / Rechazar. */
    val options: List<AgUiOption> = emptyList(),
    /** `metadata.preview`: el borrador (correo, pago, publicación…). */
    val preview: ApprovalPreview? = null,
)

/** Una opción de la tarjeta: `kind` = allow_once | allow_always | reject_once | reject_always. */
data class AgUiOption(val optionId: String, val name: String, val kind: String) {
    val allows: Boolean get() = kind.startsWith("allow")
}

/**
 * Un mensaje del hilo. Cada `messageId` es uno: varios seguidos del asistente NO se juntan, y tienen el mismo id en vivo
 * que en lo guardado, así una pantalla los puede seguir sin parpadeos.
 */
data class AgUiMessage(
    val id: String,
    val role: String,
    val text: String,
    /** Adjuntos del mensaje (partes `image`/`document`). */
    val parts: List<AgUiPart> = emptyList(),
    /** `toolCalls` del asistente, como pasos. */
    val tools: List<AgentTool> = emptyList(),
    /** Todo lo demás que traía el mensaje (`metadata`, `name` y los campos propios del servidor), en valores de Kotlin. */
    val extra: Map<String, Any?> = emptyMap(),
    /** Se escribió frente a la persona: entra al ritmo. Lo que ya venía guardado es `false`. */
    val live: Boolean = false,
    /** Todavía se está escribiendo. */
    val open: Boolean = false,
    /** Letra donde iba este mensaje al empezar el último paso: lo de antes es narración. */
    internal val cut: Int = 0,
) {
    val isUser: Boolean get() = role == "user"
}

/**
 * La conversación como reductor PURO sobre eventos AG-UI: entra un evento, sale un estado nuevo. Sirve para un solo POST o para
 * toda la vida de una pantalla: al abrir el siguiente run los mensajes se quedan.
 */
data class AgUiRunState(
    val messages: List<AgUiMessage> = emptyList(),
    val runId: String? = null,
    val threadId: String? = null,
    val busy: Boolean = false,
    /** Lo que va pensando (REASONING_*). */
    val thought: String = "",
    /** Los pasos del turno en curso. */
    val tools: List<AgentTool> = emptyList(),
    /** Argumentos crudos por `toolCallId` (TOOL_CALL_ARGS llega en pedazos). */
    val args: Map<String, String> = emptyMap(),
    val interrupts: List<AgUiInterrupt> = emptyList(),
    val outcome: AgUiOutcome? = null,
    /** Lo que dijo el servidor al fallar; `null` con [outcome] ERROR = no dijo nada. */
    val error: String? = null,
    val errorCode: String? = null,
    /** `CUSTOM ghosty.title`. */
    val title: String? = null,
    /** Hubo al menos un evento del turno (texto, paso, pensamiento) en vivo. */
    val live: Boolean = false,
    /** `state` de AG-UI (STATE_SNAPSHOT + STATE_DELTA). */
    val agentState: JSONObject? = null,
    /** El `stepName` abierto. */
    val step: String? = null,
    /** Cuánto tardó el último run, en segundos: lo que midió el servidor (`RUN_FINISHED.metadata.seconds`) o, si no lo dice, este teléfono. */
    val seconds: Int? = null,
    internal val startedAtMs: Long? = null,
) {
    val finished: Boolean get() = outcome != null

    /** Lo que el asistente ha dicho desde el último mensaje de la persona. */
    val answer: List<AgUiMessage> get() = messages.drop(messages.indexOfLast { it.isUser } + 1).filter { it.role == "assistant" }

    /** Lo mismo como un solo texto: cada mensaje en su párrafo. */
    val text: String get() = answer.map { it.text }.filter(String::isNotBlank).joinToString("\n\n")
}

object AgUiReducer {
    /**
     * `now` = hora local al recibir el evento; `serverNowMs` = hora del servidor de respaldo (la cabecera `Date`) cuando el
     * evento no trae `timestamp`.
     */
    fun reduce(state: AgUiRunState, event: AgUiEvent, now: Long = System.currentTimeMillis(), serverNowMs: Long? = null): AgUiRunState {
        val e = event.json
        return when (event.type) {
            "RUN_STARTED" -> state.copy(
                busy = true, runId = event.runId ?: state.runId, threadId = e.text("threadId") ?: state.threadId,
                outcome = null, error = null, errorCode = null, interrupts = emptyList(),
                seconds = null, startedAtMs = now,
            )
            "TEXT_MESSAGE_START" -> open(state, e)
            "TEXT_MESSAGE_CONTENT" -> append(state, e)
            // La forma compacta abre el mensaje sola
            "TEXT_MESSAGE_CHUNK" -> append(if (e.text("messageId") == null) state else open(state, e), e)
            "TEXT_MESSAGE_END" -> state.copy(messages = state.messages.map { if (it.open && it.id == e.optString("messageId")) it.copy(open = false) else it })
            "TOOL_CALL_START" -> upsertTool(cut(state, e.optString("toolCallId")), e.optString("toolCallId"), e.optString("toolCallName"), e.text("kind")).copy(busy = true, live = true)
            "TOOL_CALL_CHUNK" -> {
                val id = e.optString("toolCallId")
                val started = if (state.tools.none { it.id == id }) upsertTool(cut(state, id), id, e.optString("toolCallName"), e.text("kind")) else state
                appendArgs(started, id, e.optString("delta")).copy(busy = true, live = true)
            }
            "TOOL_CALL_ARGS" -> appendArgs(state, e.optString("toolCallId"), e.optString("delta"))
            "TOOL_CALL_END" -> {
                val id = e.optString("toolCallId")
                val detail = argsDetail(state.args[id])
                if (detail == null) state else state.copy(tools = state.tools.map { if (it.id == id) it.copy(detail = it.detail ?: detail) else it })
            }
            "TOOL_CALL_RESULT" -> {
                val id = e.optString("toolCallId")
                val failed = e.optJSONObject("metadata")?.optBoolean("error") == true
                val output = e.text("content")?.trim()?.take(MAX_OUTPUT)
                val base = if (state.tools.none { it.id == id }) upsertTool(state, id, "", null) else state
                base.copy(
                    tools = base.tools.map {
                        if (it.id == id) it.copy(status = if (failed) ToolStatus.FAILED else ToolStatus.DONE, output = output ?: it.output) else it
                    },
                    live = true,
                )
            }
            "REASONING_MESSAGE_CONTENT", "REASONING_MESSAGE_CHUNK" -> {
                val delta = e.optString("delta")
                if (delta.isEmpty()) state else state.copy(thought = (state.thought + delta).takeLast(MAX_THOUGHT), busy = true, live = true)
            }
            "MESSAGES_SNAPSHOT" -> snapshot(state, parseMessages(e.optJSONArray("messages")))
            "STATE_SNAPSHOT" -> state.copy(agentState = e.optJSONObject("snapshot") ?: JSONObject())
            "STATE_DELTA" -> state.copy(agentState = JsonPatch.apply(state.agentState ?: JSONObject(), e.optJSONArray("delta")))
            "STEP_STARTED" -> e.text("stepName")?.let { state.copy(step = it, busy = true) } ?: state
            "STEP_FINISHED" -> if (e.optString("stepName") == state.step) state.copy(step = null) else state
            "RUN_FINISHED" -> finish(state, e, now, serverNowMs)
            "RUN_ERROR" -> closed(state).copy(
                outcome = AgUiOutcome.ERROR,
                error = e.text("message"),
                errorCode = e.text("code"),
                tools = closeRunning(state.tools),
                interrupts = emptyList(),
            )
            "CUSTOM" -> custom(state, e.optString("name"), e.optJSONObject("value"))
            // ACTIVITY_*, RAW y lo que venga después: quien los quiera los lee del flujo.
            else -> state
        }
    }

    /** Un stream completo: el estado al final. */
    fun reduceAll(events: List<AgUiEvent>, now: Long = 0L, serverNowMs: Long? = null, from: AgUiRunState = AgUiRunState()): AgUiRunState =
        events.fold(from) { acc, event -> reduce(acc, event, now, serverNowMs) }

    /**
     * La persona mandó algo: su mensaje se ve ya, con el MISMO id que viaja al servidor. [entering] = entra al turno que
     * sigue vivo (steer), así que los pasos se quedan.
     */
    fun beginSend(state: AgUiRunState, id: String, text: String, parts: List<AgUiPart> = emptyList(), entering: Boolean = false): AgUiRunState {
        val sent = state.copy(messages = state.messages.filter { it.id != id } + AgUiMessage(id, "user", text, parts))
        return if (entering) sent else sent.copy(tools = emptyList(), args = emptyMap(), thought = "", outcome = null, error = null, errorCode = null, interrupts = emptyList(), live = false)
    }

    /** No llegó: el mensaje de la persona se quita (la app suele regresar el texto a la caja). Un turno que siga vivo no se toca. */
    fun forget(state: AgUiRunState, id: String): AgUiRunState = state.copy(messages = state.messages.filterNot { it.isUser && it.id == id })

    /** Empieza un paso nuevo: lo escrito hasta aquí ya es narración. */
    private fun cut(state: AgUiRunState, toolId: String): AgUiRunState {
        val last = state.answer.lastOrNull() ?: return state
        return if (state.tools.any { it.id == toolId }) state else state.copy(messages = state.messages.map { if (it.id == last.id) it.copy(cut = it.text.length) else it })
    }

    private fun open(state: AgUiRunState, e: JSONObject): AgUiRunState {
        val id = e.text("messageId") ?: return state
        if (state.messages.any { it.id == id }) return state
        val role = e.text("role") ?: "assistant"
        // Un mensaje ajeno (`user`, `system`…) no es del asistente: su texto no se debe colar en la respuesta
        return state.copy(messages = state.messages + AgUiMessage(id, role, "", extra = extraOf(e, ENVELOPE), live = true, open = true))
    }

    private fun append(state: AgUiRunState, e: JSONObject): AgUiRunState {
        val delta = e.optString("delta")
        if (delta.isEmpty()) return state
        // Sin id (forma compacta) sigue el último que esté abierto
        val id = e.text("messageId") ?: state.messages.lastOrNull { it.open }?.id ?: return state
        val at = state.messages.indexOfLast { it.id == id }
        val base = if (at >= 0) state else open(state, e)
        val index = if (at >= 0) at else base.messages.lastIndex
        val old = base.messages[index]
        // Lo que el snapshot ya traía a medias no se vuelve a animar; su continuación sí se está escribiendo
        val next = old.copy(text = old.text + delta, open = true)
        return base.copy(messages = base.messages.toMutableList().also { it[index] = next }, busy = true, live = true)
    }

    /** El snapshot manda (§5), pero no pierde lo que sólo se sabe en vivo: qué se escribió aquí y los rótulos de los pasos. */
    private fun snapshot(state: AgUiRunState, fresh: List<AgUiMessage>): AgUiRunState {
        val known = state.messages.associateBy { it.id }
        val messages = fresh.map { m -> known[m.id]?.let { m.copy(live = it.live, cut = it.cut) } ?: m }
        val tail = messages.drop(messages.indexOfLast { it.isUser } + 1).flatMap { it.tools }
        val tools = tail.map { tool ->
            val old = state.tools.firstOrNull { it.id == tool.id } ?: return@map tool
            tool.copy(title = old.title, kind = old.kind, rawKind = old.rawKind, location = old.location ?: tool.location, detail = old.detail ?: tool.detail, output = tool.output ?: old.output)
        }
        return state.copy(messages = messages, tools = tools)
    }

    private fun custom(state: AgUiRunState, name: String, value: JSONObject?): AgUiRunState = when {
        value == null -> state
        name == "ghosty.tool" -> {
            val id = value.text("toolCallId")
            if (id == null) state else (if (state.tools.none { it.id == id }) upsertTool(state, id, "", null) else state)
                .let { s -> s.copy(tools = s.tools.map { if (it.id == id) AgentTools.label(it, value) else it }) }
        }
        // El texto final corregido. La narración (otros mensajes, o lo que éste dijo antes de su último paso) se queda
        name == "ghosty.replace" -> {
            val content = value.text("content"); val id = value.text("messageId")
            val target = if (id == null) state.answer.lastOrNull() else state.messages.lastOrNull { it.role == "assistant" && it.id == id }
            if (content == null || target == null) state
            else state.copy(messages = state.messages.map { if (it.id == target.id) it.copy(text = listOf(it.text.take(it.cut).trimEnd(), content).filter(String::isNotEmpty).joinToString("\n\n")) else it })
        }
        name == "ghosty.title" -> state.copy(title = value.text("title")?.trim() ?: state.title)
        else -> state
    }

    private fun closed(state: AgUiRunState) = state.copy(busy = false, step = null, messages = state.messages.map { if (it.open) it.copy(open = false) else it })

    private fun finish(state: AgUiRunState, e: JSONObject, now: Long, serverNowMs: Long?): AgUiRunState {
        val outcome = e.optJSONObject("outcome")
        val list = outcome?.optJSONArray("interrupts")
        // `timestamp` del evento manda; si no viene, la cabecera `Date`; si tampoco, el reloj local.
        val serverNow = e.optLong("timestamp", 0L).takeIf { it > 0 } ?: serverNowMs
        val offset = serverNow?.let { now - it } ?: 0L
        val interrupts = if (outcome?.optString("type") == "interrupt" && list != null) {
            (0 until list.length()).mapNotNull { index -> list.optJSONObject(index)?.let { toInterrupt(it, state.tools, offset) } }
        } else emptyList()
        val type = when {
            interrupts.isNotEmpty() -> AgUiOutcome.INTERRUPT
            outcome?.optString("type") == "cancelled" -> AgUiOutcome.CANCELLED
            else -> AgUiOutcome.SUCCESS
        }
        // Lo que midió el servidor gana: el reloj de aquí arranca tarde si abrieron el hilo a la mitad
        val seconds = e.optJSONObject("metadata")?.takeIf { it.opt("seconds") is Number }?.optInt("seconds")
            ?: state.startedAtMs?.let { ((now - it) / 1000f).roundToInt().coerceAtLeast(1) }
        return closed(state).copy(seconds = seconds, startedAtMs = null, outcome = type, interrupts = interrupts, tools = if (type == AgUiOutcome.CANCELLED) closeRunning(state.tools) else state.tools)
    }

    private fun toInterrupt(json: JSONObject, tools: List<AgentTool>, clockOffset: Long): AgUiInterrupt? {
        val id = json.text("id") ?: return null
        val toolCallId = json.text("toolCallId")
        val metadata = json.optJSONObject("metadata")
        val tool = metadata?.text("tool") ?: tools.firstOrNull { it.id == toolCallId }?.title
        val reason = json.text("reason")
        val expires = IsoTime.parse(json.text("expiresAt"))
        val raw = metadata?.optJSONArray("options")
        val options = (0 until (raw?.length() ?: 0)).mapNotNull { i ->
            val o = raw!!.optJSONObject(i) ?: return@mapNotNull null
            val optionId = o.text("optionId") ?: return@mapNotNull null
            AgUiOption(optionId, o.text("name") ?: optionId, o.optString("kind"))
        }
        return AgUiInterrupt(
            id = id, title = json.text("message") ?: tool ?: reason, tool = tool, toolCallId = toolCallId, reason = reason,
            expiresAtMs = expires, deadlineMs = expires?.plus(clockOffset), options = options, preview = ApprovalPreview.fromJson(metadata?.optJSONObject("preview")),
        )
    }

    private fun upsertTool(state: AgUiRunState, id: String, name: String, kind: String?): AgUiRunState =
        if (id.isBlank()) state
        else state.copy(tools = AgentTools.upsert(state.tools, AgentTool(id, AgentTools.legible(name), name, toolKind(kind, name), kind)))

    private fun appendArgs(state: AgUiRunState, id: String, delta: String): AgUiRunState =
        if (id.isBlank() || delta.isEmpty()) state else state.copy(args = state.args + (id to state.args[id].orEmpty() + delta))

    /** La clase del paso: la que mande el servidor (`kind`), o la que diga el nombre de la herramienta. */
    private fun toolKind(kind: String?, name: String): ToolKind =
        ToolKind.from(kind).takeIf { it != ToolKind.OTHER } ?: ToolKind.from(name.substringAfterLast("__"))

    private fun closeRunning(tools: List<AgentTool>): List<AgentTool> = tools.map { if (it.isRunning) it.copy(status = ToolStatus.FAILED) else it }

    /** Los argumentos en corto, para el renglón del paso: «job: nightly-report». */
    fun argsDetail(json: String?): String? {
        if (json.isNullOrBlank()) return null
        val value = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val joined = value.keys().asSequence().mapNotNull { key ->
            val item = value.opt(key)
            if (item == null || item == JSONObject.NULL || item == "") null else "$key: $item"
        }.joinToString(", ")
        return joined.takeIf(String::isNotEmpty)?.let { if (it.length > 80) it.take(79) + "…" else it }
    }

    /** Los mensajes AG-UI de un snapshot. Un mensaje `tool` no es burbuja: cierra el paso de su llamada. */
    fun parseMessages(array: JSONArray?): List<AgUiMessage> {
        if (array == null) return emptyList()
        class Result(val text: String, val failed: Boolean)
        val results = HashMap<String, Result>()
        val out = ArrayList<AgUiMessage>()
        for (index in 0 until array.length()) {
            val m = array.optJSONObject(index) ?: continue
            val id = m.text("id") ?: "m$index"
            when (val role = m.optString("role")) {
                "user" -> out += AgUiMessage(id, role, textOf(m.opt("content")), partsOf(m.opt("content")), extra = extraOf(m, FIELDS))
                "assistant" -> out += AgUiMessage(id, role, textOf(m.opt("content")), partsOf(m.opt("content")), toolsOf(id, m), extraOf(m, FIELDS))
                "tool" -> m.text("toolCallId")?.let { results[it] = Result(textOf(m.opt("content")), m.text("error") != null) }
                // `reasoning`, `system`, `developer`, `activity`: no son burbujas.
                else -> Unit
            }
        }
        return out.map { message ->
            if (message.tools.isEmpty()) message
            else message.copy(tools = message.tools.map { tool ->
                val result = results[tool.id] ?: return@map tool
                tool.copy(status = if (result.failed) ToolStatus.FAILED else ToolStatus.DONE, output = result.text.take(MAX_OUTPUT).ifBlank { null })
            })
        }
    }

    private fun toolsOf(messageId: String, m: JSONObject): List<AgentTool> {
        val calls = m.optJSONArray("toolCalls") ?: return emptyList()
        // Los rótulos de cada paso viajan en `metadata.custom` (ghosty.tool)
        val custom = m.optJSONObject("metadata")?.optJSONArray("custom")
        val labels = (0 until (custom?.length() ?: 0)).mapNotNull { i ->
            custom!!.optJSONObject(i)?.takeIf { it.optString("name") == "ghosty.tool" }?.optJSONObject("value")
        }.associateBy { it.optString("toolCallId") }
        return (0 until calls.length()).mapNotNull { i ->
            val call = calls.optJSONObject(i) ?: return@mapNotNull null
            val fn = call.optJSONObject("function")
            val name = fn?.optString("name").orEmpty()
            val tool = AgentTool(call.text("id") ?: "$messageId-$i", AgentTools.legible(name), name, toolKind(call.text("kind"), name), call.text("kind"), detail = argsDetail(fn?.optString("arguments")))
            labels[tool.id]?.let { AgentTools.label(tool, it) } ?: tool
        }
    }

    private fun extraOf(m: JSONObject, known: Set<String>): Map<String, Any?> =
        m.keys().asSequence().filter { it !in known }.associateWith { plain(m.opt(it)) }

    private fun textOf(content: Any?): String = when (content) {
        is String -> content
        is JSONArray -> (0 until content.length()).mapNotNull { i ->
            content.optJSONObject(i)?.takeIf { it.optString("type") == "text" }?.optString("text")
        }.joinToString("\n")
        else -> ""
    }

    private fun partsOf(content: Any?): List<AgUiPart> {
        if (content !is JSONArray) return emptyList()
        return (0 until content.length()).mapNotNull { i ->
            val part = content.optJSONObject(i) ?: return@mapNotNull null
            val type = part.optString("type")
            if (type == "text") return@mapNotNull null
            val source = part.optJSONObject("source") ?: return@mapNotNull null
            AgUiPart(
                type = type,
                url = source.text("value") ?: return@mapNotNull null,
                mimeType = part.text("mimeType") ?: source.text("mimeType"),
                filename = part.text("filename"),
                inline = source.optString("type") == "data",
            )
        }
    }

    private val FIELDS = setOf("id", "role", "content", "toolCalls")
    private val ENVELOPE = setOf("type", "messageId", "role", "delta", "timestamp", "rawEvent")
    private const val MAX_OUTPUT = 4_000
    private const val MAX_THOUGHT = 4_000
}
