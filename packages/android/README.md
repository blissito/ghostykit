# ghostykit for Android

The Android side of [Native apps](../../docs/native.md): Kotlin and Jetpack Compose, minSdk 24, no WebView.

```kotlin
// settings.gradle.kts
maven("https://jitpack.io") { content { includeGroup("com.github.blissito") } }
// build.gradle.kts
implementation("com.github.blissito:ghostykit:0.21.8")
```

| Package | What it does |
|---|---|
| `studio.ghosty.kit.agui` | `AgUiTransport` runs a request and streams its events; `AgUiReducer` turns them into `AgUiRunState`. No UI. |
| `studio.ghosty.kit.text` | `MarkdownText` by blocks; with a `PacedReveal`, answers fade in at a steady pace. `RevealMemory` keeps saved messages still. |
| `studio.ghosty.kit.calendar` | `CalendarPager`: swipe days, weeks or months. `DragBoard`, `dropZone` and `dragItem`: press, drag and drop on another day. |

```kotlin
val state = AgUiReducer.beginSend(AgUiRunState(), id, text)
AgUiTransport(client).run(Request.Builder().url(url), RunAgentInputs.send(/* … */)).collect { item ->
    if (item is AgUiStreamItem.Event) update { AgUiReducer.reduce(it, item.event) }
}

GhostykitTheme(colors, typography, images = { it.startsWith("https://cdn.example.com/") }) {
    state.messages.forEach { m -> MarkdownText(m.text, reveal = reveals.of(m.id, m.live), writing = m.open) }
}
```

Images inside an answer are off until `images` says which addresses you trust.

Tests: `./gradlew :ghostykit:testDebugUnitTest` (they read the streams recorded in `packages/ghostykit/test/fixtures`).
