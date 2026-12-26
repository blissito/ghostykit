// @vitest-environment jsdom
// 0.21.0: opciones con recomendación e imágenes, sobre el mismo bloque ask-user de siempre.
import { act } from "react";
import { createRoot } from "react-dom/client";
import { renderToString } from "react-dom/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { answerPicks, createKeep, extractAskUser, type PickQuestion } from "../src/core";
import { AgentBubble, Picks, Piloto, ReplyChoices } from "../src/react";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
const block = (o: unknown) => "Mira.\n\n```ask-user\n" + JSON.stringify(o) + "\n```";
const base = { question: "¿Qué historia?", options: ["La abuela", "El taller"] };
const click = (el: Element | null | undefined) => act(async () => (el as HTMLElement).click());
afterEach(() => { vi.useRealTimers(); document.body.innerHTML = ""; localStorage.clear(); });

describe("ask-user con recomendación", () => {
  it("el bloque viejo queda igual, sin `picks`", () => {
    expect(extractAskUser(block(base))).toStrictEqual(base);
  });
  it("lee recomendada, detalle, imagen y las preguntas que siguen; `options` sigue siendo texto", () => {
    const next = { question: "¿Tono?", options: ["Cálido", "Con humor"], best: 1 };
    const a = extractAskUser(block({ ...base, best: 0, details: [{ line: " Sus   manos ", image: "https://a.b/c.png" }, {}], next: [next] }))!;
    expect(a.options).toEqual(base.options);
    expect(a.picks).toEqual([{ ...base, best: 0, details: [{ line: "Sus manos", image: "https://a.b/c.png" }, {}] }, next]);
  });
  it("una imagen que no es https o imagen incrustada se descarta", () => {
    for (const image of ["javascript:alert(1)", "http://a.b/c.png", "data:text/html,<script>1</script>", " https://a.b", 5, "data:image/svg+xml," + "x".repeat(200_001)])
      expect(extractAskUser(block({ ...base, best: 0, details: [{ image }] }))!.picks![0].details).toBeUndefined();
    expect(extractAskUser(block({ ...base, details: [{ image: "data:image/svg+xml,%3Csvg%3E" }] }))!.picks).toHaveLength(1);
  });
  it("si lo nuevo viene mal, quedan los botones de texto", () => {
    for (const bad of [{ best: 7 }, { best: "0" }, { best: 0, next: [{}] }, { best: 0, next: "x" }, { best: 0, next: [1, 2, 3].map(() => ({ ...base, best: 0 })) }, { best: 0, options: ["a", "b", "c", "d", "e"] }, { best: 0, options: ["a", ""] }, { details: null }]) {
      const a = extractAskUser(block({ ...base, ...bad }))!;
      expect(a.picks).toBeUndefined();
      expect(a.options.length).toBeGreaterThan(0);
    }
  });
  it("la respuesta: la opción tal cual o cada pregunta con la suya", () => {
    const q: PickQuestion = { ...base, best: 0 };
    expect(answerPicks([q], [1])).toBe("El taller");
    expect(answerPicks([q, { question: "¿Tono?", options: ["Cálido", "Serio"] }], [0, 1])).toBe("¿Qué historia? La abuela\n¿Tono? Serio");
  });
});

