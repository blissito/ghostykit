// El hook: corre runs AG-UI por el transporte y los reduce al estado del chat. Arma cada
// `RunAgentInput` (hilo, run, mensaje nuevo, contexto, respuestas a aprobaciones) y traduce los
// efectos del reductor a callbacks de la app.
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { BaseEvent, Message, RunAgentInput } from "@ag-ui/core";
import {
  beginSend,
  beginSteer,
  createPilotState,
  dropLastExchange,
  lastUserTurn,
  markSubagent,
  prependHistory,
  queueMessage,
  reduceAgUiEvent,
  resolvePermission,
  sendFailed,
  stopTurn,
  subagentsOf,
  takeQueued,
  unqueue as unqueueState,
} from "../core/reducer";
import type { Attachment, Decision, HistoryPage, PermissionRequest, PilotState, Reference, SubagentTask, Turn } from "../core/types";
import { createKeep, type Keep, type KeepStore } from "../core/keep";
import { PilotHttpError, type PilotTransport } from "../transport";

export interface TurnDoneInfo {
  /** El texto final de la respuesta. */
  text: string;
  runId?: string;
  /** Cuánto tardó. */
  seconds?: number;
  /** El run terminó en RUN_ERROR. */
  error?: string;
  /** El run se detuvo a pedir aprobación. */
  interrupted?: boolean;
}

/** El inicio o el fin de un turno de este cliente. */
export type TurnEvent = { type: "start" } | { type: "done"; info: TurnDoneInfo };

export interface UsePilotOptions {
  /** El hilo (AG-UI `threadId`). Con él, al montar se pide el hilo guardado (MESSAGES_SNAPSHOT). Sin él, hilo nuevo. */
  threadId?: string;
  /** Turnos para pintar de entrada (sin pedirlos al servidor). */
  initialTurns?: Turn[];
  /**
   * Lo que el usuario ve en pantalla: viaja en CADA run como `context` de AG-UI. Un objeto da una
   * entrada por llave (`{description: llave, value: JSON}`); una función se evalúa al mandar.
   */
  context?: unknown | (() => unknown);
  onTurnStart?: () => void;
  /** Fin de turno con su texto: aquí la app re-lee datos, repinta efectos, avisa. */
  onTurnDone?: (info: TurnDoneInfo) => void;
  /** El servidor bautizó el hilo (`CUSTOM ghosty.title`). */
  onTitle?: (title?: string) => void;
  /** Cada evento AG-UI crudo, antes del reductor (analítica, STATE_*, CUSTOM propios). */
  onEvent?: (event: BaseEvent) => void;
  /** Un mensaje que sale solo en cuanto el hilo está abierto (p. ej. `?enviar=1` con la pregunta en la URL). */
  initialPrompt?: string;
  /** Cada run que sale (analítica). */
  onSend?: (input: RunAgentInput) => void;
  /** Cambió lo que espera turno (se formó, salió, lo quitaron o lo corrigieron): la app puede avisarle a los demás. */
  onQueue?: (queued: PilotState["queued"]) => void;
  /** El estado del agente cambió (`STATE_SNAPSHOT` / `STATE_DELTA` ya aplicado). */
  onState?: (state: Record<string, unknown>) => void;
  /**
   * Steer: mandar con el run vivo (docs/protocol.md §6). Default: lo que diga el agente en
   * `state.caps.steer`. Sin steer, mandar mientras corre no hace nada.
   */
  steer?: boolean;
  /** El servidor también toma archivos con el run vivo. Sin esto, un mensaje con archivos no sale mientras corre. */
  steerFiles?: boolean;
  /**
   * Trae los mensajes anteriores a `before` (el cursor de `CUSTOM ghosty.history`), p. ej. del REST de
   * lectura de la app. Las páginas empiezan en un mensaje del usuario.
   */
  loadOlder?: (before: string | undefined) => Promise<{ messages: Message[] } & HistoryPage>;
  /**
   * Lo que viaja en `forwardedProps` de cada run, además de lo del protocolo (`cancel`, `steer`,
   * `stopSubagent`), p. ej. `{permissions: "ask"}` en gs. Una función se evalúa al mandar.
   */
  forwardedProps?: Record<string, unknown> | (() => Record<string, unknown>);
  /**
   * Lo escrito sobrevive a recargar la página: el borrador (en `<Piloto>`), el mensaje que iba en camino y los que
   * esperaban turno. `true` lo guarda en el navegador; o tu propio almacén. Apagado de origen: guarda texto de la
   * persona. Va por hilo: al volver, pasa el mismo `threadId`. Los adjuntos no se guardan.
   */
  keep?: boolean | KeepStore;
  /**
   * El timbre: conecta aquí tu WebSocket o tus avisos y llama a `ring()` cuando algo cambió en el hilo (sin datos).
   * El kit junta los seguidos y vuelve a leer el hilo; si está ocupado, al desocuparse. Regresa cómo desconectar.
   */
  wake?: (ring: () => void) => (() => void) | void;
}

