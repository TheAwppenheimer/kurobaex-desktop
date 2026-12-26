# Architecture

Layers, each using only the ones below it:

1. Window and screens (`app`: `Main.kt`, `MainScreen.kt`)
2. App rules (bookmarks, filters, downloads, posting): not built
3. Site engines, adapted from KurobaEx: `sites` (4chan reading only)
4. Storage and network (`app`: `Database.kt`, `Network.kt`)
5. Windows services (notifications, tray, secure storage, mpv): not built

`parser` is KurobaEx's core-parser module, with Android logging replaced; its tests are included.

`core` holds logic with no UI or library dependencies, so it is quick to test.

Choices: Kotlin, Compose Desktop, Room with bundled SQLite, OkHttp. Versions of Kotlin, KSP, Room, OkHttp and coroutines match KurobaEx's `libs.versions.toml`.

Not yet decided: the embedded browser for security checks, and how mpv draws inside the window. Both need trial runs on Windows.
