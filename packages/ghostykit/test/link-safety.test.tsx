// @vitest-environment jsdom
// 0.21.7: el aviso de «Vas a salir de aquí» salía dentro del mensaje: en cursivas y debajo de la app (Yivi, 27-dic-2026).
import { act } from "react";
import { createRoot } from "react-dom/client";
import { describe, expect, it } from "vitest";
import { Markdown } from "../src/react/Markdown";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
const TEXT = "_Revísala en https://www.ghosty.studio/app y repíteme el mensaje._";
const open = async (box: HTMLElement) => {
  const root = createRoot(box);
  await act(async () => root.render(<Markdown>{TEXT}</Markdown>));
  await act(async () => box.querySelector<HTMLElement>('[data-streamdown="link"]')!.click());
  return root;
};

describe("aviso de liga externa", () => {
  it("sale del mensaje al body, y cierra con Escape y al desmontar", async () => {
    const box = document.body.appendChild(document.createElement("div")), root = await open(box), dialog = () => document.querySelector('[role="dialog"]');
    expect(dialog()?.textContent).toContain("https://www.ghosty.studio/app");
    expect(box.contains(dialog())).toBe(false);
    expect(dialog()!.closest(".piloto")!.parentElement).toBe(document.body);
    await act(async () => void document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape" })));
    expect(dialog()).toBeNull();
    await act(async () => box.querySelector<HTMLElement>('[data-streamdown="link"]')!.click());
    expect(dialog()).not.toBeNull();
    await act(async () => root.unmount());
    expect(dialog()).toBeNull();
  });
  it("en el widget embebido se queda en su raíz, con sus estilos", async () => {
    const shadow = document.body.appendChild(document.createElement("div")).attachShadow({ mode: "open" }), box = document.createElement("div");
    shadow.append(box);
    const root = await open(box);
    expect(document.querySelector('[role="dialog"]')).toBeNull();
    expect(shadow.querySelector('[role="dialog"]')!.closest(".piloto")!.parentNode).toBe(shadow);
    await act(async () => root.unmount());
  });
});