export interface SendOptions {
  references?: Reference[];
}

export interface Pilot {
  state: PilotState;
  threadId: string;
  send: (text: string, attachments?: Attachment[], opts?: SendOptions) => Promise<void>;
  /** Detiene el run: corta la conexión (el servidor corta el run). */
  stop: () => void;
  /** Quita un mensaje en espera; con `edit` regresa a la caja para corregirlo. */
  unqueue: (index: number, opts?: { edit?: boolean }) => void;
  /** Reintenta el último mensaje. */
  retry: () => void;
  /** Contesta una tarjeta. Cuando ya están contestadas TODAS las abiertas, sale el `resume`. */
  respondPermission: (id: string, approved: boolean) => void;
  /** Anota la decisión bajo la respuesta y retira la tarjeta (tras su sello). */
  recordDecision: (id: string, status: Decision["status"], asked?: PermissionRequest) => void;
  /** Una tarjeta venció sin contestarse: se anota y su interrupt viaja como `cancelled` en el siguiente run. */
  expirePermission: (id: string) => void;
  /** Se puede mandar con el run vivo (steer). */
  canSteer: boolean;
  /** Antepone la página anterior del hilo (si hay `loadOlder` y `state.history.hasMoreBefore`). */
  loadOlder: () => Promise<void>;
  loadingOlder: boolean;
  /** Los subagentes del agente (`state.subagents.tasks`), al día con cada STATE_SNAPSHOT/DELTA. */
  subagents: SubagentTask[];
  /** Detiene un subagente (`forwardedProps.stopSubagent`). No toca el run vivo. */
  stopSubagent: (taskId: string) => Promise<void>;
  /**
   * Vuelve a pedir el hilo (POST sin mensaje → snapshot + estado + run vivo). Para cuando la app sabe
   * por fuera que algo cambió (p. ej. el bus `/me/events` avisa que un subagente terminó).
   */
  refresh: () => Promise<void>;
  /** Vuelve a leer el hilo (igual que `refresh`): para una reconexión que decide la app (p. ej. su bus de eventos). */
  reconnect: () => Promise<void>;
  /** true mientras se abre un hilo existente (antes de su snapshot): no hay que enseñar el inicio vacío. */
  opening: boolean;
  /** Escucha el inicio y el fin de cada turno de este cliente. Regresa cómo dejar de escuchar. */
  onTurn: (listener: (event: TurnEvent) => void) => () => void;
  /** Escucha cada evento AG-UI de este piloto (como `onEvent`, pero desde afuera). Regresa cómo dejar de escuchar. */
  subscribe: (listener: (event: BaseEvent) => void) => () => void;
  /** Continúa el run que el servidor cortó (`state.cutRun`): `forwardedProps.continueRun`. */
  continueRun: () => Promise<void>;
}

/** Cuánto se espera entre cada intento de volver a abrir el hilo; el primero sale de inmediato. */
const HEAL_WAITS = [0, 1000, 2000, 4000, 8000, 15000];
/** Lo que tarda un despliegue. Después se dice que no hay conexión, y al volver internet se intenta otra vez. */
const HEAL_MS = 60_000;
/** Un 500 suele ser un error de verdad, no un servidor que está regresando: se insiste poco. */
const HEAL_TRIES_500 = 3;
/** Una conexión que duró esto no cuenta como otra falla seguida. */
const STEADY_MS = 10_000;
const RING_MS = 250;

/** Un mensaje que salió sin saber si llegó: antes de repetirlo se busca en el hilo. */
type Lost = { id: string; text: string; attachments: Attachment[]; seen: number; tries: number };
type Heal = { n: number; since: number; lost?: Lost; reason?: string };

/** ¿La falla es de la conexión (red, 5xx) y no el servidor diciendo que no? */
const isOutage = (err: unknown) => {
  const status = (err as { status?: unknown } | null)?.status; // también el error propio de un transporte de la app
  return typeof status !== "number" || !status || status >= 500;
};
const countText = (messages: { role: string; content?: unknown; text?: string }[], text: string) =>
  messages.filter((m) => m.role === "user" && (m.text ?? fromUserMessage(m.content).text) === text).length;

/** A la tercera vez que el servidor rechaza un mensaje en espera, se deja de insistir. */
const MAX_QUEUE_TRIES = 3;

const CUT = "Se cortó la conexión con el agente.";

/** Espera que se corta al cancelar, y de inmediato si vuelve internet. */
const pause = (ms: number, signal: AbortSignal) =>
  new Promise<void>((resolve) => {
    const end = () => {
      clearTimeout(timer);
      signal.removeEventListener("abort", end);
      if (typeof window !== "undefined") window.removeEventListener("online", end);
      resolve();
    };
    const timer = setTimeout(end, ms);
    signal.addEventListener("abort", end);
    if (typeof window !== "undefined") window.addEventListener("online", end);
  });

