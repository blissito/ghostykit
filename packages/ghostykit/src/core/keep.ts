// Lo escrito no se pierde si la página se recarga: por hilo, el borrador, el mensaje que iba en camino y los que
// esperaban turno. Pasados 10 minutos, lo que iba a mandarse solo ya no sale: lo viejo confunde más de lo que ayuda.
export interface KeepStore {
  get(key: string): string | null | undefined;
  set(key: string, value: string): void;
  remove(key: string): void;
}

/** Un mensaje que salió y del que todavía no hay respuesta. */
export interface PendingMessage {
  id: string;
  text: string;
  /** Cuántos mensajes con ese mismo texto había en el hilo antes de mandarlo. */
  seen: number;
}

export interface Keep {
  draft(): string;
  saveDraft(text: string): void;
  pending(): PendingMessage | null;
  begin(message: PendingMessage): void;
  /** El servidor ya contestó por ese mensaje. */
  end(id: string): void;
  queue(): string[];
  saveQueue(texts: string[]): void;
}

const FRESH = 10 * 60_000;

/**
 * Los almacenes del navegador. El borrador va en `localStorage`; lo que se manda solo, en `sessionStorage`: es de
 * ESTA pestaña, así otra abierta en el mismo hilo no lo manda también.
 */
function browserStores(): { draft: KeepStore; sends: KeepStore } | null {
  const wrap = (s: Storage): KeepStore => ({ get: (k) => s.getItem(k), set: (k, v) => s.setItem(k, v), remove: (k) => s.removeItem(k) });
  try {
    return typeof window === "undefined" ? null : { draft: wrap(window.localStorage), sends: wrap(window.sessionStorage) };
  } catch {
    return null; // almacenamiento bloqueado por el navegador
  }
}

export function createKeep(threadId: string, store: true | KeepStore = true, now: () => number = Date.now): Keep | null {
  const stores = store === true ? browserStores() : { draft: store, sends: store };
  if (!stores) return null;
  const key = (what: string) => `ghostykit:${what}:${threadId}`;
  // Guardar es una ayuda: un almacén lleno o bloqueado nunca tira el chat.
  const read = (s: KeepStore, k: string) => { try { return s.get(k) || ""; } catch { return ""; } };
  const write = (s: KeepStore, k: string, v: string) => { try { if (v) s.set(k, v); else s.remove(k); } catch { /* sin espacio */ } };
  const fresh = <T,>(k: string): T | null => {
    try {
      const v = JSON.parse(read(stores.sends, k) || "null") as (T & { at: number }) | null;
      return v && now() - v.at < FRESH ? v : null;
    } catch {
      return null;
    }
  };
  const pending = () => {
    const p = fresh<PendingMessage>(key("pending"));
    return p && typeof p.id === "string" && typeof p.text === "string" ? { id: p.id, text: p.text, seen: Number(p.seen) || 0 } : null;
  };
  return {
    draft: () => read(stores.draft, key("draft")),
    saveDraft: (text) => write(stores.draft, key("draft"), text.trim() ? text : ""),
    pending,
    begin: (m) => write(stores.sends, key("pending"), JSON.stringify({ ...m, at: now() })),
    end: (id) => { if (pending()?.id === id) write(stores.sends, key("pending"), ""); },
    queue: () => {
      const q = fresh<{ texts: unknown }>(key("queue"))?.texts;
      return Array.isArray(q) ? q.filter((x): x is string => typeof x === "string" && !!x) : [];
    },
    saveQueue: (texts) => write(stores.sends, key("queue"), texts.length ? JSON.stringify({ texts, at: now() }) : ""),
  };
}
