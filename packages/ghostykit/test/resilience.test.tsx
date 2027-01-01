// @vitest-environment jsdom
// 0.21.0: la conexión se cura sola, un mensaje nunca se repite a ciegas, lo escrito sobrevive a recargar y el timbre.
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { RunAgentInput } from "@ag-ui/core";
import { createKeep, type KeepStore } from "../src/core";
import { usePilot, type Pilot } from "../src/react";
import { PilotHttpError, type PilotTransport } from "../src/transport";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const THREAD = "44444444-4444-4444-8444-444444444444";
type Send = (e: Record<string, unknown>) => void;
type Msg = { id: string; role: string; content: string };

/** Un servidor que guarda el hilo. `fail` decide qué le pasa a cada petición antes o después de guardar. */
function server(messages: Msg[] = []) {
  const s = {
    messages,
    inputs: [] as RunAgentInput[],
    /** "refuse": no llega; "lose": llega y se guarda, pero la respuesta se pierde; "cut": se corta a media respuesta. */
    script: [] as ("refuse" | "lose" | "cut" | "ok" | number)[],
    answer: true,
  };
  const transport: PilotTransport = {
    async run(input, onEvent, signal) {
      const send = onEvent as unknown as Send;
      s.inputs.push(structuredClone(input));
      const what = s.script.shift() ?? "ok";
      if (what === "refuse") throw new TypeError("Failed to fetch");
      if (typeof what === "number") throw new PilotHttpError(`Error ${what}`, what);
      const m = input.messages[0] as Msg | undefined;
      if (m) s.messages.push({ id: m.id, role: "user", content: m.content });
      if (what === "lose") { s.messages.push({ id: "a" + s.messages.length, role: "assistant", content: "Va." }); throw new TypeError("Failed to fetch"); }
      send({ type: "RUN_STARTED", threadId: input.threadId, runId: input.runId });
      if (!m) send({ type: "MESSAGES_SNAPSHOT", messages: s.messages.slice() });
      if (what === "cut") { send({ type: "TEXT_MESSAGE_CONTENT", messageId: "x", delta: "Empie" }); throw new TypeError("network error"); }
      if (m) {
        const id = "a" + s.messages.length;
        send({ type: "TEXT_MESSAGE_START", messageId: id, role: "assistant" });
        send({ type: "TEXT_MESSAGE_CONTENT", messageId: id, delta: "Va." });
        s.messages.push({ id, role: "assistant", content: "Va." });
      }
      if (signal?.aborted) return;
      send({ type: "RUN_FINISHED", threadId: input.threadId, runId: input.runId, outcome: { type: "success" } });
    },
  };
  return Object.assign(s, { transport, sent: () => s.inputs.filter((i) => i.messages.length), said: () => s.messages.filter((x) => x.role === "user").map((x) => x.content) });
}

async function mount(transport: PilotTransport, opts: Parameters<typeof usePilot>[1] = {}) {
  const ref: { current: Pilot | null } = { current: null };
  function Probe() {
    ref.current = usePilot(transport, opts);
    return null;
  }
  const root = createRoot(document.createElement("div"));
  await act(async () => root.render(<Probe />));
  return { pilot: () => ref.current!, root };
}
const tick = (ms: number) => act(async () => void (await vi.advanceTimersByTimeAsync(ms)));
const store = () => {
  const m = new Map<string, string>();
  return { m, get: (k: string) => m.get(k) ?? null, set: (k: string, v: string) => void m.set(k, v), remove: (k: string) => void m.delete(k) } satisfies KeepStore & { m: Map<string, string> };
};

beforeEach(() => void vi.useFakeTimers());
afterEach(() => { vi.useRealTimers(); sessionStorage.clear(); localStorage.clear(); });

