package studio.ghosty.kit.agui

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON Patch (RFC 6902) mínimo para `STATE_DELTA`: `add`, `replace`, `remove`, `copy`, `move`,
 * `test` se ignora. Devuelve una copia; el original no se toca. Un op que no aplica se salta
 * (un estado que se pinta no debe tumbar el stream).
 */
object JsonPatch {
    fun apply(source: JSONObject, ops: JSONArray?): JSONObject {
        val root = JSONObject(source.toString())
        if (ops == null) return root
        for (index in 0 until ops.length()) {
            val op = ops.optJSONObject(index) ?: continue
            val path = pointer(op.optString("path"))
            runCatching {
                when (op.optString("op")) {
                    "add", "replace" -> set(root, path, op.opt("value"), insert = op.optString("op") == "add")
                    "remove" -> remove(root, path)
                    "copy" -> set(root, path, copyOf(get(root, pointer(op.optString("from")))), insert = true)
                    "move" -> {
                        val from = pointer(op.optString("from"))
                        val value = get(root, from)
                        remove(root, from)
                        set(root, path, value, insert = true)
                    }
                }
            }
        }
        return root
    }

    private fun pointer(raw: String): List<String> =
        if (raw.isEmpty()) emptyList()
        else raw.removePrefix("/").split("/").map { it.replace("~1", "/").replace("~0", "~") }

    private fun copyOf(value: Any?): Any? = when (value) {
        is JSONObject -> JSONObject(value.toString())
        is JSONArray -> JSONArray(value.toString())
        else -> value
    }

    private fun get(root: Any, path: List<String>): Any? =
        path.fold(root as Any?) { node, key ->
            when (node) {
                is JSONObject -> node.opt(key)
                is JSONArray -> key.toIntOrNull()?.let(node::opt)
                else -> null
            }
        }

    private fun set(root: JSONObject, path: List<String>, value: Any?, insert: Boolean) {
        if (path.isEmpty()) return
        val parent = get(root, path.dropLast(1)) ?: return
        val key = path.last()
        when (parent) {
            is JSONObject -> parent.put(key, value ?: JSONObject.NULL)
            is JSONArray -> {
                if (key == "-") { parent.put(value); return }
                val at = key.toIntOrNull() ?: return
                if (!insert) { parent.put(at, value); return }
                // JSONArray no inserta: se rehace con el elemento en su lugar.
                val items = (0 until parent.length()).map(parent::opt).toMutableList()
                items.add(at.coerceIn(0, items.size), value)
                while (parent.length() > 0) parent.remove(parent.length() - 1)
                items.forEach(parent::put)
            }
        }
    }

    private fun remove(root: JSONObject, path: List<String>) {
        if (path.isEmpty()) return
        when (val parent = get(root, path.dropLast(1))) {
            is JSONObject -> parent.remove(path.last())
            is JSONArray -> path.last().toIntOrNull()?.let(parent::remove)
        }
    }
}
