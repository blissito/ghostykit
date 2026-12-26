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

/** Lo que acompaña a una opción cuando se enseña en grande. */
export type PickDetail = { line?: string; image?: string };

/** Una pregunta con sus opciones en grande y cuál recomienda el agente (`best`, su índice). */
export type PickQuestion = { question: string; options: string[]; best?: number; details?: PickDetail[] };

/**
 * El bloque ```ask-user``` ya leído. `question` puede venir vacía (la cubre el texto de alrededor).
 * `picks`: si trae `best` o `details`, las preguntas para `<Picks>` (la de este bloque y las de `next`).
 */
export type AskUser = { question: string; options: string[]; picks?: PickQuestion[] };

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
  /** El agente recomienda o trae imágenes: se enseñan en grande, una pregunta a la vez. */
  picks?: PickQuestion[];
};

/** Tope de opciones del bloque ask-user: teclas 1..9, igual que Teams. */
export const ASK_USER_MAX_OPTIONS = 9;

/** Tope de preguntas por bloque y de opciones que caben en grande; con más, quedan los botones de siempre. */
export const PICKS_MAX_QUESTIONS = 3;
export const PICKS_MAX_OPTIONS = 4;
const IMAGE_MAX = 200_000;

const clip = (v: unknown, max: number) => (typeof v === "string" ? v.replace(/\s+/g, " ").trim().slice(0, max) : "");
/** Sólo ligas https o imágenes incrustadas, y siempre van en `<img>`: ahí un SVG no corre código. */
const safeImage = (v: unknown) => (typeof v === "string" && v.length <= IMAGE_MAX && /^(https:\/\/|data:image\/(png|jpe?g|webp|gif|svg\+xml)[;,])/i.test(v) ? v : undefined);

function pickQuestion(raw: unknown): PickQuestion | null {
  const q = (raw ?? {}) as { question?: unknown; options?: unknown; best?: unknown; details?: unknown };
  // Sin filtrar vacías: los índices de `best` y `details` son los de esta lista.
  const options = Array.isArray(q.options) ? q.options.map((o) => (typeof o === "string" ? o.trim() : "")) : [];
  if (options.length < 2 || options.length > PICKS_MAX_OPTIONS || options.some((o) => !o)) return null;
  const best = Number.isInteger(q.best) && (q.best as number) >= 0 && (q.best as number) < options.length ? (q.best as number) : undefined;
  const list = Array.isArray(q.details) ? q.details : [];
  const details = options.map((_, i): PickDetail => {
    const d = (list[i] ?? {}) as { line?: unknown; image?: unknown };
    const line = clip(d.line, 200), image = safeImage(d.image);
    return { ...(line ? { line } : {}), ...(image ? { image } : {}) };
  });
  return { question: clip(q.question, 200), options, ...(best !== undefined ? { best } : {}), ...(details.some((d) => d.line || d.image) ? { details } : {}) };
}

/** Las preguntas en grande de un bloque; `null` si no trae nada nuevo o algo viene mal (quedan los botones de texto). */
function picksOf(raw: unknown): PickQuestion[] | null {
  const first = pickQuestion(raw);
  if (!first || (first.best === undefined && !first.details)) return null;
  const more = (raw as { next?: unknown }).next;
  if (more === undefined) return [first];
  if (!Array.isArray(more) || more.length >= PICKS_MAX_QUESTIONS) return null;
  const rest = more.map(pickQuestion);
  return rest.every((q): q is PickQuestion => !!q && !!q.question) ? [first, ...rest] : null;
}

/** Lo que se le contesta al agente: la opción tal cual o, con varias preguntas, cada una con la suya. */
export function answerPicks(questions: PickQuestion[], chosen: number[]): string {
  if (questions.length === 1) return questions[0].options[chosen[0]];
  return questions.map((q, i) => (q.question ? `${q.question} ${q.options[chosen[i]]}` : q.options[chosen[i]])).join("\n");
}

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
    const picks = picksOf(parsed);
    return { question, options: options.slice(0, ASK_USER_MAX_OPTIONS), ...(picks ? { picks } : {}) };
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
  if (ask) return { before: stripAskUser(text), question: ask.question, options: ask.options, numbered: false, explicit: true, ...(ask.picks ? { picks: ask.picks } : {}) };
  const implicit = extractReplyOptions(text);
  if (!implicit) return null;
  return { before: implicit.before, question: "", options: implicit.items.map(cleanReplyOption), numbered: implicit.numbered, explicit: false };
}
