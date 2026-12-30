package studio.ghosty.kit.agui

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Los streams grabados del paquete de npm (`packages/ghostykit/test/fixtures`), sin copiarlos: los dos motores leen lo mismo. */
class AgUiReducerTest {
    private fun stream(name: String): List<AgUiEvent> =
        AgUiSseDecoder.decodeAll(File("../../ghostykit/test/fixtures/agui-$name.sse").readText()).mapNotNull(AgUiEvent::parse)
    private fun ev(json: String) = AgUiEvent.parse(json)!!
    private fun run(vararg json: String, from: AgUiRunState = AgUiRunState()) = AgUiReducer.reduceAll(json.map(::ev), from = from)

    @Test fun sendThatEndsInApprovalShowsTextStepsAndCard() {
        val events = stream("turn-interrupt")
        assertEquals("RUN_STARTED", events.first().type)
        val state = AgUiReducer.reduceAll(events, now = 1_000L)
        assertFalse(state.busy)
        assertEquals(AgUiOutcome.INTERRUPT, state.outcome)
        assertTrue(state.text.startsWith("Reviso tus crons.\n\n"))
        val card = state.interrupts.single()
        assertEquals("Correr ahora purge-notifications", card.title)
        assertEquals("call_run_cron_3", card.toolCallId)
        // Sin metadata.tool: el nombre sale del TOOL_CALL_START de esa llamada
        assertEquals("run_cron", card.tool)
        assertEquals(ToolStatus.DONE, state.tools.first { it.name == "list_crons" }.status)
        assertTrue(state.tools.first { it.name == "run_cron" }.isRunning)
        // Un CUSTOM ajeno no pinta nada ni pone título
        assertEquals("on_interrupt", events.first { it.type == "CUSTOM" }.json.optString("name"))
        assertNull(state.title)
        assertNull(state.step)
    }

    @Test fun reconnectWhilePausedReturnsSnapshotAndCards() {
        val state = AgUiReducer.reduceAll(stream("open-paused"))
        assertEquals("user", state.messages.first().role)
        assertTrue(state.text.isNotBlank())
        assertEquals(AgUiOutcome.INTERRUPT, state.outcome)
        assertNotNull(state.interrupts.single().expiresAtMs)
        assertFalse(state.live)
        assertTrue("lo guardado no se anima", state.messages.none { it.live })
    }

    @Test fun approvingRunsTheActionAndFinishesWithoutOutcomeAsSuccess() {
        val state = AgUiReducer.reduceAll(stream("resume-approved"))
        assertEquals(AgUiOutcome.SUCCESS, state.outcome)
        assertTrue(state.interrupts.isEmpty())
        assertTrue(state.tools.isNotEmpty() && state.tools.all { it.status == ToolStatus.DONE })
        assertTrue(AgUiReducer.reduceAll(stream("resume-rejected")).text.contains("No "))
    }

    @Test fun cancelledRunClosesOpenSteps() {
        val stopped = AgUiReducer.reduceAll(stream("cancelled-run"))
        assertEquals(AgUiOutcome.CANCELLED, stopped.outcome)
        assertTrue(stopped.tools.none { it.isRunning })
        assertTrue("nada se queda escribiéndose", stopped.messages.none { it.open })
        val answer = AgUiReducer.reduceAll(stream("cancel"))
        assertEquals(AgUiOutcome.CANCELLED, answer.outcome)
        assertEquals("run-c", answer.runId)
    }

    @Test fun reconnectToLiveRunKeepsIdsBetweenLiveAndSaved() {
        val events = stream("open-live"); val end = AgUiReducer.reduceAll(events)
        val before = AgUiReducer.reduceAll(events.take(events.indexOfLast { it.type == "MESSAGES_SNAPSHOT" }))
        assertEquals("cada messageId es un mensaje", 2, before.messages.size)
        assertEquals(before.messages.map { it.id to it.text }, end.answer.map { it.id to it.text })
        assertTrue("lo que se vio escribir sigue siendo «en vivo» tras el snapshot", end.answer.all { it.live })
        assertFalse(end.messages.first { it.isUser }.live)
        assertEquals(AgUiOutcome.INTERRUPT, end.outcome)
        assertEquals(AgUiOutcome.SUCCESS, AgUiReducer.reduceAll(stream("open-done")).outcome)
    }