describe("la conexión se cura sola", () => {
  it("un corte a media respuesta y varias fallas seguidas: insiste, lo dice sin error y termina bien", async () => {
    const s = server(), { pilot, root } = await mount(s.transport, { threadId: THREAD });
    s.script = ["cut", "refuse", "refuse", 502, "ok"];
    await act(async () => void pilot().send("hola"));
    expect(pilot().state).toMatchObject({ busy: true, reconnecting: true, error: null });
    await tick(7100);
    expect(pilot().state).toMatchObject({ busy: false, reconnecting: false, error: null });
    expect(s.said()).toEqual(["hola"]);
    act(() => root.unmount());
  });

  it("al volver internet no espera: intenta de inmediato", async () => {
    const s = server(), { pilot, root } = await mount(s.transport, { threadId: THREAD });
    s.script = ["cut", "refuse", "refuse", "refuse", "refuse", "ok"];
    await act(async () => void pilot().send("hola"));
    await tick(7100);
    const n = s.inputs.length;
    await act(async () => void window.dispatchEvent(new Event("online")));
    expect(s.inputs.length).toBe(n + 1);
    expect(pilot().state).toMatchObject({ busy: false, error: null });
    act(() => root.unmount());
  });

  it("se rinde al minuto con un error, y revive sola cuando vuelve internet", async () => {
    const s = server(), { pilot, root } = await mount(s.transport, { threadId: THREAD });
    s.script = ["cut", ...Array(40).fill("refuse")];
    await act(async () => void pilot().send("hola"));
    await tick(90_000);
    expect(pilot().state).toMatchObject({ busy: false, reconnecting: false });
    expect(pilot().state.error).toBeTruthy();
    const n = s.inputs.length;
    await tick(60_000);
    expect(s.inputs.length).toBe(n); // ya no insiste sola
    s.script = [];
    await act(async () => void window.dispatchEvent(new Event("online")));
    await tick(10);
    expect(pilot().state).toMatchObject({ busy: false, error: null });
    act(() => root.unmount());
  });

  it("detener durante la espera la corta, y desmontar también", async () => {
    const s = server(), { pilot, root } = await mount(s.transport, { threadId: THREAD });
    s.script = ["cut", "refuse", "refuse"];
    await act(async () => void pilot().send("hola"));
    await act(async () => pilot().stop());
    const n = s.inputs.length;
    await tick(30_000);
    expect(s.inputs.length).toBe(n);
    expect(pilot().state).toMatchObject({ busy: false, reconnecting: false, error: null });
    s.script = ["cut", "refuse"];
    await act(async () => void pilot().send("otra"));
    act(() => root.unmount());
    const k = s.inputs.length;
    await vi.advanceTimersByTimeAsync(30_000);
    expect(s.inputs.length).toBe(k);
  });

  it("un 4xx se enseña tal cual, sin insistir; un 500 insiste poco", async () => {
    const s = server(), { pilot, root } = await mount(s.transport, { threadId: THREAD });
    s.script = [403];
    await act(async () => void pilot().send("hola"));
    expect(pilot().state).toMatchObject({ error: "Error 403", httpError: { status: 403 } });
    const n = s.inputs.length;
    s.script = Array(20).fill(500);
    await act(async () => void pilot().send("otra"));
    await tick(8000);
    expect(pilot().state.error).toBe("Error 500");
    expect(s.inputs.length - n).toBeLessThanOrEqual(5);
    act(() => root.unmount());
  });
});

describe("un mensaje nunca se repite a ciegas", () => {
  it("llegó pero se perdió la respuesta: no se manda otra vez", async () => {
    const s = server(), { pilot, root } = await mount(s.transport, { threadId: THREAD });
    s.script = ["lose"];
    await act(async () => void pilot().send("sí"));
    await tick(3000);
    expect(s.said()).toEqual(["sí"]);
    expect(s.sent()).toHaveLength(1);
    expect(pilot().state.turns.map((t) => t.text)).toEqual(["sí", "Va."]);
    act(() => root.unmount());
  });

  it("no llegó: sale una vez más con el MISMO id, aunque antes haya dicho lo mismo", async () => {
    const s = server([{ id: "u0", role: "user", content: "sí" }, { id: "a0", role: "assistant", content: "Va." }]), done = vi.fn();
    const { pilot, root } = await mount(s.transport, { threadId: THREAD, onTurnDone: done });
    s.script = ["refuse", "refuse"];
    await act(async () => void pilot().send("sí"));
    await tick(3000);
    expect(s.said()).toEqual(["sí", "sí"]);
    const [a, b] = s.sent();
    expect(a.messages[0].id).toBe(b.messages[0].id);
    expect(pilot().state).toMatchObject({ busy: false, error: null, queued: [] });
    expect(done).toHaveBeenCalledTimes(1);
    act(() => root.unmount());
  });

  it("si el servidor no manda el hilo, no se puede saber: lo dice en vez de repetirlo", async () => {
    let n = 0;
    const inputs: RunAgentInput[] = [];
    const transport: PilotTransport = { async run(input, onEvent) {
      inputs.push(input);
      if (n++ === 0) throw new TypeError("Failed to fetch");
      (onEvent as unknown as Send)({ type: "RUN_STARTED" });
      (onEvent as unknown as Send)({ type: "RUN_FINISHED", outcome: { type: "success" } });
    } };
    const { pilot, root } = await mount(transport);
    await act(async () => void pilot().send("hola"));
    await tick(3000);
    expect(inputs.filter((i) => i.messages.length)).toHaveLength(1);
    expect(pilot().state.error).toBe("Failed to fetch");
    act(() => root.unmount());
  });

  it("escribir mientras reconecta se forma detrás del que se perdió", async () => {
    const s = server(), { pilot, root } = await mount(s.transport, { threadId: THREAD });
    s.script = ["refuse", "refuse"];
    await act(async () => void pilot().send("uno"));
    await act(async () => void pilot().send("dos"));
    await tick(3000);
    expect(s.said()).toEqual(["uno\n\ndos"]);
    expect(pilot().state).toMatchObject({ busy: false, queued: [] });
    act(() => root.unmount());
  });
});

