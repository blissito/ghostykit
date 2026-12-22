// `dist/loader.js`: el agente en CUALQUIER sitio con una línea, sin React ni CSS en la página anfitriona.
//
//   <script src="https://www.ghosty.studio/agent.js" data-agent="emb_…" async></script>
//
// Pinta el botón (o el chat incrustado) dentro de un Shadow DOM, así el CSS del sitio no lo toca ni él toca el
// del sitio, y el chat (`<Piloto>`) vive en un iframe del dominio del agente que se crea al abrirlo por primera
// vez: la página no descarga React ni nada pesado hasta que alguien quiere hablar. Es el patrón de ChatKit e
// Intercom (cascarón ligero + iframe aislado).
//
// API (con cola: se puede llamar antes de que cargue el script):
//   window.Ghosty = window.Ghosty || function () { (Ghosty.q = Ghosty.q || []).push(arguments) };
//   Ghosty("open") · Ghosty("close") · Ghosty("toggle") · Ghosty("expand") · Ghosty("collapse")
//   Ghosty("send", "¿Tienen envío a Mérida?")        → abre y manda
//   Ghosty("context", { pagina: "checkout", carrito: 3 })   → viaja con cada mensaje (AG-UI `context`)
//   Ghosty("identify", jwt) · Ghosty("logout")      → quién es (JWT HS256 que firma tu servidor; también `data-user-token`)
//   Ghosty("on", "turn-done", (e) => …)              → ready · open · close · expand · collapse · turn-start · turn-done
//   Ghosty("shutdown")
// Incrustado en vez de flotante: `<ghosty-agent agent="emb_…" mode="inline" style="height:600px"></ghosty-agent>`.
//
// Atributos del <script> (o de <ghosty-agent>): `data-agent` (token), `data-frame` (URL del iframe; sin ella,
// `<origen del script>/embed/a/<agent>`), `data-color`, `data-position` (right | left), `data-label`,
// `data-lang` (es | en), `data-open`.
// Protocolo con el iframe (`postMessage`): entra `{source:"ghosty-host", type: send|context|focus|expanded|identify}`, sale
// `{source:"ghosty-agent", type: ready|close|turn-start|turn-done, detail}`. Sólo se oye al iframe propio.

type Listener = (detail?: unknown) => void;
type Opts = { agent?: string; frame?: string; color?: string; position?: "right" | "left"; label?: string; lang?: string; open?: boolean; mode?: "bubble" | "inline"; userToken?: string };

const SHELL_CSS = `
:host{all:initial}
.launcher{position:fixed;bottom:20px;z-index:2147483000;width:56px;height:56px;border-radius:999px;border:0;padding:0;margin:0;cursor:pointer;display:flex;align-items:center;justify-content:center;background:var(--gk-color,#111);color:var(--gk-on,#fff);box-shadow:0 6px 20px rgba(0,0,0,.18);transition:transform .15s ease}
.launcher:hover{transform:scale(1.05)}
.launcher:focus-visible{outline:2px solid var(--gk-color,#111);outline-offset:3px}
.launcher svg{width:26px;height:26px}
.panel{position:fixed;bottom:88px;z-index:2147483001;width:min(400px,calc(100vw - 32px));height:min(640px,calc(100dvh - 120px));border-radius:16px;overflow:hidden;background:#fff;box-shadow:0 12px 40px rgba(0,0,0,.18);display:none;flex-direction:column}
.panel[data-open="true"]{display:flex}
.right{right:20px}.left{left:20px}
.scrim{position:fixed;inset:0;z-index:2147483000;background:rgba(0,0,0,.35);display:none}
.scrim[data-on="true"]{display:block}
.panel[data-expanded="true"]{left:50%;right:auto;bottom:auto;top:50%;transform:translate(-50%,-50%);width:min(980px,calc(100vw - 48px));height:min(900px,calc(100dvh - 48px))}
.bar{display:none}
/* El chat trae su propia barra (nombre, «Nueva conversación», cerrar); \`.bar\` queda para quien la quiera. */
iframe{border:0;width:100%;flex:1;min-height:0;color-scheme:normal}
.inline{position:relative;display:flex;width:100%;height:100%;border-radius:inherit;overflow:hidden}
@media (max-width:640px){
  .panel,.panel[data-expanded="true"]{inset:0;transform:none;width:100vw;height:100dvh;border-radius:0;bottom:auto}
  .scrim[data-on="true"]{display:none}
}
@media (prefers-reduced-motion:reduce){.launcher{transition:none}}
`;

