# Development log

## 26 December 2026
- Approved: Kotlin and Compose Desktop; a small browser window for security checks only; leave out sites marked dead; build with GitHub Actions.
- Wrote the milestone 2 foundation. It has not been compiled as a whole: the build workspace cannot download libraries, and no GitHub account is connected yet.
- GitHub connected and repository created. First build passed: tests, start-up check with database, MSI and EXE installers. The connection test and the screens have not been checked by a person yet.
- Added a portable version at the user's request.
- User ran the connection test on their PC: 4chan reported 77 boards.
- Trial: copied KurobaEx core-parser. Two files needed Android logging removed; its 11 tests pass.
- Adapted the 4chan reader into the `sites` module with simplified data models; added board list, catalog, thread and thumbnails.
- User confirmed boards, threads and thumbnails load on their PC.
- Trials passed on the build server: image and video in a viewer window (screenshots checked), and the browser window returning a cookie from a test page. No real Cloudflare check has been tried.
- User approved mpv and WebView2, and reported: no video sound, no controls, and a separate window unlike the original. Cause: an embedded mpv gets no input. The viewer now opens over the app with its own controls; the build presses real keys to check them. The build server has no speakers, so sound itself needs a person.
- Milestone 3 started: tabs, quote popups, links, catalog layouts.
- User described the original's viewer, history panel and tablet layout. Rebuilt all three from the source code: viewer controls over the video, history panel behind the menu button, board tabs, 1/3 and 2/3 split. Videos are now drawn by the app (agreed with the user, who was told it may cost some smoothness).
- At the user's request: menu and title bars merged into the top bar, back button to the board list, visible and remembered divider, thumbnails 75% larger (adjustable), shorter swipe, neighbouring files kept loaded, thread follows the viewer.
- Automatic refresh with KurobaEx's waiting times (20 s to 5 min, longer for huge threads), asking the site only for changes; unseen marks; reading place kept for 60 days; thread search and menu. Checked with a small local server whose thread changes.
- Bookmarks with watching, groups, own posts, notifications and tray. Watching is on by default (off in KurobaEx to save battery). Only one copy of the app can run on a data folder. The screenshots showed an open tab wiping its bookmark's new counts, and the open thread was not watched while minimized; both fixed and now part of the build check.

## 28 December 2026
- User tested bookmarks: all fine.
- Added the board archive, hidden and removed threads and posts, and albums. Reply chains are worked out each time from the post that was hidden; KurobaEx stores every reply of the chain.
- At the user's request, lists can be dragged with the mouse as on Android (`DragScroll.kt`). In threads, a sideways drag or holding still first selects text instead. Can be turned off in Settings.
- Other sites. KurobaEx has a list of sites with switches and an address per site; the user asked to type the site, so there is a box that takes a name, an address or a link. Unknown addresses are tried as LynxChan and vichan. Catalogs of LynxChan come page by page, as in KurobaEx.
- Archives of 4chan, read by KurobaEx's rules. The archives do not let programs like the one this was written with look at them, so the readers were tested only with made-up pages. Their board lists are built in (from KurobaEx's archives.json) instead of being read from their front pages. Choosing an archive turns it on.
- Post details: tripcodes, IDs, staff marks, flags, file info, and the options to hide names and IDs. As in KurobaEx, "Anonymous" is no longer written out unless asked for. The full date stays on by default, unlike KurobaEx.
- Milestone 4 started: download queue and saved threads. Differences from KurobaEx, on purpose: original file names stay the default, as before; two different files of one session with the same name are numbered without asking; threads from archives are fetched once instead of again and again, so the original's warning about them is not needed; posts of saved threads are stored as a file beside their media instead of in the database; the exported page is built from the app's own reading of the comment instead of copying the site's markup, which could hold scripts.
- The user asked for the whole road map without further questions and will test it all at once. Built in this order: sound posts, image search, gestures, filters, themes and post extras, posting, network and backup.
- Decisions: sounds use the proxy, so KurobaEx's warning about them is not needed. The exact address of a sound must be a public name, never this computer or the home network. Captcha solving services and faking the "Spur" check are left out. Sign-ins are encrypted by Windows. Reports open in the web browser. Settings are split into groups.
- The build check posts to a small server on the build machine. No post was ever sent to a real site.
