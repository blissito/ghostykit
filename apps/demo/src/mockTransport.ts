// Un agente de mentira que habla AG-UI de verdad (los mismos eventos que manda un agente LangGraph por
// su adaptador): texto en vivo, pasos, y una aprobación con `RUN_FINISHED.outcome: interrupt` que se
// contesta con `resume`. Es el playground: todo lo que se ve aquí es lo que vería una app real.
import type { BaseEvent, PilotTransport, RunAgentInput } from "ghostykit";

const sleep = (ms: number, signal?: AbortSignal) =>
  new Promise<void>((resolve, reject) => {
    const id = setTimeout(resolve, ms);
    signal?.addEventListener("abort", () => {
      clearTimeout(id);
      reject(new DOMException("aborted", "AbortError"));
    });
  });

let seq = 0;
const id = (p: string) => `${p}_${++seq}`;

const CRONS_TABLE = `| Cron | Última corrida | Estado |
|---|---|---|
| purge-files | hace 2 h | ✅ ok |
| purge-notifications | hace 26 h | ⚠️ atrasado |
| monitor | hace 4 min | ❌ falló (timeout) |`;

/** Lo que el agente de mentira tiene pendiente por hilo (la aprobación abierta). */
const paused = new Map<string, { interruptId: string; toolCallId: string; screen?: string }>();

const MODELS = [
  { value: "demo-rapido", name: "Rápido" },
  { value: "demo-listo", name: "Listo" },
];
let model = MODELS[0].value;
/** Cambiar de modelo es API de la app, no un run (el plugin `modelPicker` la llama). */
export function setMockModel(value: string) {
  model = value;
}

/** Los hilos a los que se les cayó la red: cuántas veces falla todavía y lo que ya había quedado escrito. */
const dropped = new Map<string, { fails: number; messages: { id: string; role: "user" | "assistant"; content: string }[] }>();

const art = (inner: string, bg: string) => "data:image/svg+xml;charset=utf-8," + encodeURIComponent(`<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 320 240"><rect width="320" height="240" fill="${bg}"/>${inner}</svg>`);
const CUP = art('<ellipse cx="160" cy="196" rx="104" ry="14" fill="#e2b98a"/><path d="M92 96h118v44a52 52 0 0 1-52 52h-14a52 52 0 0 1-52-52z" fill="#fff"/><path d="M210 108h16a22 22 0 0 1 0 44h-18" fill="none" stroke="#fff" stroke-width="13"/><ellipse cx="151" cy="97" rx="59" ry="12" fill="#6b3f2a"/><path d="M130 72q-12-16 0-30M154 68q-12-18 0-34M178 72q-12-16 0-30" fill="none" stroke="#fff" stroke-width="6" stroke-linecap="round" opacity=".8"/>', "#f3d3a8");
const SHOP = art('<rect y="186" width="320" height="54" fill="#3f5a7a"/><rect x="70" y="76" width="180" height="116" fill="#fbf3e4"/><path d="M58 70h204l14 36H44z" fill="#e4684f"/><path d="M98 70h40l-4 36H88zM182 70h40l10 36h-46z" fill="#fff"/><rect x="92" y="122" width="72" height="50" rx="4" fill="#ffd36e"/><rect x="186" y="118" width="42" height="74" rx="4" fill="#7a4b34"/><circle cx="262" cy="36" r="16" fill="#ffe9b0"/>', "#5c7fa8");

