# Feature parity with KurobaEx v1.3.47

Status: 1 implemented, 2 partial, 3 not yet, 4 not applicable. "Implemented" requires a successful build and a test on Windows, so nothing is 1 yet.

| Feature | Status |
| --- | --- |
| Dark and light built-in themes | 2: main colors only |
| 4chan board list, catalog (list, grid, staggered), thread, thumbnails | 2: reading works, with automatic refresh, unseen marks, deleted posts kept, reading place remembered |
| Thread tabs, reopened at start; reply counts, quote popups, clickable links, spoilers | 2: tried on the user's PC |
| Search in a thread, thread menu | 2: marks and steps through results; no filter mode |
| Theme editor, gallery, holiday themes | 3 |
| Proxies | 2: one global proxy, no login |
| Tablet layout: catalog and thread side by side, draggable remembered divider, zoom, own title bar, thumbnail size | 2: follows the original's split mode; tried on the user's PC |
| Board tabs, catalog search, sorting (all 7 orders), open by identifier, open media by url | 1 |
| Hidden and removed threads and posts, whole reply chains, list to restore them | 1 |
| Drag with the mouse to scroll, with glide (as on a touch screen) | 1 |
| Navigation history panel: grid or list, search, pin, select, delete, options | 1 |
| DNS-over-HTTPS, custom user agent | 3 |
| Sites: 4chan, 2ch.hk, 8kun, Lainchan, Sushichan, Wired-7, 370chan, Leftypol, Diochan, Endchan, Kohlchan, Krautchan, 8chan.moe | 2: reading only. Shapes checked against real answers of 2ch, 8kun, Endchan, Kohlchan (board list), Leftypol and Sushichan; the others, and all of them inside the app, not yet tried. No archive of 2ch |
| Tripcodes, poster IDs (a click shows the same person's posts), staff marks, flags, sage, post counts, file info, hiding names and IDs | 1: read from made-up examples in the shape each site sends |
| Sites screen: turn on, change the address, board list per site | 2: no reordering, icons or other settings per site |
| Archives of 4chan (Desuarchive, 4plebs, b4k, Warosu, Fireden, Archive of Sins, Archived.Moe): browse, search, open deleted threads and posts | 2: tested only with made-up pages. Posts written on the archives themselves are left out. No preview of a thread in a popup |
| Adding any vichan or LynxChan site by its address | 1, not in KurobaEx |
| Several files in one post | 1 |
| Sites and archives marked dead in the original README | Left out (approved 26 Dec 2026) |
| Scrollbar map of your posts and replies; reply chains in one view | 3 |
| Prefetching; YouTube, SoundCloud, Streamable titles and durations | 3 |
| Composite catalogs (several boards in one) | 3 |
| Board archive (4chan) | 2: not yet tried on the real site |
| Bookmarks: watching, groups with automatic grouping, my posts, notifications | 2: no notification sounds, no dragging to reorder (Move up / Move down instead) |
| Filters, filter watcher | 3 |
| Media viewer, mpv | 2: controls over the video, drag to the next file with neighbours kept ready, the thread follows along, go to post, replies, reload, download, preloading, options menu; no sound posts, gestures settings or button order; the phone notch, headset and "use mpv" options do not apply on Windows |
| Albums of catalogs and threads, with selection and download | 1 |
| Sound posts (play and create) | 3 |
| Browser window for security checks | 2: tested with a test page only, not a real Cloudflare check |
| Download queue, retry, duplicates | 1: three files at once, kept over a restart, names, folders and the question about duplicates as in the original; the folder window is Java's, not the newest Windows one |
| Thread downloader, local thread archive, export (HTML, JSON, media) | 1: no "metered network" option, as the app cannot tell what a connection costs; no start from the bookmarks screen |
| Cache limits, image search, Third Eye | 3 |
| Replies, new threads, queue, attachments, re-encoding, Catbox upload | 3 |
| Captchas, proof-of-work, 2captcha, passcode login, email verification | 3 |
| Delete and report posts | 3 |
| Settings, backup import/export, updates, changelog, licenses, logs, bug reports | 2: log file only |
| Volume-key scrolling, vibration, phone and slide layouts | 4: replaced by keyboard, mouse and panes |