const uuid = () => {
  const c = (globalThis as { crypto?: Crypto }).crypto;
  if (c?.randomUUID) return c.randomUUID();
  // Respaldo para contextos sin randomUUID.
  return "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx".replace(/[xy]/g, (ch) => {
    const r = (Math.random() * 16) | 0;
    return (ch === "x" ? r : (r & 0x3) | 0x8).toString(16);
  });
};

/** El contexto de la app como `context` de AG-UI: `[{description, value}]`, `value` siempre texto. */
export function toAgUiContext(ctx: unknown): RunAgentInput["context"] {
  if (ctx === undefined || ctx === null) return [];
  if (Array.isArray(ctx) && ctx.every((c) => c && typeof c === "object" && "description" in c && "value" in c)) return ctx as RunAgentInput["context"];
  const str = (v: unknown) => (typeof v === "string" ? v : JSON.stringify(v));
  if (typeof ctx === "object" && !Array.isArray(ctx)) return Object.entries(ctx as Record<string, unknown>).filter(([, v]) => v !== undefined).map(([k, v]) => ({ description: k, value: str(v) }));
  return [{ description: "context", value: str(ctx) }];
}

/** El mensaje del usuario como mensaje AG-UI (texto + adjuntos como partes). */
function userMessage(text: string, attachments: Attachment[]): RunAgentInput["messages"][number] {
  if (!attachments.length) return { id: uuid(), role: "user", content: text };
  const parts: unknown[] = text ? [{ type: "text", text }] : [];
  for (const a of attachments) {
    const type = a.mimeType.startsWith("image/") ? "image" : a.mimeType.startsWith("audio/") ? "audio" : "document";
    parts.push({ type, mimeType: a.mimeType, ...(a.name ? { filename: a.name } : {}), source: a.url ? { type: "url", value: a.url } : { type: "data", value: a.data ?? "", mimeType: a.mimeType } });
  }
  return { id: uuid(), role: "user", content: parts } as RunAgentInput["messages"][number];
}

/** El texto y los adjuntos de vuelta desde el `content` de un mensaje AG-UI del usuario. */
function fromUserMessage(content: unknown): { text: string; attachments: Attachment[] } {
  if (typeof content === "string") return { text: content, attachments: [] };
  const parts = Array.isArray(content) ? (content as { type?: string; text?: string; mimeType?: string; filename?: string; source?: { type?: string; value?: string } }[]) : [];
  const text = parts.filter((p) => p?.type === "text").map((p) => p.text ?? "").join("");
  const attachments = parts
    .filter((p) => p && p.type !== "text" && p.source)
    .map((p) => ({ mimeType: p.mimeType ?? "application/octet-stream", ...(p.filename ? { name: p.filename } : {}), ...(p.source!.type === "url" ? { url: p.source!.value } : { data: p.source!.value }) }));
  return { text, attachments };
}

