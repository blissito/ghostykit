package studio.ghosty.kit.agui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

/**
 * AG-UI por HTTP: UN `POST` con `RunAgentInput` y la respuesta es el stream del run. Mandar, reconectar, contestar tarjetas y
 * detener son el mismo POST con distinto cuerpo ([RunAgentInputs]). Se lee a mano porque okhttp-sse se traga los `: ping`.
 *
 * La app pone el cliente (con `readTimeout` largo o en 0) y la petición (dirección, cookie o `Authorization`).
 */
class AgUiTransport(private val client: OkHttpClient) {
    /**
     * Antes del stream, un no-2xx sale como [AgUiHttpException] y una red caída como [IOException]. Dejar de colectar corta la
     * conexión y NUNCA el run (§6). Ningún evento se pierde aunque la pantalla vaya lenta.
     */
    fun run(request: Request.Builder, input: JSONObject): Flow<AgUiStreamItem> = callbackFlow {
        val call = client.newCall(
            request.header("Accept", "text/event-stream").header("Accept-Encoding", "identity")
                .post(input.toString().toRequestBody(JSON)).build(),
        )
        val reader = launch(Dispatchers.IO) {
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw httpError(response)
                    trySend(AgUiStreamItem.Opened(response.headers.getDate("Date")?.time))
                    val source = response.body?.source() ?: throw IOException("AG-UI: empty body")
                    val decoder = AgUiSseDecoder()
                    fun emit(frame: AgUiSseDecoder.Frame?) {
                        when (frame) {
                            is AgUiSseDecoder.Frame.Data -> AgUiEvent.parse(frame.json)?.let { trySend(AgUiStreamItem.Event(it)) }
                            AgUiSseDecoder.Frame.Ping -> trySend(AgUiStreamItem.Ping)
                            null -> Unit
                        }
                    }
                    while (true) emit(decoder.feed(source.readUtf8Line() ?: break))
                    emit(decoder.finish())
                }
                close()
            } catch (error: Exception) {
                close(error)
            }
        }
        awaitClose { call.cancel(); reader.cancel() }
    }.buffer(Channel.UNLIMITED)

    private fun httpError(response: Response): AgUiHttpException {
        val json = runCatching { JSONObject(response.peekBody(MAX_ERROR).string()) }.getOrNull()
        return AgUiHttpException(
            response.code, json?.text("error"), json?.text("message") ?: "HTTP ${response.code}",
            response.header("Retry-After")?.trim()?.toLongOrNull(), said = json?.text("message"),
        )
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        const val MAX_ERROR = 64_000L
    }
}
