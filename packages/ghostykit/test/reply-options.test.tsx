// 0.13.0: opciones para responder con un clic. El bloque ```ask-user``` (mismo formato que Ghosty
// Teams y la app iOS) manda sobre la lista implícita, y `ReplyChoices` sirve suelta, fuera de <Piloto>.
import { renderToString } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { extractAskUser, resolveReplyOptions, stripAskUser, type Turn } from "../src/core";
import { AgentBubble, ReplyChoices } from "../src/react";

const ask = (json: string) => "Revisé el repo.\n\n```ask-user\n" + json + "\n```";

describe("bloque ask-user", () => {
  it("lee pregunta y opciones (recortadas, sin vacías)", () => {
    expect(extractAskUser(ask('{"question":" ¿Sigo? ","options":[" Sí ","", "No"]}'))).toEqual({ question: "¿Sigo?", options: ["Sí", "No"] });
  });

  it("sólo cuenta cerrado, con opciones y con JSON válido", () => {
    expect(extractAskUser('Hola\n```ask-user\n{"question":"x","options":["a"]')).toBeNull();
    expect(extractAskUser(ask('{"question":"x","options":[]}'))).toBeNull();
    expect(extractAskUser(ask("{no es json}"))).toBeNull();
    expect(extractAskUser("Sin bloque")).toBeNull();
  });

  it("tope de 9 opciones y sin pregunta también vale", () => {
    const o = extractAskUser(ask(JSON.stringify({ options: Array.from({ length: 12 }, (_, i) => `op ${i}`) })));
    expect(o?.question).toBe("");
    expect(o?.options).toHaveLength(9);
  });

  it("stripAskUser quita el bloque (también a medias) y conserva lo de alrededor", () => {
    expect(stripAskUser(ask('{"options":["a"]}') + "\n\nDespués.")).toBe("Revisé el repo.\n\nDespués.");
    expect(stripAskUser("Antes\n```ask-user\n{\"opt")).toBe("Antes");
    expect(stripAskUser("Nada")).toBe("Nada");
  });
});

describe("resolveReplyOptions", () => {
  it("el bloque explícito manda sobre la lista implícita y sus opciones van tal cual", () => {
    const text = "Si quieres, puedo:\n- uno\n- dos\n\n```ask-user\n{\"question\":\"¿Cuál?\",\"options\":[\"**A** tal cual.\",\"B\"]}\n```";
    expect(resolveReplyOptions(text)).toEqual({ before: "Si quieres, puedo:\n- uno\n- dos", question: "¿Cuál?", options: ["**A** tal cual.", "B"], numbered: false, explicit: true });
  });

  it("sin bloque, la lista implícita sale limpia", () => {
    expect(resolveReplyOptions("Listo.\n\nElige:\n1. **Mandarlo** por correo.\n2. o guardarlo")).toEqual({
      before: "Listo.\n\nElige:",
      question: "",
      options: ["Mandarlo por correo", "Guardarlo"],
      numbered: true,
      explicit: false,
    });
    expect(resolveReplyOptions("Ingredientes\n- harina\n- huevo")).toBeNull();
  });
});

describe("ReplyChoices", () => {
  it("se pinta sola, sin <Piloto>, con pregunta, numeración y clases propias", () => {
    const html = renderToString(<ReplyChoices options={["Sí", "No"]} question="¿Sigo?" numbered onChoose={() => {}} buttonClassName="mi-boton" className="mi-lista" />);
    expect(html).toContain("¿Sigo?");
    expect(html).toContain('class="mi-lista"');
    expect(html.match(/class="mi-boton"/g)).toHaveLength(2);
    expect(html).toContain("1<!-- -->.");
    expect(html).toContain('aria-label="Opciones para responder"');
  });

  it("sin opciones no pinta nada", () => {
    expect(renderToString(<ReplyChoices options={[]} onChoose={() => {}} />)).toBe("");
  });
});

describe("AgentBubble con ask-user", () => {
  const turn: Turn = { role: "assistant", text: ask('{"question":"¿Lo publico?","options":["Publícalo","Todavía no"]}') };
  it("la última respuesta pinta botones y el JSON no se ve", () => {
    const html = renderToString(<AgentBubble turn={turn} live={false} onOption={() => {}} />);
    expect(html).toContain("Publícalo");
    expect(html).toContain("¿Lo publico?");
    expect(html).not.toContain("ask-user");
    expect(html).not.toContain('"options"');
  });

  it("una respuesta vieja (sin onOption) deja la pregunta como texto y sin botones", () => {
    const html = renderToString(<AgentBubble turn={turn} live={false} />);
    expect(html).toContain("¿Lo publico?");
    expect(html).not.toContain("Publícalo");
    expect(html).not.toContain("ask-user");
  });
});

