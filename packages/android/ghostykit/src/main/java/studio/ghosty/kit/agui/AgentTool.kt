package studio.ghosty.kit.agui

import org.json.JSONObject

/** Lo que la herramienta ES. Una clase desconocida no se esconde: cae en OTHER. */
enum class ToolKind {
    READ, EDIT, EXECUTE, SEARCH, FETCH, THINK, MOVE, DELETE, IMAGE, DELEGATE, WEB_SEARCH, TODO, MEMORY, MCP, OTHER;

    companion object {
        fun from(raw: String?): ToolKind = entries.firstOrNull { it.name.equals(raw.orEmpty(), ignoreCase = true) } ?: OTHER
    }
}

/** Cómo va: corriendo, hecha o fallida (no un Bool, para que un fallo no se pinte como éxito). */
enum class ToolStatus { RUNNING, DONE, FAILED }

/** Un paso del agente: una llamada a herramienta. */
data class AgentTool(
    val id: String,
    /** El rótulo para personas (`CUSTOM ghosty.tool`) o, si no llegó, el nombre legible de la herramienta. */
    val title: String,
    /** El nombre crudo de la herramienta, tal como vino en `toolCallName`. */
    val name: String = "",
    val kind: ToolKind = ToolKind.OTHER,
    /** La clase tal como la manda el servidor: las que este paquete no conoce no se pierden. */
    val rawKind: String? = null,
    val status: ToolStatus = ToolStatus.RUNNING,
    /** El archivo que tocó, sólo el nombre. */
    val location: String? = null,
    /** Qué hizo en una línea: el comando, la búsqueda, la URL. */
    val detail: String? = null,
    /** Lo que devolvió, recortado. */
    val output: String? = null,
) {
    val isRunning: Boolean get() = status == ToolStatus.RUNNING

    /** «Terminal · npm test». Si el título ya lo dice, no se repite. */
    val label: String
        get() {
            val d = detail?.trim().orEmpty()
            return if (d.isEmpty() || title.contains(d, ignoreCase = true)) title else "$title · $d"
        }
}

internal object AgentTools {
    private val mcpName = Regex("mcp__(\\w+?)__(\\w+)")

    /** Nunca el nombre crudo de MCP: `mcp__mail__send_email` → «Mail: send email». Lo demás pasa tal cual. */
    fun legible(raw: String): String {
        val m = mcpName.matchEntire(raw) ?: return raw
        return "${m.groupValues[1].replaceFirstChar { it.uppercase() }.replace('_', ' ')}: ${m.groupValues[2].replace('_', ' ')}"
    }

    /** La misma herramienta llega varias veces: se funde por id sin perder lo que ya se sabía. */
    fun upsert(tools: List<AgentTool>, incoming: AgentTool): List<AgentTool> {
        val index = tools.indexOfFirst { it.id == incoming.id }
        if (index < 0) return tools + incoming
        val old = tools[index]
        val merged = incoming.copy(
            title = incoming.title.ifEmpty { old.title },
            name = incoming.name.ifEmpty { old.name },
            kind = if (incoming.kind == ToolKind.OTHER) old.kind else incoming.kind,
            rawKind = incoming.rawKind ?: old.rawKind,
            location = incoming.location ?: old.location,
            detail = incoming.detail ?: old.detail,
            output = incoming.output ?: old.output,
        )
        return tools.toMutableList().also { it[index] = merged }
    }

    /** El rótulo ya localizado que manda el servidor (`CUSTOM ghosty.tool` o `metadata.custom`). */
    fun label(tool: AgentTool, value: JSONObject): AgentTool {
        val kind = value.text("kind")
        return tool.copy(
            title = value.text("title") ?: tool.title,
            kind = ToolKind.from(kind).takeIf { it != ToolKind.OTHER } ?: tool.kind,
            rawKind = kind ?: tool.rawKind,
            location = value.text("path")?.substringAfterLast('/') ?: tool.location,
            detail = value.text("detail") ?: tool.detail,
        )
    }
}

/**
 * El borrador normalizado de una aprobación (`metadata.preview`): la misma tarjeta sin conocer cada herramienta.
 * `kind`: email | message | payment | purchase | publish | delete | schedule | calendar | database | generic.
 */
data class ApprovalPreview(val kind: String, val label: String, val verb: String?, val fields: List<Field>, val body: String? = null) {
    data class Field(val label: String, val value: String)

    companion object {
        /** null si no viene o no trae encabezado. */
        fun fromJson(json: JSONObject?): ApprovalPreview? {
            val label = json?.text("label") ?: return null
            val raw = json.optJSONArray("fields")
            val fields = (0 until (raw?.length() ?: 0)).mapNotNull { i ->
                val f = raw!!.optJSONObject(i) ?: return@mapNotNull null
                Field(f.optString("label"), f.text("value") ?: return@mapNotNull null)
            }
            return ApprovalPreview(json.text("kind") ?: "generic", label, json.text("verb"), fields, json.text("body"))
        }
    }
}

/** Un texto que sí dice algo; `null` si falta, es null de JSON o viene en blanco. */
internal fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf(String::isNotBlank)
