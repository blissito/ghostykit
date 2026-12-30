# Native apps: iPhone, Mac and Android

The same protocol ([protocol.md](protocol.md)) and the same reducer as the web package, without a WebView. Three pieces, use the ones you need:

| | Swift | What it does |
|---|---|---|
| Engine | `GhostykitAGUI` | Talks to any AG-UI endpoint (`AGUITransport`) and turns events into a thread (`AGUIReducer`). No UI. |
| Text | `GhostykitText` | `PacedText`: answers fade in at a steady pace even if the network sends bursts. `MarkdownText`: headings, lists, code, tables. |
| Calendar | `GhostykitCalendar` | `Pager`: swipe days, weeks or months. `LongPressDrag` (iOS 18): press and drag an event inside a scrolling grid. |

iOS 17+ and macOS 14+. Before iOS 18 the text keeps its pace but doesn't fade.

## Install

**Swift.** In Xcode, *Add Package Dependencies* → `https://github.com/blissito/ghostykit`, or in XcodeGen:

```yaml
packages:
  ghostykit: { url: https://github.com/blissito/ghostykit, from: VERSION }
```

**Android.** See [`packages/android`](../packages/android).

## A chat, complete

```swift
import GhostykitAGUI
import GhostykitText
import SwiftUI

@MainActor @Observable final class Chat {
    private(set) var state = AGUIState()
    let threadId = UUID().uuidString
    private let agent = AGUITransport(url: URL(string: "https://example.com/api/agent")!) { request, rejected in
        // `rejected` is the token the server just refused: refresh it here.
        request.setValue("Bearer \(await Session.token(replacing: rejected))", forHTTPHeaderField: "Authorization")
    }

    /// No text = open the thread or reconnect: the server answers with its history.
    func send(_ text: String? = nil) async {
        let id = UUID().uuidString
        if let text { state = AGUIReducer.beginSend(state, text: text, id: id) }
        do {
            for try await event in agent.run(.init(threadId: threadId, runId: UUID().uuidString, text: text, messageId: id)) {
                state = AGUIReducer.reduce(state, event)
            }
        } catch { if text != nil { state = AGUIReducer.forget(state, id: id) } }
    }

    /// Approve or reject what the agent asked before doing it.
    func answer(_ p: AGUIState.Permission, _ yes: Bool) async {
        state = AGUIReducer.resolvePermission(state, id: p.id)
        do {
            for try await event in agent.run(.init(threadId: threadId, runId: UUID().uuidString, resume: [.init(interruptId: p.id, approved: yes)])) {
                state = AGUIReducer.reduce(state, event)
            }
        } catch { await send() }
    }
}

struct ChatView: View {
    @State private var chat = Chat()
    @State private var draft = ""

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 16) {
                ForEach(Array(chat.state.turns.enumerated()), id: \.offset) { i, turn in
                    if turn.role == .user {
                        Text(turn.text).padding(12).background(.quaternary, in: .rect(cornerRadius: 18)).frame(maxWidth: .infinity, alignment: .trailing)
                    } else {
                        ForEach(turn.tools, id: \.id) { Label($0.title ?? $0.name ?? "", systemImage: $0.status == "completed" ? "checkmark" : "ellipsis") }
                        PacedText(id: turn.id ?? "\(i)", text: turn.text, mode: chat.state.busy && i == chat.state.turns.count - 1 ? .live : .still)
                    }
                }
                ForEach(chat.state.permissions, id: \.id) { p in
                    HStack { Text(p.title); Button("No") { Task { await chat.answer(p, false) } }; Button(p.preview?.verb ?? "OK") { Task { await chat.answer(p, true) } } }
                }
            }.padding()
        }
        .defaultScrollAnchor(.bottom)
        .safeAreaInset(edge: .bottom) { TextField("…", text: $draft).textFieldStyle(.roundedBorder).padding().onSubmit { let t = draft; draft = ""; Task { await chat.send(t) } } }
        .environment(\.ghostykitTheme, .init(accent: .purple, size: 16))
        .task { await chat.send() }
    }
}
```

## Worth knowing

- **Leaving stops nothing.** Closing the screen drops the stream; the run goes on in the server. To stop it, send `cancel: runId`. To come back, run without text.
- **Retrying never duplicates**: send the same `messageId`.
- **Your data travels** in `forwarded` (any JSON) and comes back in `turn.fields`. Each assistant message keeps its own id in `turn.pieces`, if you paint them apart.
- **`PacedText` modes**: `.live` while it is being written, `.arriving` when the server sends the whole answer in one piece, `.still` for history.
- **Keep bubbles cheap.** Give each one only what it paints and make it `Equatable`; if every bubble observes the whole chat, all of them redraw on every event.
- **Images in answers are off** until you say which addresses you trust (`GhostykitTheme.images`): a URL written by a model can carry data out of the phone.
- **Links open right away.** The web package asks first; here, override `\.openURL` if your agent reads content from strangers.

## Tests

`swift test` in the root. Swift, Kotlin and the web replay the same recorded streams (`packages/ghostykit/test/fixtures`).
