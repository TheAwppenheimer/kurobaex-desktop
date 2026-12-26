# KurobaEx Desktop

An unofficial Windows 10/11 port of [KurobaEx](https://github.com/K1rakishou/Kuroba-Experimental), written in Kotlin with Compose Desktop. Licensed under GPLv3 (see `COPYING.txt`). Original work and theme colors are by K1rakishou and contributors.

**Status: early foundation.** It builds and starts on GitHub's Windows server; it has not yet been tried on a Windows 10 or 11 PC. First browsing works for 4chan only: board list, catalog, thread, thumbnails, full images and video.

## What the code contains
- Main window with board tabs on top, the catalog on the left and the thread on the right
- Dark (Kuroneko) and light (Shironeko) themes, remembered between runs
- Settings with one HTTP or SOCKS proxy and a real connection test against 4chan
- A settings database and a log file in `%LOCALAPPDATA%\KurobaExDesktop`

## Shortcuts
F5 refresh, Ctrl+F search the thread, Ctrl+Shift+F search the board, Ctrl+W close tab, Ctrl+Tab next tab, Ctrl+, settings, Ctrl+B history and menu, Ctrl+plus/minus/0 zoom, Ctrl+T theme.

In the media viewer: drag sideways or use Left/Right for the previous or next file, click to hide the controls, Space pause, M sound, Up/Down volume, Shift+Left/Right skip 5 seconds, Esc close.

## Portable version
Unzip the portable download and run `KurobaEx Desktop.exe`. Settings and logs are kept in its `data` folder.

## Installing
Download the installers from a successful build (see `BUILD.md`). Windows may warn that the publisher is unknown, because the installer is not code-signed.
