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
