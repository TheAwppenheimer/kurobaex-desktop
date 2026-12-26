# KurobaEx Desktop

An unofficial Windows 10/11 port of [KurobaEx](https://github.com/K1rakishou/Kuroba-Experimental), written in Kotlin with Compose Desktop. Licensed under GPLv3 (see `COPYING.txt`). Original work and theme colors are by K1rakishou and contributors.

**Status: early foundation.** It builds and starts on GitHub's Windows server; it has not yet been tried on a Windows 10 or 11 PC. First browsing works for 4chan only: board list, catalog, thread, thumbnails, full images and video.

## What the code contains
- Main window with a side panel and two resizable panes: boards and catalog on the left, the thread on the right
- Dark (Kuroneko) and light (Shironeko) themes, remembered between runs
- Settings with one HTTP or SOCKS proxy and a real connection test against 4chan
- A settings database and a log file in `%LOCALAPPDATA%\KurobaExDesktop`

## Shortcuts
F5 refresh, Ctrl+W close tab, Ctrl+Tab next tab, Ctrl+, settings, Ctrl+B side panel, Ctrl+T theme.

In the media viewer: Left/Right previous or next file, Space pause, M sound, Up/Down volume, Shift+Left/Right skip 5 seconds, Esc close.

## Portable version
Unzip the portable download and run `KurobaEx Desktop.exe`. Settings and logs are kept in its `data` folder.

## Installing
Download the installers from a successful build (see `BUILD.md`). Windows may warn that the publisher is unknown, because the installer is not code-signed.