describe("escribir otro antes de la primera respuesta", () => {
  it("no corta el primero: entra a su turno en cuanto contestan, en orden", async () => {
    const posts: [string, unknown][] = [];
    let open!: () => void;
    const gate = new Promise<void>((r) => (open = r));
    const transport: PilotTransport = { async run(input, onEvent, signal) {
      const send = onEvent as unknown as Send;
      if (!input.messages.length) { send({ type: "RUN_STARTED" }); send({ type: "RUN_FINISHED", outcome: { type: "success" } }); return; }
      posts.push([input.messages[0].content as string, input.forwardedProps?.steer]);
      if (posts.length === 1) { await gate; if (signal?.aborted) throw new Error("se cortó el primero"); }
      send({ type: "RUN_STARTED", runId: posts.length === 1 ? input.runId : input.forwardedProps.steer });
      if (posts.length === 1) return void (await new Promise<void>((r) => signal!.addEventListener("abort", () => r())));
      send({ type: "RUN_FINISHED", outcome: { type: "success" } });
    } };
    const { pilot, root } = await mount(transport, { threadId: THREAD, steer: true });
    await act(async () => void pilot().send("uno"));
    await act(async () => void pilot().send("dos"));
    expect(posts).toHaveLength(1);
    expect(pilot().state.queued.map((q) => q.text)).toEqual(["dos"]);
    await act(async () => open());
    await tick(20);
    expect(posts.map((p) => p[0])).toEqual(["uno", "dos"]);
    expect(posts[1][1]).toBeTruthy(); // como steer del que corre
    expect(pilot().state).toMatchObject({ busy: false, queued: [], error: null });
    act(() => root.unmount());
  });
});

describe("fotos con el run vivo (`steerFiles`)", () => {
  const photo = (name: string) => ({ kind: "image", name, mimeType: "image/png", data: "iVBORw0KGgo=" }) as never;
  const play = async (steerFiles: boolean) => {
    const posts: { text: string; files: number; steer: unknown }[] = [];
    let open!: () => void;
    const gate = new Promise<void>((r) => (open = r));
    const transport: PilotTransport = { async run(input, onEvent, signal) {
      const send = onEvent as unknown as Send;
      if (!input.messages.length) { send({ type: "RUN_STARTED" }); send({ type: "RUN_FINISHED", outcome: { type: "success" } }); return; }
      const c = input.messages[0].content, parts = (Array.isArray(c) ? c : [{ type: "text", text: c }]) as { type: string; text?: string }[], n = posts.length;
      posts.push({ text: parts.filter((p) => p.type === "text").map((p) => p.text).join(""), files: parts.filter((p) => p.type !== "text").length, steer: Boolean(input.forwardedProps?.steer) });
      if (!n) await gate;
      send({ type: "RUN_STARTED", runId: n ? input.forwardedProps?.steer ?? input.runId : input.runId });
      if (n < 3) return void (await new Promise<void>((r) => signal!.addEventListener("abort", () => r())));
      send({ type: "RUN_FINISHED", outcome: { type: "success" } });
    } };
    const { pilot, root } = await mount(transport, { threadId: THREAD, steer: true, steerFiles });
    await act(async () => void pilot().send("uno"));
    await act(async () => void pilot().send("dos", [photo("a"), photo("b"), photo("c")]));
    await act(async () => void pilot().send("tres", [photo("d"), photo("e")]));
    const queued = pilot().state.queued.length;
    await act(async () => open());
    await tick(60);
    await act(async () => void pilot().send("", [photo("f")]));
    await tick(30);
    act(() => root.unmount());
    return { posts, queued };
  };
  it("entran al turno de uno en uno, también sin texto", async () => {
    const { posts, queued } = await play(true);
    expect(queued).toBe(2);
    expect(posts).toEqual([{ text: "uno", files: 0, steer: false }, { text: "dos", files: 3, steer: true }, { text: "tres", files: 2, steer: true }, { text: "", files: 1, steer: true }]);
  });
  it("sin la opción no salen, como antes", async () => {
    const { posts, queued } = await play(false);
    expect([posts.length, queued]).toEqual([1, 0]);
  });
});

