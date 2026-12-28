# Roadmap

| Milestone | State |
| --- | --- |
| 1 Research and architecture | Approved 26 Dec 2026 |
| 2 Foundation | Done 26 Dec 2026 |
| 3 Browsing | Done 28 Dec 2026; the user has not yet reported on other sites, archives and post details |
| 4 Media | Built 28 Dec 2026 |
| 5 User features | Built 28 Dec 2026 |
| 6 Posting | Built 28 Dec 2026; never tried on a real site |
| 7 Advanced | Built 28 Dec 2026 |
| 8 Release | Prepared; the user tests everything, then decides about publishing |

## Milestone 2
- [x] First successful build and start on Windows (build server)
- [x] Connection test works on the user's PC (26 Dec 2026)
- [x] Themes, side panel, portable use, boards, threads and thumbnails work on that PC
- [x] Trial: reuse KurobaEx's HTML parser (`parser` module)
- [x] Trial: reuse one KurobaEx site engine (4chan reading; data models simplified)
- [x] Trial: mpv video inside the window (build server)
- [x] Trial: browser window for security checks (build server, with a test page)
- [x] Tried on the user's PC. Video had no sound or controls; fixed afterwards
- [x] User approves the video and browser choices

## Milestone 3
- [x] Tabs, quote popups, links, three catalog layouts (4chan)
- [x] Layout after the original's tablet mode; board tabs, history panel, catalog menu, sorting and search
- [x] Auto refresh, unseen marks, thread search and menu
- [x] Bookmarks with watching, groups and notifications
- [x] Board archive, hidden threads and posts, albums, drag to scroll
- [x] All boards sites: Dvach, LynxChan and vichan families; sites can be added by address
- [x] Archives (FoolFuuka and Fuuka), also for opening deleted 4chan threads
- [x] Country flags, tripcodes and other post details

## Milestone 4
- [x] Download queue with retry, file and folder names, duplicates
- [x] Thread downloader, local thread archive, export
- [x] Sound posts
- [x] Image search
- [x] Viewer gestures and button order

## Milestones 5 to 7
Asked for by the user in one go on 28 December 2026. See `FEATURES.md` for what each part can do and what is missing.

## Before a public release
- [x] Licence texts inside the app, including that of the WebView2 SDK
- [ ] Problems found by the user
- [ ] Posting tried by the user on a real site
- [ ] The user decides to make the repository public
- [ ] A code-signing certificate, if the Windows warning should go away (costs money)
