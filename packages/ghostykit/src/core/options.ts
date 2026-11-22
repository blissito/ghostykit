/**
 * Opciones para responder con un clic. Dos fuentes, una sola pieza para todas las apps:
 *
 * 1. EXPLÍCITA (manda): el agente cierra con un bloque
 *      ```ask-user
 *      {"question":"…","options":["A","B"]}
 *      ```
 *    Mismo formato que Ghosty Teams y la app iOS: sólo cuenta CERRADO, máx. 9 opciones (teclas 1..9),
 *    y el texto de cada opción ES lo que se manda al elegirla.
 * 2. IMPLÍCITA: la ÚLTIMA respuesta, ya terminada, cierra con una oferta («Si quieres, puedo:»,
 *    «¿Quieres que…?», «Dos caminos, tú eliges:») seguida de una lista corta de 2–5 renglones.
 *
 * En los dos casos un clic manda la opción como mensaje del usuario, por el camino normal.
 */
export type ReplyOptions = { before: string; items: string[]; numbered: boolean };

/** El bloque ```ask-user``` ya leído. `question` puede venir vacía (la cubre el texto de alrededor). */
export type AskUser = { question: string; options: string[] };

/** Lo que una burbuja necesita para pintar las opciones, venga de donde venga. */
export type ResolvedReplyOptions = {
  /** El texto de la respuesta SIN las opciones (y sin el bloque ask-user). */
  before: string;
  /** La pregunta del bloque ask-user; vacía en las implícitas. */
  question: string;
  /** Las opciones ya listas para mandarse tal cual. */
  options: string[];
  numbered: boolean;
  /** `true` si vino del bloque ask-user. */
  explicit: boolean;
};

/** Tope de opciones del bloque ask-user: teclas 1..9, igual que Teams. */
export const ASK_USER_MAX_OPTIONS = 9;

const ASK_USER_OPEN = /```ask-user[^\n]*\n/;
const BULLET = /^\s*(?:[-*•+]|(\d{1,2})[.)])\s+(.+?)\s*$/;
const INVITES = /(puedo|quieres|elige|eliges|prefieres|opciones|caminos|can i|would you|want me|choose|prefer|options)/i;

/** Lee el bloque ```ask-user```. Sólo cuenta CERRADO y con al menos una opción: a medio streamear no dispara. */
export function extractAskUser(text: string): AskUser | null {
  const open = ASK_USER_OPEN.exec(text);
  if (!open) return null;
  const rest = text.slice(open.index + open[0].length);
  const closeIdx = rest.indexOf("```");
  if (closeIdx === -1) return null;
  try {
    const parsed = JSON.parse(rest.slice(0, closeIdx).trim()) as { question?: unknown; options?: unknown };
    const options = Array.isArray(parsed.options) ? parsed.options.map((o) => String(o).trim()).filter(Boolean) : [];
    if (!options.length) return null;
    const question = typeof parsed.question === "string" ? parsed.question.trim() : "";
    return { question, options: options.slice(0, ASK_USER_MAX_OPTIONS) };
  } catch {
    return null;
  }
}

/** El texto SIN el bloque ask-user (también si viene a medias: el JSON crudo nunca se ve en la burbuja). */
export function stripAskUser(text: string): string {
  const open = ASK_USER_OPEN.exec(text);
  if (!open) return text;
  const before = text.slice(0, open.index);
  const rest = text.slice(open.index + open[0].length);
  const closeIdx = rest.indexOf("```");
  const after = closeIdx === -1 ? "" : rest.slice(closeIdx + 3);
  return [before.trim(), after.trim()].filter(Boolean).join("\n\n");
}

/** ¿El texto termina en una oferta con 2–5 opciones cortas? Si sí, la separa. */
export function extractReplyOptions(text: string): ReplyOptions | null {
  const lines = text.replace(/\s+$/, "").split("\n");
  const items: string[] = [];
  let numbered = false;
  let i = lines.length - 1;
  for (; i >= 0; i--) {
    const m = BULLET.exec(lines[i]);
    if (!m) break;
    if (m[1]) numbered = true;
    items.unshift(m[2]);
  }
  if (items.length < 2 || items.length > 5) return null;
  if (items.some((t) => t.length > 140 || /```|`|https?:\/\/|\]\(/.test(t))) return null;
  // El párrafo de antes (saltando líneas en blanco): termina en «:» o invita a elegir.
  let j = i;
  while (j >= 0 && !lines[j].trim()) j--;
  if (j < 0) return null;
  const invitation = lines[j].trim();
  if (!invitation.endsWith(":") && !INVITES.test(invitation)) return null;
  return { before: lines.slice(0, i + 1).join("\n").trimEnd(), items, numbered };
}

/** La opción como la mandaría una persona: sin «o »/«y », sin negritas ni puntuación final. */
export function cleanReplyOption(t: string): string {
  let s = t.replace(/\*\*|__/g, "").trim();
  s = s.replace(/^(?:o|y|u|or|and)\s+/i, "").replace(/[\s,.;]+$/, "").trim();
  return s.charAt(0).toLocaleUpperCase() + s.slice(1);
}

/**
 * Las opciones de una respuesta terminada: primero el bloque ask-user; si no hay, la lista implícita
 * (con sus renglones ya limpios). `null` si no hay nada que ofrecer.
 */
export function resolveReplyOptions(text: string): ResolvedReplyOptions | null {
  const ask = extractAskUser(text);
  if (ask) return { before: stripAskUser(text), question: ask.question, options: ask.options, numbered: false, explicit: true };
  const implicit = extractReplyOptions(text);
  if (!implicit) return null;
  return { before: implicit.before, question: "", options: implicit.items.map(cleanReplyOption), numbered: implicit.numbered, explicit: false };
}