describe("<Picks>", () => {
  const two: PickQuestion[] = [{ ...base, best: 0 }, { question: "¿Tono?", options: ["Cálido", "Serio"], best: 1 }];
  async function mount(questions: PickQuestion[], extra = {}) {
    vi.useFakeTimers();
    const onChoose = vi.fn(), el = document.body.appendChild(document.createElement("div")), root = createRoot(el);
    await act(async () => root.render(<Picks questions={questions} onChoose={onChoose} {...extra} />));
    return { el, onChoose, pick: (i: number) => el.querySelectorAll(".gk-pick")[i], more: (i: number) => el.querySelectorAll(".gk-picks-more button")[i] };
  }
  it("una pregunta a la vez; un doble clic no escoge dos veces", async () => {
    const { el, onChoose, pick } = await mount(two);
    expect(el.textContent).toContain("Yo elegiría ésta");
    await click(pick(1)); await click(pick(0));
    await act(async () => void vi.advanceTimersByTime(600));
    expect(el.textContent).toContain("¿Tono?");
    expect(document.activeElement).toBe(pick(0)); // con teclado, el foco sigue a la pregunta
    await click(pick(0));
    await act(async () => void vi.advanceTimersByTime(600));
    expect(onChoose.mock.calls).toEqual([["¿Qué historia? El taller\n¿Tono? Cálido", [1, 0]]]);
  });
  it("«Decide tú» respeta lo escogido; sin recomendación no se ofrece", async () => {
    const { onChoose, pick, more } = await mount(two);
    await click(pick(1));
    await act(async () => void vi.advanceTimersByTime(600));
    await click(more(0));
    expect(onChoose).toHaveBeenCalledWith("¿Qué historia? El taller\n¿Tono? Serio", [1, 1]);
    const plain = await mount([{ ...base, details: [{ line: "x" }, {}] }]);
    expect(plain.el.querySelector(".gk-picks-more")).toBeNull();
  });
  it("en la burbuja salen solas; con el bloque viejo, los botones de siempre", () => {
    const html = (o: unknown) => renderToString(<AgentBubble turn={{ role: "assistant", text: block(o) }} live={false} onOption={() => {}} />);
    expect(html({ ...base, best: 0 })).toContain("gk-pick");
    expect(html(base)).not.toContain("gk-pick");
    expect(renderToString(<ReplyChoices options={["a"]} onChoose={() => {}} />)).toContain("a");
  });
});

describe("keep en <Piloto>", () => {
  const threadId = "55555555-5555-4555-8555-555555555555";
  const transport = { async run(_: unknown, on: (e: never) => void) { for (const e of [{ type: "RUN_STARTED" }, { type: "MESSAGES_SNAPSHOT", messages: [] }, { type: "RUN_FINISHED", outcome: { type: "success" } }]) on(e as never); } };
  it("el borrador regresa al recargar y se borra al vaciar la caja", async () => {
    createKeep(threadId)!.saveDraft("a medias");
    const el = document.body.appendChild(document.createElement("div")), root = createRoot(el);
    await act(async () => root.render(<Piloto transport={transport} threadId={threadId} keep />));
    await act(async () => {});
    const box = () => el.querySelector("textarea")!;
    expect(box().value).toBe("a medias");
    const type = (v: string) => act(async () => { Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(box(), v); box().dispatchEvent(new Event("input", { bubbles: true })); });
    await type("otra cosa");
    expect(createKeep(threadId)!.draft()).toBe("otra cosa");
    await type("");
    expect(localStorage.length).toBe(0);
    act(() => root.unmount());
  });
  it("sin hilo todavía, el borrador del chat nuevo también regresa", async () => {
    createKeep("new")!.saveDraft("vendo pan");
    const el = document.body.appendChild(document.createElement("div")), root = createRoot(el);
    await act(async () => root.render(<Piloto transport={transport} keep />));
    expect(el.querySelector("textarea")!.value).toBe("vendo pan");
    act(() => root.unmount());
  });
  it("al mandar el primer mensaje, la caja queda vacía: no regresa el borrador con el que nació ni se guarda lo enviado", async () => {
    createKeep("new")!.saveDraft("texto de otro día");
    const transport = { async run(_: unknown, on: (e: never) => void) { for (const e of [{ type: "RUN_STARTED" }, { type: "RUN_FINISHED", outcome: { type: "success" } }]) on(e as never); } };
    const el = document.body.appendChild(document.createElement("div")), root = createRoot(el);
    await act(async () => root.render(<Piloto transport={transport} keep />));
    const box = () => el.querySelector("textarea")!;
    await act(async () => { Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(box(), "vendo pan"); box().dispatchEvent(new Event("input", { bubbles: true })); });
    await act(async () => { box().dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true })); });
    await act(async () => {});
    expect(el.textContent).toContain("vendo pan");
    expect(box().value).toBe("");
    expect(createKeep("new")!.draft()).toBe("");
    act(() => root.unmount());
  });
});