describe("keep: recargar no pierde nada", () => {
  it("lo que iba en camino: si no llegó sale con su id; si llegó, no", async () => {
    for (const arrived of [false, true]) {
      const kv = store(), s = server(), id = "m-" + arrived;
      createKeep(THREAD, kv)!.begin({ id, text: "hazlo", seen: 0 });
      if (arrived) s.messages.push({ id, role: "user", content: "hazlo" });
      const { root } = await mount(s.transport, { threadId: THREAD, keep: kv });
      await tick(100);
      expect(s.said()).toEqual(["hazlo"]);
      expect(s.sent()).toHaveLength(arrived ? 0 : 1);
      expect(s.messages[0].id).toBe(id);
      expect([...kv.m.keys()]).toEqual([]);
      act(() => root.unmount());
    }
  });

  it("lo que esperaba turno vuelve a esperar y sale; lo viejo, no", async () => {
    const kv = store(), s = server();
    createKeep(THREAD, kv)!.saveQueue(["otra cosa"]);
    const a = await mount(s.transport, { threadId: THREAD, keep: kv });
    await tick(100);
    expect(s.said()).toEqual(["otra cosa"]);
    act(() => a.root.unmount());
    createKeep(THREAD, kv, () => Date.now() - 11 * 60_000)!.saveQueue(["vieja"]);
    const b = await mount(s.transport, { threadId: THREAD, keep: kv });
    await tick(100);
    expect(s.said()).toEqual(["otra cosa"]);
    act(() => b.root.unmount());
  });

  it("apagado de origen; un mensaje contestado no deja rastro y un 4xx tampoco", async () => {
    const s = server(), off = await mount(s.transport, { threadId: THREAD });
    s.script = ["refuse", "refuse"];
    await act(async () => void off.pilot().send("hola"));
    expect(sessionStorage.length + localStorage.length).toBe(0);
    act(() => off.root.unmount());
    const t = server(), on = await mount(t.transport, { threadId: THREAD, keep: true });
    t.script = ["refuse", "refuse"];
    await act(async () => void on.pilot().send("hola"));
    expect(sessionStorage.length).toBe(1);
    await tick(3000);
    t.script = [403];
    await act(async () => void on.pilot().send("no pasa"));
    expect(sessionStorage.length + localStorage.length).toBe(0);
    act(() => on.root.unmount());
  });

  it("chat nuevo: el primer mensaje también se guarda, con el id de su hilo", async () => {
    const kv = store(), s = server(), a = await mount(s.transport, { keep: kv });
    s.script = ["refuse", "refuse", "refuse"];
    await act(async () => void a.pilot().send("primero"));
    const threadId = a.pilot().threadId;
    act(() => a.root.unmount());
    const b = await mount(s.transport, { threadId, keep: kv });
    await tick(3000);
    expect(s.said()).toEqual(["primero"]);
    act(() => b.root.unmount());
  });

  it("el error propio de un transporte con `status` 4xx no se reintenta", async () => {
    let n = 0;
    const { pilot, root } = await mount({ async run() { n++; throw Object.assign(new Error("Sin saldo"), { status: 402 }); } });
    await act(async () => void pilot().send("hola"));
    await tick(5000);
    expect([n, pilot().state.error]).toEqual([1, "Sin saldo"]);
    act(() => root.unmount());
  });

  it("un almacén que truena no tira el chat", async () => {
    const boom = () => { throw new Error("lleno"); };
    const s = server(), { pilot, root } = await mount(s.transport, { threadId: THREAD, keep: { get: boom, set: boom, remove: boom } });
    await act(async () => void pilot().send("hola"));
    expect(s.said()).toEqual(["hola"]);
    act(() => root.unmount());
  });
});

describe("el timbre", () => {
  it("50 timbres son una lectura, y no la van empujando; ocupado, espera a desocuparse", async () => {
    let ring = () => {};
    const off = vi.fn(), wake = (r: () => void) => { ring = r; return off; };
    const s = server(), { pilot, root } = await mount(s.transport, { threadId: THREAD, wake });
    const n = s.inputs.length;
    for (let i = 0; i < 50; i++) { ring(); await tick(10); }
    expect(s.inputs.length - n).toBeGreaterThanOrEqual(1); // sin esperar a que dejen de sonar
    await tick(300);
    expect(s.inputs.length - n).toBeLessThanOrEqual(3); // 500 ms de timbres: una lectura cada 250
    expect(s.inputs.length - n).toBeGreaterThanOrEqual(1);
    const k = s.inputs.length;
    s.script = ["cut", "refuse"];
    await act(async () => void pilot().send("hola"));
    ring();
    await tick(500);
    expect(s.inputs.length).toBe(k + 2); // el envío y su reintento; el timbre espera
    await tick(3000);
    expect(s.inputs.length).toBe(k + 4); // volvió, y entonces leyó el timbre
    act(() => root.unmount());
    expect(off).toHaveBeenCalledOnce();
  });
});
