# AGENTS.md — ghostykit (Ghosty Autopilot)

Guide for coding agents working in an app that installed this package. It matches the installed
version. Read it before you add an agent chat to the app. The full reference is `README.md` next to
this file; the backend contract is `docs/protocol.md` in https://github.com/blissito/ghostykit.

## What it is

The agent chat of Ghosty Studio as a React library: streamed answers, agent steps, approval cards
(human in the loop), attachments, voice notes and reconnection. It speaks AG-UI, so the backend can be
LangGraph, Mastra, CrewAI or your own endpoint: one `POST <url>` with a `RunAgentInput`, answered by
an SSE stream of AG-UI events.

| Import | Use it for |
|---|---|
| `ghostykit` (= `ghostykit/react`) | `<Piloto>`, `definePlugin`, `usePilot`, `ReplyChoices`, `Subagents`, every piece (`AgentBubble`, `Composer`, `ConfirmCard`, `Markdown`…) |
| `ghostykit/transport` | `createAgUiTransport({ url, headers?, credentials? })` (also re-exported from `ghostykit`) |
| `ghostykit/core` | Pure logic, no React: `reduceAgUiEvent(state, event)`, `extractAskUser`, `resolveReplyOptions`, text helpers |
| `ghostykit/plugins` | Ready-made plugins: `modelPicker`, `livePage`, `pilotDevtools` |
| `ghostykit/split` + `ghostykit/split.css` | `PilotoSplit`: side panel that pushes the app (bottom sheet on mobile) |
| `ghostykit/pointer` | «Señalar» glue with `@ghostystudio/pointer`: `elementReference`, `pickedPlaceholder`, `formatWithPicked` |
| `ghostykit/styles.css` | Required. Self-contained, scoped under `.piloto` |
| `ghostykit/embed.js` | No React: one `<script>`, `GhostyKit.mount(null, { url })` |

Peers: `react`, `react-dom`, `motion`, `streamdown` are required. `react-resizable-panels` + `vaul`
only for `split`; `@ghostystudio/pointer` only for `pointer`.

## Recipes

**Chat in 30 seconds:**

```tsx
import { Piloto, createAgUiTransport } from "ghostykit";
import "ghostykit/styles.css";

const transport = createAgUiTransport({ url: "/api/agent" }); // module scope, not per render

export const Pilot = () => <div style={{ height: "100%" }}><Piloto transport={transport} /></div>;
```

Common props: `skin` (`ghosty` | `easybits` | `neutral` | `denik`), `theme`, `locale` (Spanish by
default), `threadId` (reopen a stored thread), `context={() => ({ screen, selected })}` (sent every
run), `onTurnDone`, `plugins`. The `ref` (`PilotoHandle`) gives `send`, `addReference`, `pilot.stop()`.

**Customize: only with plugins.** `definePlugin({ name, tools, message, composer, events, header, … })`.
Create plugins once (module scope or `useMemo`). Each view is a component that gets `ctx`
(`send`, `addReference`, `addAttachments`, `pilot`, …). Branding = skin + `--piloto-*` CSS variables
on `.piloto` (or a plugin's `vars`). Uploads and voice go in `composer.attachments` (`upload`,
`transcribe`) — you provide them.

**Approvals:** the backend ends the run with `RUN_FINISHED.outcome: interrupt` (LangGraph
`interrupt()`); Piloto shows the card and resumes the run with the answer. Nothing to code in the UI.

**Nothing written is lost, and the connection heals:** reconnecting is built in; don't write retry loops. Add `keep` so the
draft, the message on its way and the queue survive a reload (pass the same `threadId` back), and
`wake={(ring) => { socket.on("changed", ring); return () => socket.off("changed", ring); }}` when your own socket knows the thread changed
(stable function; no data). The backend must answer an empty `messages` with `MESSAGES_SNAPSHOT` and not store a repeated message `id` twice.

**Ask with a recommendation (A or B):** tell the agent to end with an `ask-user` block, with `best` (index it recommends) and `details`
(`[{line, image}]`, images `https:` or `data:image/`), and `next` for up to two more questions. Piloto draws the cards.

**Side panel:** `usePilotoSplit({ widthKey, openKey })` + `<PilotoSplit split={split} piloto={(v) => …}>`.

**«Señalar» an element of a page:** `ref.current.addReference(elementReference(picked, fileName))`
with the `picked` you got from `@ghostystudio/pointer/picked`'s `readPickMessage`.

## Rules

- One chat per app: always `<Piloto>`. Do not build a chat by hand or copy ghostykit components into
  the app. If something is missing, it is improved in ghostykit (https://github.com/blissito/ghostykit).
- Give `<Piloto>`'s container a height: it fills it.
- Keep the AG-UI endpoint on your own origin (`credentials: "same-origin"` by default) and add
  secrets on the server, never in the browser.
- Theme through `--piloto-*` variables and skins. Never `!important`: it beats animations silently.
- Do not parse AG-UI events by hand for UI: use plugin `events`, `state` and `message.custom`.
- Turn on `pilotDevtools({ events: true })` in development to see which plugin handles each event.

MIT · https://github.com/blissito/ghostykit
