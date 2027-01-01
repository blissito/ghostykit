// @vitest-environment jsdom
// 0.21.5: con el run vivo y texto escrito, el botón redondo manda (en el teléfono no hay Enter que valga); Detener queda a su lado.
import { renderToString } from "react-dom/server";
import { act, createRef } from "react";
import { createRoot } from "react-dom/client";
import { describe, expect, it, vi } from "vitest";
import { Composer, type ComposerHandle } from "../src/react/Composer";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
const state = (html: string) => /data-state="(\w+)"/.exec(html)?.[1];

describe("mandar a medio run", () => {
  it("con texto manda; vacío, sin steer o quieto, como siempre", () => {
    const html = (p: object) => renderToString(<Composer onSubmit={() => {}} {...p} />);
    expect(state(html({ busy: true, initialValue: "ponle rojo" }))).toBe("send");
    expect(html({ busy: true, initialValue: "ponle rojo" })).toContain("gc-stop-aside");
    expect(state(html({ busy: true }))).toBe("stop");
    expect(state(html({ busy: true, canSteer: false, initialValue: "ponle rojo" }))).toBe("stop");
    expect(html({ initialValue: "hola" })).not.toContain("gc-stop-aside");
  });
  it("con una foto en la caja: manda sólo si el servidor la toma; si no, como siempre", async () => {
    const photo = { kind: "image", name: "a.png", mimeType: "image/png", data: "iVBORw0KGgo=" } as never;
    for (const steerFiles of [true, false]) {
      const onSubmit = vi.fn(), onStop = vi.fn(), ref = createRef<ComposerHandle>(), box = document.body.appendChild(document.createElement("div")), root = createRoot(box);
      await act(async () => root.render(<Composer handleRef={ref} onSubmit={onSubmit} onStop={onStop} />));
      await act(async () => ref.current!.addAttachments([photo]));
      await act(async () => root.render(<Composer handleRef={ref} busy steerFiles={steerFiles} onSubmit={onSubmit} onStop={onStop} />));
      const button = box.querySelector<HTMLButtonElement>(".gc-send")!;
      expect(button.dataset.state).toBe(steerFiles ? "send" : "stop");
      expect(Boolean(box.querySelector(".gc-stop-aside"))).toBe(steerFiles);
      await act(async () => button.click());
      expect([onSubmit.mock.calls.length, onStop.mock.calls.length]).toEqual(steerFiles ? [1, 0] : [0, 1]);
      if (steerFiles) expect(onSubmit.mock.calls[0][1]).toHaveLength(1);
      await act(async () => root.unmount());
    }
  });
  it("un doble toque manda una vez y no detiene el turno", async () => {
    const onSubmit = vi.fn(), onStop = vi.fn(), box = document.body.appendChild(document.createElement("div")), root = createRoot(box);
    await act(async () => root.render(<Composer busy initialValue="ponle rojo" onSubmit={onSubmit} onStop={onStop} />));
    const button = () => box.querySelector<HTMLButtonElement>(".gc-send")!;
    // Dos en el mismo instante, y otro cuando ya es «Detener»
    await act(async () => { button().click(); button().click(); });
    await act(async () => button().click());
    expect(onSubmit).toHaveBeenCalledTimes(1);
    expect(onStop).not.toHaveBeenCalled();
    await act(async () => root.unmount());
  });
});