export function usePilot(transport: PilotTransport | null, opts: UsePilotOptions = {}): Pilot {
  const [state, setState] = useState<PilotState>(() => createPilotState(opts.initialTurns ?? []));
  const ref = useRef(state);
  const optsRef = useRef(opts);
  optsRef.current = opts;
  const transportRef = useRef(transport);
  transportRef.current = transport;
  const [threadId] = useState(() => opts.threadId ?? uuid());
  // Abriendo un hilo existente: mientras llega su snapshot no se enseña el inicio vacío (parpadeaba).
  const [opening, setOpening] = useState(() => Boolean(opts.threadId && transport));
  const ctrl = useRef<AbortController | null>(null);
  /** El `runId` del run que este cliente arrancó y sigue vivo (para detenerlo). */
  const liveRun = useRef<string | null>(null);
  /** Respuestas a tarjetas que esperan a las demás (un resume debe cubrirlas todas). */
  const answers = useRef(new Map<string, { status: "resolved" | "cancelled"; payload?: unknown }>());
  /** Cuántas veces se rechazó cada texto en espera (por el id del mensaje con que salió). */
  const queuedTries = useRef(new Map<string, number>());
  const flushRef = useRef<() => void>(() => {});
  const keepRef = useRef<Keep | null>(null);
  /** Se está reabriendo el hilo tras un corte: lo que se mande mientras tanto espera su turno. */
  const healing = useRef(false);
  /** Salió un mensaje y el servidor aún no contesta nada; `early`: se escribió otro mientras tanto. */
  const unheard = useRef<string | null>(null);
  const early = useRef(false);
  /** Se acabó la paciencia: al volver internet o la pestaña, se intenta otra vez. */
  const gaveUp = useRef<Heal | null>(null);
  const healRef = useRef<(h: Heal) => Promise<void>>(async () => {});
  /** El timbre sonó y falta leer el hilo; `reading`: ya se está leyendo. */
  const rung = useRef(false);
  const ringRef = useRef<() => void>(() => {});
  /** Quien escucha el inicio y el fin de cada turno de este cliente (los plugins de <Piloto>). */
  const turnListeners = useRef(new Set<(e: TurnEvent) => void>());
  const onTurn = useCallback((fn: (e: TurnEvent) => void) => {
    turnListeners.current.add(fn);
    return () => void turnListeners.current.delete(fn);
  }, []);
  /** Quien escucha cada evento AG-UI (los plugins de <Piloto>, devtools). */
  const listeners = useRef(new Set<(e: BaseEvent) => void>());
  const subscribe = useCallback((fn: (e: BaseEvent) => void) => {
    listeners.current.add(fn);
    return () => void listeners.current.delete(fn);
  }, []);

  /** Lo que lleva todo run: hilo, run nuevo y el contexto de la pantalla en este momento. */
  const baseInput = (): RunAgentInput => {
    const ctx = optsRef.current.context;
    return { threadId, runId: uuid(), messages: [], tools: [], context: toAgUiContext(typeof ctx === "function" ? (ctx as () => unknown)() : ctx), state: {}, forwardedProps: extraProps() };
  };
  const extraProps = (): Record<string, unknown> => {
    const f = optsRef.current.forwardedProps;
    return (typeof f === "function" ? f() : f) ?? {};
  };

  const commit = useCallback((next: PilotState) => {
    if (next === ref.current) return;
    const was = ref.current.queued;
    ref.current = next;
    setState(next);
    const o = optsRef.current;
    if (next.queued !== was) keepRef.current?.saveQueue(next.queued.filter((q) => !q.attachments?.length).map((q) => q.text).filter(Boolean));
    if (rung.current && !next.busy) ringRef.current();
    if (next.queued !== was && (next.queued.length || was.length)) o.onQueue?.(next.queued);
    for (const e of next.effects) {
      if (e.type === "turn-start") {
        o.onTurnStart?.();
        for (const fn of turnListeners.current) fn({ type: "start" });
      } else if (e.type === "turn-done") {
        const info: TurnDoneInfo = { text: e.text, runId: e.runId, seconds: e.seconds, error: e.error, interrupted: e.interrupted };
        o.onTurnDone?.(info);
        for (const fn of turnListeners.current) fn({ type: "done", info });
      }
      else if (e.type === "title") o.onTitle?.(e.title);
      else if (e.type === "state") o.onState?.(e.state);
    }
  }, []);

  /** Corre un run y reduce sus eventos. Si el stream se corta sin terminar, se reabre el hilo (snapshot). */
  const runNow = useCallback(
    async (partial: Pick<RunAgentInput, "messages"> & Partial<RunAgentInput>, reopening = false, heal?: Heal): Promise<void> => {
      const t = transportRef.current;
      if (!t) return;
      const input: RunAgentInput = { ...baseInput(), ...partial, forwardedProps: { ...extraProps(), ...partial.forwardedProps } };
      ctrl.current?.abort();
      const c = new AbortController();
      ctrl.current = c;
      gaveUp.current = null;
      if (!heal) healing.current = false;
      const steering = input.forwardedProps?.steer !== undefined && input.forwardedProps?.steer !== false;
      const userMsg = input.messages[0] as { id: string; content?: unknown } | undefined;
      // El run que se puede detener: el que este cliente arrancó (un steer se suma al que ya corre).
      if (!steering && (input.messages.length || input.resume?.length || input.forwardedProps?.continueRun)) liveRun.current = input.runId;
      optsRef.current.onSend?.(input);
      let ended = false;
      let gotEvent = false;
      const startedAt = Date.now();
      // El mensaje de este run (o el que se perdió antes y se está buscando): hasta saber que llegó.
      let lost = heal?.lost;
      if (userMsg) {
        const { text, attachments } = fromUserMessage(userMsg.content);
        // Su burbuja ya está en el hilo: antes de mandarlo había una menos.
        lost = { id: userMsg.id, text, attachments, seen: Math.max(0, countText(ref.current.turns, text) - 1), tries: (queuedTries.current.get(userMsg.id) ?? 0) + 1 };
        unheard.current = lost.id;
        if (!attachments.length) keepRef.current?.begin({ id: lost.id, text, seen: lost.seen });
      }
      const arrived = () => {
        if (lost) {
          keepRef.current?.end(lost.id);
          if (unheard.current === lost.id) unheard.current = null;
        }
        lost = undefined;
      };
      /** Volver a abrir el hilo tras un corte, con espera creciente. */
      const recover = (reason?: string, limit = Infinity) => {
        const long = Date.now() - startedAt > STEADY_MS && gotEvent;
        const h: Heal = heal && !long ? { ...heal, n: heal.n + 1 } : { n: Math.max(0, (lost?.tries ?? 1) - 1), since: Date.now() };
        if (h.n >= limit) return giveUp({ ...h, lost, reason });
        return healRef.current({ ...h, lost, reason });
      };
      const giveUp = (h: Heal) => {
        healing.current = false;
        gaveUp.current = { ...h, n: 0 };
        commit(sendFailed(ref.current, h.reason ?? CUT));
      };
      try {
        await t.run(
          input,
          (e) => {
            if (c.signal.aborted) return;
            gotEvent = true;
            // Contestó: el mensaje de este run llegó (el que se perdió antes se busca en el snapshot).
            if (userMsg) arrived();
            if (early.current) {
              early.current = false;
              setTimeout(() => earlyRef.current(), 0);
            }
            if (healing.current && (!lost || e.type === "MESSAGES_SNAPSHOT")) healing.current = false;
            if (ref.current.reconnecting) commit({ ...ref.current, reconnecting: false, effects: [] });
            optsRef.current.onEvent?.(e);
            for (const fn of listeners.current) fn(e);
            if (e.type === "RUN_FINISHED" || e.type === "RUN_ERROR") {
              ended = true;
              liveRun.current = null;
            }
            commit(reduceAgUiEvent(ref.current, e as never));
            if (lost && e.type === "MESSAGES_SNAPSHOT") {
              const messages = ((e as unknown as { messages?: Message[] }).messages ?? []) as { id?: string; role: string; content?: unknown }[];
              const l = lost;
              arrived();
              if (messages.some((m) => m.role === "user" && m.id === l.id) || countText(messages, l.text) > l.seen) return;
              // No llegó: espera su turno, antes que los demás, y sale al terminar esta lectura.
              const s = ref.current;
              commit({ ...s, turnStartedAt: 0, queued: [{ id: l.id, text: l.text, ...(l.attachments.length ? { attachments: l.attachments } : {}), tries: l.tries }, ...s.queued], effects: [] });
            }
          },
          c.signal,
        );
      } catch (err) {
        if (c.signal.aborted) return;
        // Se fue la conexión (o el servidor está regresando): se vuelve a abrir el hilo. Un 4xx es un no, y se enseña.
        const outage = isOutage(err) || (gotEvent && !(err instanceof PilotHttpError));
        if (outage && (!lost || lost.tries < MAX_QUEUE_TRIES)) {
          const status = err instanceof PilotHttpError ? err.status : 0;
          return recover(gotEvent || !(err instanceof Error) || !err.message ? undefined : err.message, status === 500 ? HEAL_TRIES_500 : Infinity);
        }
        arrived();
        const code = err instanceof PilotHttpError ? err.code : undefined;
        // El run al que se quería sumar ya terminó: el mensaje sale como run normal.
        if (code === "run_not_live" && steering && userMsg) {
          const { text, attachments } = fromUserMessage(userMsg.content);
          let s = ref.current;
          for (let i = s.turns.length - 1; i >= 0; i--) {
            if (s.turns[i].role === "user" && s.turns[i].text === text) {
              s = { ...s, turns: [...s.turns.slice(0, i), ...s.turns.slice(i + 1)] };
              break;
            }
          }
          commit({ ...s, busy: false, turnStartedAt: 0, effects: [] });
          return sendNew(text, attachments);
        }
        // Ya no había nada que continuar (otro cliente lo hizo, o el hilo siguió): la franja se va sin error.
        if (code === "nothing_to_continue") {
          liveRun.current = null;
          commit({ ...ref.current, busy: false, turnStartedAt: 0, cutRun: null, effects: [] });
          return;
        }
        // Ya hay un run vivo, o aprobaciones sin contestar: el mensaje queda en espera (sale solo al
        // terminar ese run, gs-agui 1 §0.7b-6) y se abre el hilo para seguir el run o ver las tarjetas.
        if ((code === "run_active" || code === "interrupt_pending") && !reopening) {
          if (userMsg) {
            const { text, attachments } = fromUserMessage(userMsg.content);
            const tries = (queuedTries.current.get(input.messages[0].id) ?? 0) + 1;
            if (tries < MAX_QUEUE_TRIES) {
              let s = queueMessage(ref.current, text, attachments, tries);
              // Si no era un steer, el reloj del turno era de este mensaje: todavía no empieza.
              if (!steering) s = { ...s, busy: false, turnStartedAt: 0 };
              commit({ ...s, notice: null });
            } else {
              // Ya se intentó varias veces: la burbuja se queda con el error (y «Reintentar»).
              commit(sendFailed(ref.current, err instanceof Error && err.message ? err.message : "No se pudo mandar el mensaje."));
              return;
            }
          } else commit({ ...ref.current, notice: err instanceof Error ? err.message : null, effects: [] });
          return runNow({ messages: [] }, true);
        }
        // Un steer que no entró no detiene el run: se vuelve a leer el hilo (el snapshot dice si quedó).
        if (steering && !reopening) {
          commit({ ...ref.current, notice: err instanceof Error && err.message ? err.message : null, effects: [] });
          return runNow({ messages: [] }, true);
        }
        const failed = sendFailed(ref.current, err instanceof Error && err.message ? err.message : "No se pudo hablar con el agente.");
        commit(err instanceof PilotHttpError ? { ...failed, httpError: { status: err.status, ...(err.code ? { code: err.code } : {}), message: err.message, ...(err.headers ? { headers: err.headers } : {}) } } : failed);
        return;
      }
      if (c.signal.aborted) return;
      if (ended) {
        healing.current = false;
        // Se leyó el hilo pero el servidor no lo mandó: no hay cómo saber si el mensaje llegó, así que no se repite solo.
        if (lost) {
          arrived();
          commit(sendFailed(ref.current, heal?.reason ?? CUT));
          return;
        }
        // Lo que esperaba a que terminara este run sale ahora.
        if (ref.current.queued.length) setTimeout(() => flushRef.current(), 0);
        return;
      }
      // Se cortó a media respuesta (red, deploy): el hilo vive en el servidor, se pide de nuevo.
      return recover();
    },
    [commit, threadId],
  );

  healRef.current = async (h) => {
    const fail = () => {
      healing.current = false;
      gaveUp.current = { ...h, n: 0 };
      commit(sendFailed(ref.current, h.reason ?? CUT));
    };
    if (Date.now() - h.since > HEAL_MS) return fail();
    healing.current = true;
    const wait = HEAL_WAITS[Math.min(h.n, HEAL_WAITS.length - 1)];
    if (wait) {
      if (!ref.current.reconnecting) commit({ ...ref.current, reconnecting: true, effects: [] });
      ctrl.current?.abort();
      const c = new AbortController();
      ctrl.current = c;
      await pause(wait, c.signal);
      if (c.signal.aborted) return;
    }
    return runNow({ messages: [] }, true, h);
  };

  // Ya se había dicho «sin conexión» y volvió internet, o la persona regresó a la pestaña: se intenta otra vez.
  useEffect(() => {
    if (typeof window === "undefined") return;
    const again = () => {
      const h = gaveUp.current;
      if (!h || ref.current.busy || document.visibilityState === "hidden") return;
      gaveUp.current = null;
      commit({ ...ref.current, error: null, reconnecting: true, effects: [] });
      void healRef.current({ ...h, n: 0, since: Date.now() });
    };
    window.addEventListener("online", again);
    document.addEventListener("visibilitychange", again);
    return () => {
      window.removeEventListener("online", again);
      document.removeEventListener("visibilitychange", again);
    };
  }, [commit]);

  // El timbre: varios avisos seguidos son una lectura, y la primera no se empuja más lejos con cada aviso.
  const wake = opts.wake;
  useEffect(() => {
    if (!wake) return;
    let timer: ReturnType<typeof setTimeout> | null = null;
    let reading = false;
    const ring = () => {
      rung.current = true;
      if (timer || reading) return;
      timer = setTimeout(() => {
        timer = null;
        // Ocupado: `commit` vuelve a tocar en cuanto se desocupe.
        if (ref.current.busy || healing.current) return;
        rung.current = false;
        reading = true;
        void runNow({ messages: [] }, true).finally(() => {
          reading = false;
          if (rung.current) ring();
        });
      }, RING_MS);
    };
    ringRef.current = ring;
    const off = wake(ring);
    return () => {
      if (timer) clearTimeout(timer);
      rung.current = false;
      ringRef.current = () => {};
      off?.();
    };
  }, [wake, runNow]);

  // Abrir un hilo existente: su historia y, si está en pausa, sus tarjetas. Con `initialPrompt`, ese
  // mensaje sale en cuanto el hilo está abierto (y su run vivo, si había, terminó).
  const sentInitial = useRef(false);
  useEffect(() => {
    if (!transport) return;
    let alive = true;
    const sendInitial = () => {
      const prompt = optsRef.current.initialPrompt;
      if (!alive || !prompt || sentInitial.current) return;
      sentInitial.current = true;
      void sendRef.current(prompt);
    };
    const keep = opts.keep ? createKeep(threadId, opts.keep) : null;
    keepRef.current = keep;
    if (opts.threadId) {
      setOpening(true)
      // Lo que iba en camino al recargar se busca en el hilo; lo que esperaba turno vuelve a esperar.
      const sent = keep?.pending();
      const texts = ref.current.queued.length ? [] : (keep?.queue() ?? []);
      if (texts.length) commit({ ...ref.current, queued: texts.map((text) => ({ text, tries: 0 })), effects: [] });
      void runNow({ messages: [] }, true, sent ? { n: 0, since: Date.now(), lost: { ...sent, attachments: [], tries: 1 } } : undefined)
        .catch(() => undefined)
        .finally(() => alive && setOpening(false))
        .then(sendInitial)
    }
    // En un tick: el doble montaje de StrictMode no lo manda dos veces ni lo aborta.
    else setTimeout(sendInitial, 0);
    return () => {
      alive = false;
      ctrl.current?.abort();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [transport]);

  /** Las tarjetas abiertas que el siguiente run debe cerrar (las que se ignoraron o vencieron). */
  const pendingResume = () => [
    ...ref.current.permissions.filter((p) => !answers.current.has(p.id)).map((p) => ({ interruptId: p.id, status: "cancelled" as const })),
    ...[...answers.current.entries()].map(([interruptId, a]) => ({ interruptId, ...a })),
  ];

  const sendRef = useRef<(text: string) => Promise<void>>(async () => {});
  const steerOn = () => optsRef.current.steer ?? ((ref.current.agentState.caps as { steer?: unknown } | undefined)?.steer === true);

  const send = useCallback(
    async (text: string, attachments: Attachment[] = [], _extra: SendOptions = {}) => {
      if (!transportRef.current) return;
      // Sin conexión por un momento: se forma y sale en cuanto el hilo abra.
      if (healing.current) {
        commit({ ...ref.current, queued: [...ref.current.queued, { text, ...(attachments.length ? { attachments } : {}), tries: 0 }], effects: [] });
        return;
      }
      if (ref.current.busy) {
        // Steer: el mensaje entra al run que corre; con archivos, sólo si el servidor los toma (`steerFiles`).
        // Sin el id del run vivo, `steer: true` = «el run vivo del hilo».
        const live = liveRun.current ?? ref.current.runId ?? true;
        if (!steerOn() || (attachments.length ? !optsRef.current.steerFiles : !text.trim())) return;
        // El mensaje anterior aún no tiene respuesta: meter otro cortaría su envío. Se forma y entra en cuanto contesten.
        if (unheard.current) {
          early.current = true;
          commit({ ...ref.current, queued: [...ref.current.queued, { text, ...(attachments.length ? { attachments } : {}), tries: 0 }], effects: [] });
          return;
        }
        commit(beginSteer(ref.current, text, attachments));
        await runNow({ messages: [userMessage(text, attachments)], forwardedProps: { steer: live } });
        return;
      }
      await sendNew(text, attachments);
    },
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [commit, runNow],
  );

  sendRef.current = (text: string) => send(text);

  /** Un run nuevo con el mensaje. `tries`: cuántas veces ya se rechazó (mensajes en espera). */
  const sendNew = useCallback(
    async (text: string, attachments: Attachment[], tries = 0, id?: string) => {
      // Mandar un mensaje con tarjetas abiertas las descarta (AG-UI pide cerrarlas en el mismo run).
      const resume = pendingResume();
      answers.current.clear();
      let s = ref.current;
      for (const p of s.permissions) s = resolvePermission(s, p.id, "cancelled");
      commit(beginSend(s, text, attachments));
      const msg = userMessage(text, attachments);
      if (id) msg.id = id;
      if (tries) queuedTries.current.set(msg.id, tries);
      try {
        await runNow({ messages: [msg], ...(resume.length ? { resume } : {}) });
      } finally {
        queuedTries.current.delete(msg.id);
      }
    },
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [commit, runNow],
  );

  // Con archivos salen de uno en uno: juntos pueden pasar del tope que acepta el servidor. Los demás entran en cuanto contesten.
  const takeTurn = (s: PilotState) => {
    const all = takeQueued(s);
    if (!optsRef.current.steerFiles || !steerOn() || all.queued.length < 2 || !all.queued.some((q) => q.attachments?.length)) return all;
    early.current = true;
    return { state: { ...all.state, queued: all.queued.slice(1) }, queued: all.queued.slice(0, 1) };
  };

  // Lo que se escribió antes de la primera respuesta entra al turno que ya corre (si ya terminó, sale como los demás).
  const earlyRef = useRef(() => {});
  earlyRef.current = () => {
    const s = ref.current;
    if (!s.queued.length || !s.busy || !steerOn() || (!optsRef.current.steerFiles && s.queued.some((q) => q.attachments?.length))) return;
    const { state: next, queued } = takeTurn(s);
    commit(next);
    void send(queued.map((q) => q.text).filter(Boolean).join("\n\n"), queued.flatMap((q) => q.attachments ?? []));
  };

  // Los mensajes en espera salen juntos, como un run normal, cuando ya no hay run ni tarjetas.
  flushRef.current = () => {
    const s = ref.current;
    if (!s.queued.length || s.busy || s.permissions.length || !transportRef.current) return;
    const { state: next, queued } = takeTurn(s);
    commit(next);
    const text = queued.map((q) => q.text).filter(Boolean).join("\n\n");
    const attachments = queued.flatMap((q) => q.attachments ?? []);
    void sendNew(text, attachments, Math.max(...queued.map((q) => q.tries)), queued.length === 1 ? queued[0].id : undefined);
  };

  const unqueue = useCallback((index: number, opts: { edit?: boolean } = {}) => commit(unqueueState(ref.current, index, !!opts.edit)), [commit]);

  const stop = useCallback(() => {
    // Dejar de leer NO detiene el run (desconectarse nunca cancela): se pide explícito.
    // `cancel` es el runId con el que se arrancó el run (docs/protocol.md §6): el que mandó este cliente
    // o, si se enganchó a uno vivo al abrir el hilo, el de su RUN_STARTED.
    healing.current = false;
    unheard.current = null;
    early.current = false;
    const going = keepRef.current?.pending();
    if (going) keepRef.current?.end(going.id);
    const run = liveRun.current ?? (ref.current.busy ? ref.current.runId : null);
    liveRun.current = null;
    ctrl.current?.abort();
    ctrl.current = null;
    commit(stopTurn(ref.current));
    const t = transportRef.current;
    if (!t || !run) return;
    const input = baseInput();
    void t
      // El servidor puede contestar el cancel con el hilo ya cerrado (`MESSAGES_SNAPSHOT`, docs/protocol.md §6):
      // ahí viene lo que el agente dice que quedó. Si la persona ya mandó otra cosa, ese run manda.
      .run({ ...input, forwardedProps: { ...input.forwardedProps, cancel: run } }, (e) => {
        if (e.type === "MESSAGES_SNAPSHOT" && !ref.current.busy && transportRef.current === t) commit(reduceAgUiEvent(ref.current, e as never));
      })
      .catch(() => {});
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [commit, threadId]);

  const retry = useCallback(() => {
    const s = ref.current;
    const last = lastUserTurn(s.turns);
    if (!last || s.busy) return;
    commit(dropLastExchange(s));
    void send(last.text, last.attachments ?? []);
  }, [commit, send]);

  const sendAnswersIfComplete = useCallback(() => {
    const open = ref.current.permissions.filter((p) => !answers.current.has(p.id));
    if (open.length || !answers.current.size || ref.current.busy) return;
    const resume = [...answers.current.entries()].map(([interruptId, a]) => ({ interruptId, ...a }));
    answers.current.clear();
    commit(beginSend(ref.current, "", []));
    void runNow({ messages: [], resume });
  }, [commit, runNow]);

  const respondPermission = useCallback(
    (id: string, approved: boolean) => {
      answers.current.set(id, { status: "resolved", payload: { approved } });
      sendAnswersIfComplete();
    },
    [sendAnswersIfComplete],
  );

  const recordDecision = useCallback(
    (id: string, status: Decision["status"], asked?: PermissionRequest) => commit(resolvePermission(ref.current, id, status, asked)),
    [commit],
  );

  const expirePermission = useCallback(
    (id: string) => {
      if (!ref.current.permissions.some((p) => p.id === id)) return;
      // Vencida: viaja como `cancelled` cuando salga el siguiente run (con otra respuesta o un mensaje).
      answers.current.set(id, { status: "cancelled" });
      commit(resolvePermission(ref.current, id, "expired"));
      sendAnswersIfComplete();
    },
    [commit, sendAnswersIfComplete],
  );

  const [loadingOlder, setLoadingOlder] = useState(false);
  const loadingRef = useRef(false);
  const loadOlder = useCallback(async () => {
    const fn = optsRef.current.loadOlder;
    const h = ref.current.history;
    if (!fn || !h?.hasMoreBefore || loadingRef.current) return;
    loadingRef.current = true;
    setLoadingOlder(true);
    try {
      const page = await fn(h.before);
      // Si mientras tanto llegó otro snapshot que soltó lo anterior, esta página ya no encaja.
      if (ref.current.history !== h) return;
      commit(prependHistory(ref.current, page.messages ?? [], { hasMoreBefore: page.hasMoreBefore === true, ...(page.before ? { before: page.before } : {}) }));
    } catch (err) {
      commit({ ...ref.current, notice: err instanceof Error && err.message ? err.message : null, effects: [] });
    } finally {
      loadingRef.current = false;
      setLoadingOlder(false);
    }
  }, [commit]);

  const stopSubagent = useCallback(
    async (taskId: string) => {
      const t = transportRef.current;
      if (!t) return;
      commit(markSubagent(ref.current, taskId, "stopped"));
      const input = baseInput();
      // Un POST aparte: su respuesta (RUN_STARTED → RUN_FINISHED) no es del run vivo y no se reduce.
      await t.run({ ...input, forwardedProps: { ...input.forwardedProps, stopSubagent: taskId } }, () => {}).catch(() => {});
      // Con el run vivo, el cambio llega como STATE_DELTA; sin él, el estado fresco viene al reabrir.
      if (!ref.current.busy) await runNow({ messages: [] }, true);
    },
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [commit, runNow],
  );

  const continueRun = useCallback(async () => {
    const cut = ref.current.cutRun;
    if (!cut || ref.current.busy || !transportRef.current) return;
    commit(beginSend(ref.current, "", []));
    await runNow({ messages: [], forwardedProps: { continueRun: cut.runId } });
  }, [commit, runNow]);

  const refresh = useCallback(() => runNow({ messages: [] }, true), [runNow]);

  const canSteer = Boolean(transport) && (opts.steer ?? ((state.agentState.caps as { steer?: unknown } | undefined)?.steer === true));
  const subagents = useMemo(() => subagentsOf(state.agentState), [state.agentState]);

  return { state, threadId, opening, send, stop, unqueue, retry, respondPermission, recordDecision, expirePermission, canSteer, loadOlder, loadingOlder, subagents, stopSubagent, refresh, reconnect: refresh, continueRun, subscribe, onTurn };
}