export function createMockTransport(): PilotTransport {
  return {
    async run(input: RunAgentInput, emit: (e: BaseEvent) => void, signal?: AbortSignal) {
      const e = (ev: Record<string, unknown>) => emit(ev as unknown as BaseEvent);
      const { threadId, runId } = input;
      const say = async (text: string) => {
        const messageId = id("msg");
        e({ type: "TEXT_MESSAGE_START", messageId, role: "assistant" });
        for (const piece of text.match(/.{1,7}/gs) ?? []) {
          e({ type: "TEXT_MESSAGE_CONTENT", messageId, delta: piece });
          await sleep(18 + Math.random() * 30, signal);
        }
        e({ type: "TEXT_MESSAGE_END", messageId });
      };
      const tool = async (name: string, args: Record<string, unknown>, result: string, ms = 900) => {
        const toolCallId = id("call");
        e({ type: "TOOL_CALL_START", toolCallId, toolCallName: name });
        e({ type: "TOOL_CALL_ARGS", toolCallId, delta: JSON.stringify(args) });
        e({ type: "TOOL_CALL_END", toolCallId });
        await sleep(ms, signal);
        e({ type: "TOOL_CALL_RESULT", messageId: id("tool"), toolCallId, content: result });
        return toolCallId;
      };

      // Se cayó la red en este hilo: falla unas veces y al volver manda el hilo como quedó.
      const cut = dropped.get(threadId);
      if (cut && !input.messages.length) {
        if (cut.fails-- > 0) {
          await sleep(200, signal);
          throw new TypeError("Failed to fetch");
        }
        dropped.delete(threadId);
        e({ type: "RUN_STARTED", threadId, runId });
        e({ type: "MESSAGES_SNAPSHOT", messages: cut.messages });
        e({ type: "RUN_FINISHED", threadId, runId, outcome: { type: "success" } });
        return;
      }

      e({ type: "RUN_STARTED", threadId, runId });
      // El estado del agente: el modelo y sus opciones (lo pinta el plugin `modelPicker`).
      e({ type: "STATE_SNAPSHOT", snapshot: { model: { current: model, options: MODELS } } });
      await sleep(400, signal);

      // Contestaron la aprobación.
      const answer = input.resume?.[0];
      const open = paused.get(threadId);
      if (answer && open) {
        paused.delete(threadId);
        const approved = answer.status === "resolved" && (answer.payload as { approved?: boolean })?.approved;
        if (approved) {
          await sleep(1200, signal);
          e({ type: "TOOL_CALL_RESULT", messageId: id("tool"), toolCallId: open.toolCallId, content: "ok en 1.8 s" });
          await say(`${open.screen ? `Veo que estás en **${open.screen}**. ` : ""}Así van:\n\n${CRONS_TABLE}\n\nEl **monitor** falló por *timeout* contra la base. [Ver el monitor](#cron-monitor)\n\nLa purga ya corrió (corrida \`manual\`, 1.8 s, 312 notificaciones borradas).\n\nSi quieres, puedo:\n- Reintentar el monitor\n- Subirle el timeout a 30 s\n- Dejarlo así`);
        } else {
          e({ type: "TOOL_CALL_RESULT", messageId: id("tool"), toolCallId: open.toolCallId, content: "Rechazado por la persona." });
          await say("No corrí la purga. Cuando quieras, me dices.");
        }
        e({ type: "RUN_FINISHED", threadId, runId, outcome: { type: "success" }, usage: [{ model: "demo", inputTokens: 16_200, outputTokens: 2_200 }] });
        return;
      }

      const text = input.messages.map((m) => (typeof m.content === "string" ? m.content : "")).join(" ");
      if (!text) {
        // Abrir el hilo: aquí no se guarda nada, así que no hay historia que mandar.
        e({ type: "MESSAGES_SNAPSHOT", messages: [] });
        e({ type: "RUN_FINISHED", threadId, runId, outcome: { type: "success" } });
        return;
      }

      if (/landing|página|pagina|page/i.test(text)) {
        // Una página que se arma en vivo: la escucha el plugin `livePage` (CUSTOM ghosty.page).
        const page = (v: Record<string, unknown>) => e({ type: "CUSTOM", name: "ghosty.page", value: v });
        const pageId = id("page");
        const sections = [
          { id: "hero", title: "Portada" },
          { id: "menu", title: "Menú" },
          { id: "contacto", title: "Contacto" },
        ];
        await say("Armo tu landing.");
        page({ event: "page-plan", pageId, title: "Café Brasa Nocturna", sections });
        for (const s of sections) {
          page({ event: "section-building", pageId, id: s.id });
          await sleep(900, signal);
          page({ event: "section", pageId, id: s.id, ok: true, html: `<section>${s.title}</section>` });
        }
        page({ event: "page-ready", pageId, n: 1, url: "https://example.com/cafe", title: "Café Brasa Nocturna", seconds: 3 });
        await say("Lista: tres secciones (portada, menú y contacto).");
        e({ type: "RUN_FINISHED", threadId, runId, outcome: { type: "success" } });
        return;
      }

      if (/red|internet|offline|connection/i.test(text)) {
        const reply = "La red se cayó a media respuesta y el trabajo siguió en el servidor. Al volver, el hilo se abrió solo y aquí está completo.";
        dropped.set(threadId, { fails: 2, messages: [{ id: input.messages[0].id, role: "user", content: text }, { id: id("msg"), role: "assistant", content: reply }] });
        await say("La red se cayó a media");
        throw new TypeError("network error");
      }

      if (/anuncio|propon|\bad\b/i.test(text)) {
        // Dos preguntas con recomendación: el mismo bloque `ask-user`, con `best`, `details` y `next`.
        const ask = {
          question: "¿Qué sale en tu anuncio?",
          options: ["La taza", "El local"],
          best: 0,
          details: [{ line: "Vapor, café recién servido y tu precio.", image: CUP }, { line: "Tu fachada de noche, con la luz prendida.", image: SHOP }],
          next: [{ question: "¿Cómo cierra?", options: ["Con tu dirección", "Con una promoción"], best: 1, details: [{ line: "«Estamos en la esquina del parque.»" }, { line: "«El segundo café va por nuestra cuenta.»" }] }],
        };
        await say(`Te propongo dos caminos.\n\n\`\`\`ask-user\n${JSON.stringify(ask)}\n\`\`\``);
        e({ type: "RUN_FINISHED", threadId, runId, outcome: { type: "success" } });
        return;
      }

      if (/cafeter/i.test(text)) {
        await sleep(500, signal);
        await say("1. Café Brasa Nocturna\n2. Grano & Calle\n3. Cúmulo Café");
        e({ type: "RUN_FINISHED", threadId, runId, outcome: { type: "success" } });
        return;
      }

      // La tarjeta con una fecha ISO en el título (como la arma gs para `calendar_create`).
      if (/agenda|recordatorio|calendar/i.test(text)) {
        await say("Lo agendo en tu calendario.");
        const toolCallId = id("call");
        e({ type: "TOOL_CALL_START", toolCallId, toolCallName: "calendar_create" });
        e({ type: "TOOL_CALL_ARGS", toolCallId, delta: JSON.stringify({ titulo: "URGENTE: Pagar la tarjeta de crédito", inicio: "2026-11-02T11:00:00-06:00" }) });
        e({ type: "TOOL_CALL_END", toolCallId });
        const interruptId = id("int");
        paused.set(threadId, { interruptId, toolCallId });
        e({
          type: "RUN_FINISHED",
          threadId,
          runId,
          outcome: {
            type: "interrupt",
            interrupts: [
              {
                id: interruptId,
                reason: "confirmation",
                message: "Agendar «URGENTE: Pagar la tarjeta de crédito» el 2026-11-02T11:00:00-06:00",
                toolCallId,
                expiresAt: new Date(Date.now() + 10 * 60_000).toISOString(),
                responseSchema: { type: "object", properties: { approved: { type: "boolean" } }, required: ["approved"] },
              },
            ],
          },
        });
        return;
      }

      if (/cron|monitor|purga|falló|fallo|run|fail/i.test(text)) {
        await say("Reviso tus crons.");
        await tool("list_crons", {}, "3 crons");
        await say("Leo el historial del monitor.");
        await tool("get_cron_runs", { job: "monitor", limit: 5 }, "5 corridas", 1100);
        await say("La purga de notificaciones lleva un día sin correr: te pido permiso para correrla.");
        const toolCallId = id("call");
        e({ type: "TOOL_CALL_START", toolCallId, toolCallName: "run_cron" });
        e({ type: "TOOL_CALL_ARGS", toolCallId, delta: JSON.stringify({ job: "purge-notifications" }) });
        e({ type: "TOOL_CALL_END", toolCallId });
        const interruptId = id("int");
        const screen = input.context.find((c) => c.description === "screen")?.value;
        paused.set(threadId, { interruptId, toolCallId, screen });
        e({
          type: "RUN_FINISHED",
          threadId,
          runId,
          outcome: {
            type: "interrupt",
            interrupts: [
              {
                id: interruptId,
                reason: "confirmation",
                message: "Correr ahora la purga de notificaciones (purge-notifications)",
                toolCallId,
                expiresAt: new Date(Date.now() + 15 * 60_000).toISOString(),
                responseSchema: { type: "object", properties: { approved: { type: "boolean" } }, required: ["approved"] },
              },
            ],
          },
        });
        return;
      }

      await say(
        `Recibí: «${text.slice(0, 80)}».\n\nEsto es el **playground** de Ghosty Autopilot: el agente es de mentira, pero habla **AG-UI** de verdad. Prueba con *«¿por qué falló el monitor?»* para ver pasos y una tarjeta de aprobación.\n\n\`\`\`ts\nimport { Piloto, createAgUiTransport } from "ghostykit";\nimport "ghostykit/styles.css";\n\n<Piloto transport={createAgUiTransport({ url: "/api/agent" })} />\n\`\`\``,
      );
      e({ type: "RUN_FINISHED", threadId, runId, outcome: { type: "success" } });
    },
  };
}
