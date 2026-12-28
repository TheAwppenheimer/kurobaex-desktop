# Architecture

Layers, each using only the ones below it:

1. Window and screens (`app`: `Main.kt`, `MainScreen.kt`)
2. App rules: bookmarks are built (`Bookmarks.kt` keeps them, `Browser.watchBookmarks` checks them); downloads are built (`Downloads.kt` is the queue, `SavedThreads.kt` keeps whole threads in the data folder as a JSON file beside their media); filters are `Filters.kt` in both modules, posting is `Posting.kt` in both
3. Site engines, adapted from KurobaEx: `sites` (4chan reading only)
4. Storage and network (`app`: `Database.kt`, `Network.kt`)
5. Windows services: mpv video (`Mpv.kt`) and the browser-check window (`SecurityCheck.kt`, `browser-helper`). Notifications, tray and secure storage: not built

`parser` is KurobaEx's core-parser module, with Android logging replaced; its tests are included.

`core` holds logic with no UI or library dependencies, so it is quick to test.

Choices: Kotlin, Compose Desktop, Room with bundled SQLite, OkHttp. Versions of Kotlin, KSP, Room, OkHttp and coroutines match KurobaEx's `libs.versions.toml`.

Video: files are downloaded through the app first, so the proxy always applies. libmpv then decodes and draws each picture into memory (its software render interface), no larger than the space on screen, and Compose shows it. That costs more processor time than letting mpv draw to the window, but lets controls float over the video.

Window: `TitleBar.kt` removes only the bar Windows draws and keeps the window a normal one, so snapping and edge resizing still work. If that fails, the normal bar stays.

Data: settings and navigation history and reading places are in one Room database, version 3. `DatabaseTest` checks the update from version 1.

Browser checks: `browser-helper` is a small C# program using WebView2, the Edge engine in Windows. It runs only when needed and passes that site's cookies and browser name back over a private pipe. The app keeps them in memory only; WebView2 keeps its own profile in `browser-profile` inside the data folder.

## Sites
Every site is a `ChanSite` in the `sites` module: addresses and readers for one family (`Chan4`, `Dvach`, `Lynxchan`, `Vichan`). `Sites` holds the built-in ones and those the person added. A board is stored under a key: only the code for 4chan (`g`), site and code for others (`Endchan/ausneets`), so data from before other sites were added stays valid. Comments of all sites go through one reader, `commentSpans`; links become `ThreadLink` or `BoardLink` only for sites that are turned on.

## Added with version 0.14
- `sites/Posting.kt` says what each kind of site wants for a post and how it answers; `sites/Captchas.kt` reads captchas. Neither touches the network, so both are tested without it. `app/Posting.kt` sends, waits, shows captchas and keeps drafts; `ReplyPane.kt` is the form.
- `core/SoundSync.kt` keeps a video and its sound together. Two mpv players are used for one sound post.
- `Secrets.kt` keeps sign-in cookies, post passwords and proxy passwords, encrypted by Windows (DPAPI) for the current user.
- `Network.kt` picks a proxy per connection by the site's name. `okhttp-dnsoverhttps` is a part of OkHttp.
- `About.kt` writes a backup with SQLite's `VACUUM INTO` and restores it at the next start, before the database is opened.
- Filters, themes, proxies, drafts and combined catalogs are kept as JSON in the `setting` table.
