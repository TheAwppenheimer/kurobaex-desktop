# Feature parity with KurobaEx v1.3.47

Status: 1 implemented, 2 partial, 3 not yet, 4 not applicable or left out on purpose. "Implemented" means that it builds and passed the automatic check on Windows, which uses made-up posts and a small local server. What only a real site can show is said in the row.

| Feature | Status |
| --- | --- |
| Themes: dark and light, editor, import, export, gallery | 1: KurobaEx's theme files can be read and written. The gallery comes from GitHub and was not tried by the check. Holiday themes left out |
| Tablet layout, zoom, text size, thumbnail size, columns, pictures left or right, text-only mode, first file only | 1 |
| Board lists, catalogs (list, grid, staggered), threads, refresh, unseen marks, reading place | 1 |
| Board tabs, thread tabs, sorting, catalog search, open by identifier or media address | 1 |
| Combined catalogs | 1: KurobaEx shows them page by page, here all first pages at once |
| Quote popups, reply chains, marks beside the scrollbar, search in a thread with filter mode | 1: a "hot" post has 5 replies or more, a number chosen here |
| Titles of YouTube, SoundCloud and Streamable links | 2: tested with made-up answers only |
| Third Eye | 1: tested with a made-up site |
| Hidden and removed threads and posts | 1 |
| Filters: hide, highlight, remove, watch, avoid watch; import and export | 1: boards are typed instead of picked from a list. Filter files are this app's own, not KurobaEx's |
| Navigation history panel | 1 |
| Sites: 4chan, 2ch.hk, 8kun, Lainchan, Sushichan, Wired-7, 370chan, Leftypol, Diochan, Endchan, Kohlchan, Krautchan, 8chan.moe | 2: reading confirmed against real answers of 2ch, 8kun, Endchan, Kohlchan, Leftypol and Sushichan only |
| Adding any vichan or LynxChan site by its address | 1, not in KurobaEx |
| Sites screen | 2: no reordering, no settings per site |
| Archives of 4chan, search in them, opening deleted threads | 2: tested only with made-up pages; no preview in a popup |
| Search through living 4chan threads | 2: tested only with a made-up page |
| Board archive | 2: 4chan only; 2ch's is missing |
| Bookmarks: watching, groups, own posts, notifications | 2: Windows chooses the sounds; order is changed with Move up and Move down |
| Media viewer: controls, gestures, order of buttons, automatic paging, image search, copy menu | 1 |
| Sound posts: play and create | 2: sound itself needs a person to listen; creating uploads to catbox.moe and was not tried. Sounds go through the proxy, unlike KurobaEx. Saved threads do not keep the sounds |
| Albums, downloads, saved threads and their export | 1 |
| Cache limit, prefetching | 1 |
| Replies and new threads: drafts, files, drag and drop, paste, re-encoding, flags, waiting times, deleting | 2: tested against a local server only. **Nothing has ever been posted to a real site.** |
| Captchas: 4chan pictures, 2ch emoji, LynxChan letters and block bypass | 2: only 4chan's and LynxChan's were tried, with made-up ones. 2ch's puzzle and letters are missing; calculations some LynxChan sites want are left to the browser window |
| 8kun posting | 3: its captcha needs a page of its own |
| 4chan Pass and 2ch passcode | 2: not tried with real ones |
| Reporting | 1: opens the site's page in the web browser |
| Captcha solvers (2captcha and others), 4chan's "Spur" check, changing a file's checksum | 4: left out. The first two would answer or fake checks that are meant for people; re-encoding covers most uses of the third |
| Searching pictures inside the app (Searx, Yandex), email verification | 3 |
| Proxies per site, with login | 1: not divided by kind of request. SOCKS logins untested |
| DNS-over-HTTPS, own user agent | 1 |
| Backup and restore | 1: this app's own format; Android backups cannot be read |
| What is new, log, licences, check for updates | 1: the update check finds nothing until a version is published |
| Cloudflare and similar checks in a browser window | 2: tested with a test page only |
| Volume keys, vibration, phone and slide layouts, metered networks, notch, headset | 4: no counterpart on a desktop |
| Sites and archives marked dead in the original README | 4: left out (approved 26 Dec 2026) |
