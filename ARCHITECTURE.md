# Architecture

Layers, each using only the ones below it:

1. Window and screens (`app`: `Main.kt`, `MainScreen.kt`)
2. App rules (bookmarks, filters, downloads, posting): not built
3. Site engines, adapted from KurobaEx: `sites` (4chan reading only)
4. Storage and network (`app`: `Database.kt`, `Network.kt`)
5. Windows services: mpv video (`Mpv.kt`) and the browser-check window (`SecurityCheck.kt`, `browser-helper`). Notifications, tray and secure storage: not built

`parser` is KurobaEx's core-parser module, with Android logging replaced; its tests are included.

`core` holds logic with no UI or library dependencies, so it is quick to test.

Choices: Kotlin, Compose Desktop, Room with bundled SQLite, OkHttp. Versions of Kotlin, KSP, Room, OkHttp and coroutines match KurobaEx's `libs.versions.toml`.

Video: files are downloaded through the app first, so the proxy always applies, then played by libmpv in a native surface inside the main window. mpv gets no mouse or keyboard input there, so the viewer has its own controls, placed below the picture because nothing can be drawn over it.

Browser checks: `browser-helper` is a small C# program using WebView2, the Edge engine in Windows. It runs only when needed and passes that site's cookies and browser name back over a private pipe. The app keeps them in memory only; WebView2 keeps its own profile in `browser-profile` inside the data folder.
