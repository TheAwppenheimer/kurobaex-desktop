# KurobaEx Desktop

An unofficial Windows 10/11 port of [KurobaEx](https://github.com/K1rakishou/Kuroba-Experimental), written in Kotlin with Compose Desktop. Licensed under GPLv3 (see `COPYING.txt`). Original work and theme colors are by K1rakishou and contributors.

**Status: early foundation.** It builds and starts on GitHub's Windows server; it has not yet been tried on a Windows 10 or 11 PC. You cannot browse boards yet.

## What the code contains
- Main window with a side panel and two resizable panes (the panes are labelled "not built yet")
- Dark (Kuroneko) and light (Shironeko) themes, remembered between runs
- Settings with one HTTP or SOCKS proxy and a real connection test against 4chan
- A settings database and a log file in `%LOCALAPPDATA%\KurobaExDesktop`

## Shortcuts
Ctrl+, settings, Ctrl+B side panel, Ctrl+T theme.

## Portable version
Unzip the portable download and run `KurobaEx Desktop.exe`. Settings and logs are kept in its `data` folder.

## Installing
Download the installers from a successful build (see `BUILD.md`). Windows may warn that the publisher is unknown, because the installer is not code-signed.