    @Test fun assistantMessagesInARowStayApart() {
        val s = run(
            """{"type":"RUN_STARTED","runId":"r"}""",
            """{"type":"TEXT_MESSAGE_START","messageId":"a","role":"assistant","by":"Ana"}""", """{"type":"TEXT_MESSAGE_CONTENT","messageId":"a","delta":"Uno"}""", """{"type":"TEXT_MESSAGE_END","messageId":"a"}""",
            """{"type":"TEXT_MESSAGE_START","messageId":"b","role":"assistant"}""", """{"type":"TEXT_MESSAGE_CONTENT","messageId":"b","delta":"Dos"}""",
        )
        assertEquals(listOf("a" to "Uno", "b" to "Dos"), s.messages.map { it.id to it.text })
        assertEquals("Ana", s.messages[0].extra["by"])
        assertEquals(listOf(false, true), s.messages.map { it.open })
        assertEquals("Uno\n\nDos", s.text)
        // Repetir el START (al reconectar) no lo duplica
        assertEquals(2, run("""{"type":"TEXT_MESSAGE_START","messageId":"b","role":"assistant"}""", from = s).messages.size)
    }

    @Test fun someoneElsesMessageNeverLeaksIntoTheAnswer() {
        val s = run("""{"type":"TEXT_MESSAGE_START","messageId":"u","role":"user"}""", """{"type":"TEXT_MESSAGE_CONTENT","messageId":"u","delta":"hola"}""", """{"type":"TEXT_MESSAGE_CHUNK","messageId":"a","delta":"Qué tal"}""", """{"type":"TEXT_MESSAGE_CHUNK","delta":"."}""")
        assertEquals("Qué tal.", s.text)
    }

    @Test fun extraFieldsSurviveTheSnapshotAndCompareByContent() {
        val snap = """{"type":"MESSAGES_SNAPSHOT","messages":[{"id":"u","role":"user","content":"hola","who":["Ana",1],"metadata":{"seconds":3}},{"id":"a","role":"assistant","content":"Va"}]}"""
        val a = run(snap); val b = run(snap, from = a)
        assertEquals(listOf("Ana", 1), a.messages[0].extra["who"])
        assertEquals(mapOf("seconds" to 3), a.messages[0].extra["metadata"])
        assertEquals("el mismo hilo no hace recomponer nada", a.messages, b.messages)
    }

    @Test fun retryingWithTheSameIdDoesNotDuplicate() {
        val first = AgUiReducer.beginSend(AgUiRunState(), "m1", "Hola")
        val again = AgUiReducer.beginSend(first, "m1", "Hola")
        assertEquals(1, again.messages.size)
        val saved = run("""{"type":"MESSAGES_SNAPSHOT","messages":[{"id":"m1","role":"user","content":"Hola"}]}""", from = again)
        assertEquals(1, saved.messages.size)
        assertTrue(AgUiReducer.forget(saved, "m1").messages.isEmpty())
    }

    @Test fun enteringALiveTurnKeepsItsSteps() {
        val working = run("""{"type":"TOOL_CALL_START","toolCallId":"t","toolCallName":"x"}""")
        assertEquals(1, AgUiReducer.beginSend(working, "m", "y más", entering = true).tools.size)
        assertEquals(0, AgUiReducer.beginSend(working, "m", "otra cosa").tools.size)
    }

    @Test fun countdownUsesServerClock() {
        // El servidor dice que son las 12:00:00 y vence a las 12:01:00; el teléfono va 10 min adelantado
        val finished = """{"type":"RUN_FINISHED","threadId":"t","runId":"r","timestamp":1760788800000,
            "outcome":{"type":"interrupt","interrupts":[{"id":"i1","reason":"confirmation","message":"Borrar",
            "expiresAt":"2025-10-18T12:01:00Z","metadata":{"tool":"delete_file"}}]}}"""
        val phoneNow = 1_760_788_800_000L + 600_000L
        val card = AgUiReducer.reduce(AgUiRunState(), ev(finished), phoneNow).interrupts.single()
        assertEquals("delete_file", card.tool)
        assertEquals(60_000L, card.deadlineMs!! - phoneNow)
    }