const ICON_CHAT = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M21 12a8 8 0 0 1-11.6 7.1L4 20l1-4.6A8 8 0 1 1 21 12Z"/></svg>';
const ICON_X = '<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M18 6 6 18M6 6l12 12"/></svg>';

/** Texto que se lee bien sobre `hex` (negro o blanco). */
function onColor(hex: string): string {
  const m = /^#?([0-9a-f]{6})$/i.exec(hex);
  if (!m) return "#fff";
  const n = parseInt(m[1], 16);
  const lum = (0.2126 * ((n >> 16) & 255) + 0.7152 * ((n >> 8) & 255) + 0.0722 * (n & 255)) / 255;
  return lum > 0.6 ? "#111" : "#fff";
}

function frameUrl(o: Opts, base: string): string | null {
  let u: URL;
  if (o.frame) u = new URL(o.frame, base);
  else if (o.agent && /^[a-z0-9_]{6,80}$/i.test(o.agent)) u = new URL(`/embed/a/${o.agent}`, base);
  else return null;
  if (o.lang) u.searchParams.set("lang", o.lang);
  // El color del sitio pinta también el chat (tu burbuja, la inicial del agente).
  if (o.color && /^#[0-9a-f]{6}$/i.test(o.color)) u.searchParams.set("color", o.color);
  return u.toString();
}

class Agent {
  readonly host: HTMLElement;
  private root: ShadowRoot;
  private panel: HTMLElement;
  private launcher: HTMLButtonElement | null = null;
  private iframe: HTMLIFrameElement | null = null;
  private ready = false;
  private pending: Record<string, unknown>[] = [];
  private listeners = new Map<string, Set<Listener>>();
  private context: unknown = undefined;
  /** El usuario del sitio (JWT firmado por su servidor): `undefined` = nunca se dijo; `null` = salió. */
  private user: string | null | undefined = undefined;
  private isOpen = false;
  private expanded = false;
  private scrim: HTMLElement | null = null;
  private readonly src: string;
  private readonly origin: string;
  private readonly inline: boolean;

  constructor(host: HTMLElement, src: string, private o: Opts) {
    this.host = host;
    this.src = src;
    this.origin = new URL(src).origin;
    this.inline = o.mode === "inline";
    if (o.userToken) this.user = o.userToken;
    this.root = host.shadowRoot ?? host.attachShadow({ mode: "open" });
    this.root.innerHTML = "";
    const style = document.createElement("style");
    style.textContent = SHELL_CSS;
    this.root.appendChild(style);
    const color = o.color && /^#[0-9a-f]{6}$/i.test(o.color) ? o.color : "#111111";
    host.style.setProperty("--gk-color", color);
    host.style.setProperty("--gk-on", onColor(color));
    const side = o.position === "left" ? "left" : "right";

    this.panel = document.createElement("div");
    if (this.inline) {
      this.panel.className = "inline";
    } else {
      this.panel.className = `panel ${side}`;
      this.panel.setAttribute("role", "dialog");
      this.panel.setAttribute("aria-label", o.label ?? "Chat");
      const bar = document.createElement("div");
      bar.className = "bar";
      const x = document.createElement("button");
      x.type = "button";
      x.setAttribute("aria-label", "Cerrar");
      x.innerHTML = ICON_X;
      x.onclick = () => this.close();
      bar.appendChild(x);
      this.panel.appendChild(bar);
      const b = document.createElement("button");
      b.type = "button";
      b.className = `launcher ${side}`;
      b.setAttribute("aria-label", o.label ?? "Abrir chat");
      b.setAttribute("aria-expanded", "false");
      b.innerHTML = ICON_CHAT;
      b.onclick = () => this.toggle();
      // Calentar el iframe con la intención (pasar el mouse / enfocar), no al cargar la página.
      b.addEventListener("pointerenter", () => this.ensureFrame(), { once: true });
      b.addEventListener("focus", () => this.ensureFrame(), { once: true });
      this.launcher = b;
      this.root.appendChild(b);
      // Expandido («modo IA»): el panel al centro, grande, con la página atenuada detrás.
      const scrim = document.createElement("div");
      scrim.className = "scrim";
      scrim.onclick = () => this.setExpanded(false);
      this.scrim = scrim;
      this.root.appendChild(scrim);
    }
    this.root.appendChild(this.panel);
    addEventListener("message", this.onMessage);
    addEventListener("keydown", this.onKey);
    if (this.inline) this.ensureFrame();
    if (o.open) this.open();
  }

  private ensureFrame() {
    if (this.iframe) return;
    const f = document.createElement("iframe");
    // Con usuario, el chat espera a saber quién es antes de abrir una conversación anónima.
    f.src = this.user ? `${this.src}${this.src.includes("?") ? "&" : "?"}auth=1` : this.src;
    f.title = this.o.label ?? "Chat";
    f.allow = "clipboard-write; microphone";
    f.referrerPolicy = "strict-origin";
    this.iframe = f;
    this.panel.appendChild(f);
  }

  /** El navegador sólo deja enfocar dentro de un iframe ajeno si la página enfoca antes el iframe. */
  private focusFrame() {
    this.iframe?.focus();
    this.post({ type: "focus" });
  }

  private post(msg: Record<string, unknown>) {
    const m = { source: "ghosty-host", ...msg };
    if (this.ready && this.iframe?.contentWindow) this.iframe.contentWindow.postMessage(m, this.origin);
    else this.pending.push(m);
  }

  private onMessage = (e: MessageEvent) => {
    if (!this.iframe || e.source !== this.iframe.contentWindow || e.origin !== this.origin) return;
    const m = e.data as { source?: string; type?: string; detail?: unknown };
    if (!m || m.source !== "ghosty-agent" || typeof m.type !== "string") return;
    if (m.type === "ready") {
      this.ready = true;
      if (this.user !== undefined) this.post({ type: "identify", token: this.user });
      if (this.context !== undefined) this.post({ type: "context", context: this.context });
      for (const p of this.pending.splice(0)) this.iframe.contentWindow!.postMessage(p, this.origin);
      if (this.isOpen) this.focusFrame();
    } else if (m.type === "close") {
      this.close();
      return;
    } else if (m.type === "toggle-expand") {
      this.setExpanded(!this.expanded);
      return;
    }
    this.emit(m.type, m.detail);
  };

  private onKey = (e: KeyboardEvent) => {
    if (e.key !== "Escape" || !this.isOpen || this.inline) return;
    if (this.expanded) this.setExpanded(false);
    else this.close();
  };

  /** Expandido: el panel al centro y grande; el chat se entera (`expanded`) para cambiar de formato. */
  setExpanded(on: boolean) {
    if (this.inline || this.expanded === on) return;
    this.expanded = on;
    this.panel.dataset.expanded = String(on);
    if (this.scrim) this.scrim.dataset.on = String(on);
    this.post({ type: "expanded", value: on });
    this.emit(on ? "expand" : "collapse");
  }

  private emit(type: string, detail?: unknown) {
    for (const l of this.listeners.get(type) ?? []) {
      try {
        l(detail);
      } catch (err) {
        console.error("[ghosty]", err);
      }
    }
    this.host.dispatchEvent(new CustomEvent(`ghosty:${type}`, { detail, bubbles: true, composed: true }));
  }

  open() {
    if (this.inline) return;
    this.ensureFrame();
    if (this.isOpen) return;
    this.isOpen = true;
    this.panel.dataset.open = "true";
    this.launcher?.setAttribute("aria-expanded", "true");
    if (this.ready) this.focusFrame();
    this.emit("open");
  }

  close() {
    if (this.inline || !this.isOpen) return;
    this.setExpanded(false);
    this.isOpen = false;
    this.panel.dataset.open = "false";
    this.launcher?.setAttribute("aria-expanded", "false");
    this.launcher?.focus();
    this.emit("close");
  }

  toggle() {
    if (this.isOpen) this.close();
    else this.open();
  }

  send(text: unknown) {
    if (typeof text !== "string" || !text.trim()) return;
    this.open();
    this.ensureFrame();
    this.post({ type: "send", text: text.slice(0, 4000) });
  }

  /** Quién es la persona en el sitio: un JWT que firma SU servidor (`null` = cerró sesión). */
  identify(token: unknown) {
    const t = typeof token === "string" && token.split(".").length === 3 ? token : null;
    if (t === this.user) return;
    this.user = t;
    if (this.ready) this.post({ type: "identify", token: t });
  }

  setContext(ctx: unknown) {
    this.context = ctx;
    if (this.ready) this.post({ type: "context", context: ctx });
  }

  on(type: unknown, fn: unknown) {
    if (typeof type !== "string" || typeof fn !== "function") return;
    if (!this.listeners.has(type)) this.listeners.set(type, new Set());
    this.listeners.get(type)!.add(fn as Listener);
  }

  off(type: unknown, fn: unknown) {
    this.listeners.get(String(type))?.delete(fn as Listener);
  }

  destroy() {
    removeEventListener("message", this.onMessage);
    removeEventListener("keydown", this.onKey);
    this.root.innerHTML = "";
    this.iframe = null;
  }
}

function optsFrom(el: Element, prefix: "data-" | ""): Opts {
  const a = (k: string) => el.getAttribute(prefix + k) ?? undefined;
  return {
    agent: a("agent"),
    frame: a("frame"),
    color: a("color"),
    position: a("position") === "left" ? "left" : "right",
    label: a("label"),
    lang: a("lang"),
    open: a("open") !== undefined && a("open") !== "false",
    mode: a("mode") === "inline" ? "inline" : "bubble",
    userToken: a("user-token"),
  };
}

const script = document.currentScript as HTMLScriptElement | null;
const BASE = script?.src ?? location.href;

/** `<ghosty-agent>`: incrustado (`mode="inline"`) o flotante, declarativo. */
class GhostyAgentElement extends HTMLElement {
  agent: Agent | null = null;
  connectedCallback() {
    if (this.agent) return;
    const o = optsFrom(this, "");
    const src = frameUrl(o, BASE);
    if (!src) return console.error("[ghosty] <ghosty-agent>: falta `agent` o `frame`");
    if (o.mode === "inline" && !this.style.display) this.style.display = "block";
    this.agent = new Agent(this, src, o);
  }
  disconnectedCallback() {
    this.agent?.destroy();
    this.agent = null;
  }
}
if (!customElements.get("ghosty-agent")) customElements.define("ghosty-agent", GhostyAgentElement);

type Cmd = [string, ...unknown[]];
type GhostyFn = ((...args: unknown[]) => unknown) & { q?: IArguments[] | Cmd[]; version?: string; loaded?: boolean };

const w = window as unknown as { Ghosty?: GhostyFn };
const queued = (w.Ghosty?.q ?? []) as ArrayLike<unknown>[];

// El flotante del <script>: uno por página. Si el sitio ya puso un <ghosty-agent> flotante, se usa ése.
let main: Agent | null = null;
function ensureMain(): Agent | null {
  if (main) return main;
  const existing = document.querySelector("ghosty-agent:not([mode=inline])") as GhostyAgentElement | null;
  if (existing?.agent) return (main = existing.agent);
  if (!script) return null;
  const o = optsFrom(script, "data-");
  const src = frameUrl(o, BASE);
  if (!src) return null;
  const host = document.createElement("ghosty-agent-host");
  document.body.appendChild(host);
  return (main = new Agent(host, src, o));
}

function run(cmd: unknown, ...args: unknown[]): unknown {
  const a = ensureMain();
  if (!a) {
    console.error("[ghosty] falta data-agent en el <script> (o un <ghosty-agent>)");
    return;
  }
  switch (cmd) {
    case "open": return a.open();
    case "close": return a.close();
    case "toggle": return a.toggle();
    case "expand": a.open(); return a.setExpanded(true);
    case "collapse": return a.setExpanded(false);
    case "send": return a.send(args[0]);
    case "context": return a.setContext(args[0]);
    case "identify": return a.identify(args[0]);
    case "logout": return a.identify(null);
    case "on": return a.on(args[0], args[1]);
    case "off": return a.off(args[0], args[1]);
    case "shutdown":
      a.destroy();
      a.host.remove();
      main = null;
      return;
    default:
      console.warn(`[ghosty] comando desconocido: ${String(cmd)}`);
  }
}

const api = Object.assign((...args: unknown[]) => run(args[0], ...args.slice(1)), { version: __GHOSTYKIT_VERSION__, loaded: true }) as GhostyFn;
w.Ghosty = api;

function boot() {
  if (script?.getAttribute("data-agent") || script?.getAttribute("data-frame")) ensureMain();
  for (const c of queued) run(...(Array.from(c) as Cmd));
}
if (document.body) boot();
else addEventListener("DOMContentLoaded", boot, { once: true });