    @Test fun dateHeaderIsTheFallbackClock() {
        val finished = """{"type":"RUN_FINISHED","outcome":{"type":"interrupt","interrupts":[{"id":"i1","expiresAt":"2025-10-18T12:01:00.000Z"}]}}"""
        val state = AgUiReducer.reduce(AgUiRunState(), ev(finished), now = 5L, serverNowMs = 1_760_788_800_000L)
        assertEquals(60_005L, state.interrupts.single().deadlineMs)
    }

    @Test fun runErrorEndsTheRunWithItsMessage() {
        val s = run("""{"type":"TOOL_CALL_START","toolCallId":"a","toolCallName":"web_search"}""", """{"type":"RUN_ERROR","message":"Se venció","code":"interrupt_expired"}""")
        assertEquals(AgUiOutcome.ERROR, s.outcome)
        assertEquals("interrupt_expired", s.errorCode)
        assertEquals("Se venció", s.error)
        assertEquals(ToolStatus.FAILED, s.tools.single().status)
    }

    @Test fun failedToolResultTurnsRed() {
        val tool = run(
            """{"type":"TOOL_CALL_START","toolCallId":"a","toolCallName":"mcp__seeker__web_search"}""",
            """{"type":"TOOL_CALL_ARGS","toolCallId":"a","delta":"{\"q\":"}""", """{"type":"TOOL_CALL_ARGS","toolCallId":"a","delta":"\"pulpos\"}"}""", """{"type":"TOOL_CALL_END","toolCallId":"a"}""",
            """{"type":"TOOL_CALL_RESULT","messageId":"m","toolCallId":"a","content":"boom","metadata":{"error":true}}""",
        ).tools.single()
        assertEquals(ToolStatus.FAILED, tool.status)
        assertEquals("q: pulpos", tool.detail)
        assertEquals(ToolKind.WEB_SEARCH, tool.kind)
        assertEquals("Seeker: web search", tool.title)
    }

    @Test fun serverLabelsWinAndUnknownKindsAreKept() {
        val s = run("""{"type":"CUSTOM","name":"ghosty.tool","value":{"toolCallId":"a","title":"Grabo la voz","kind":"voice"}}""", """{"type":"TOOL_CALL_RESULT","toolCallId":"a","content":"ok"}""", """{"type":"CUSTOM","name":"ghosty.title","value":{"title":"Monitor"}}""")
        val tool = s.tools.single()
        assertEquals("Grabo la voz", tool.title); assertEquals("voice", tool.rawKind); assertEquals(ToolKind.OTHER, tool.kind); assertEquals(ToolStatus.DONE, tool.status)
        assertEquals("Monitor", s.title)
    }

    @Test fun brokenOrUntypedEventsAreSkipped() {
        assertNull(AgUiEvent.parse("{nope"))
        assertNull(AgUiEvent.parse("""{"delta":"x"}"""))
        assertEquals(AgUiRunState(), run("""{"type":"SOMETHING_NEW"}"""))
    }

    @Test fun stateDeltasApplyOverTheSnapshot() {
        val s = run("""{"type":"STATE_SNAPSHOT","snapshot":{"caps":{"steer":false},"l":[1,3]}}""", """{"type":"STATE_DELTA","delta":[{"op":"replace","path":"/caps/steer","value":true},{"op":"add","path":"/l/1","value":2}]}""")
        assertTrue(s.agentState!!.getJSONObject("caps").getBoolean("steer"))
        assertEquals("[1,2,3]", s.agentState!!.getJSONArray("l").toString())
    }

    @Test fun inputsFollowTheProtocol() {
        val send = RunAgentInputs.send("th", "r1", "m1", "hola", listOf(AgUiPart.forFile("https://f/x.pdf", "application/pdf", "x.pdf")))
        val message = send.getJSONArray("messages").getJSONObject(0); val content = message.getJSONArray("content")
        assertEquals("m1", message.getString("id"))
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals("document", content.getJSONObject(1).getString("type"))
        assertEquals("url", content.getJSONObject(1).getJSONObject("source").getString("type"))
        assertFalse(send.has("resume"))

        val resume = RunAgentInputs.resume("th", "r2", listOf(AgUiResume.approve("i1")))
        assertEquals(0, resume.getJSONArray("messages").length())
        val answer = resume.getJSONArray("resume").getJSONObject(0)
        assertEquals("resolved", answer.getString("status"))
        assertTrue(answer.getJSONObject("payload").getBoolean("approved"))
        assertFalse(AgUiResume.cancelled("i1").toJson().has("payload"))

        assertEquals("r1", RunAgentInputs.cancel("th", "r3", "r1", mapOf("thread" to "x")).getJSONObject("forwardedProps").getString("cancel"))
    }

    @Test fun forwardedPropsTakeAnyJson() {
        val props = RunAgentInputs.reconnect("t", "r", forwardedProps = mapOf("name" to "Ana", "steer" to true, "n" to 3, "list" to listOf("a", mapOf("b" to null)), "none" to null, "raw" to JSONArray("[1]"))).getJSONObject("forwardedProps")
        val back = JSONObject(props.toString())
        assertTrue(back.getBoolean("steer")); assertEquals(3, back.getInt("n")); assertTrue(back.has("none") && back.isNull("none"))
        assertTrue(back.getJSONArray("list").getJSONObject(1).isNull("b")); assertEquals(1, back.getJSONArray("raw").getInt(0))
    }

    @Test fun sseDecoderJoinsMultilineDataAndSeesPings() {
        val decoder = AgUiSseDecoder()
        assertEquals(AgUiSseDecoder.Frame.Ping, decoder.feed(": ping"))
        assertNull(decoder.feed("data: {\"type\":"))
        assertNull(decoder.feed("data: \"RUN_STARTED\"}"))
        val frame = decoder.feed("") as AgUiSseDecoder.Frame.Data
        assertEquals("RUN_STARTED", ev(frame.json).type)
        assertNull(decoder.feed(""))
    }

    @Test fun replaceKeepsTheNarration() {
        val step = """{"type":"TOOL_CALL_START","toolCallId":"t","toolCallName":"x"}"""
        fun say(id: String, text: String) = """{"type":"TEXT_MESSAGE_CONTENT","messageId":"$id","delta":"$text"}"""
        fun fix(id: String) = """{"type":"CUSTOM","name":"ghosty.replace","value":{"messageId":"$id","content":"Bien"}}"""
        assertEquals(listOf("Reviso.", "Bien"), run(say("a", "Reviso."), step, say("b", "Mal"), fix("b")).messages.map { it.text })
        assertEquals("también si todo va en un solo mensaje", "Reviso.\n\nBien", run(say("a", "Reviso."), step, say("a", "Mal"), fix("a")).text)
        assertEquals("un id ajeno no toca nada", "Mal", run(say("a", "Mal"), fix("z")).text)
    }

    @Test fun serverSecondsWinOverTheLocalClock() {
        val open = AgUiReducer.reduce(AgUiRunState(), ev("""{"type":"RUN_STARTED","runId":"r"}"""), now = 1_000)
        assertEquals(4, AgUiReducer.reduce(open, ev("""{"type":"RUN_FINISHED"}"""), now = 5_000).seconds)
        assertEquals(90, AgUiReducer.reduce(open, ev("""{"type":"RUN_FINISHED","metadata":{"seconds":90}}"""), now = 5_000).seconds)
    }

    @Test fun onlyAPersonsMessageCanBeForgotten() {
        val s = AgUiReducer.beginSend(run("""{"type":"TEXT_MESSAGE_CONTENT","messageId":"r1","delta":"Hola"}"""), "m1", "adiós")
        assertEquals(listOf("r1"), AgUiReducer.forget(AgUiReducer.forget(s, "m1"), "r1").messages.map { it.id })
    }
}
