# KurobaEx Desktop

An unofficial Windows 10/11 port of [KurobaEx](https://github.com/K1rakishou/Kuroba-Experimental), written in Kotlin with Compose Desktop. Licensed under GPLv3 (see `COPYING.txt`). Original work and theme colors are by K1rakishou and contributors.

**Status: version 0.14, all planned parts built, being tested.** `FEATURES.md` lists what works, what is partial and what was never tried on a real site.

Settings, sign-ins and saved threads are in `%LOCALAPPDATA%\KurobaExDesktop`, or in the `data` folder of the portable version. Sign-ins are encrypted for the Windows user and do not move to another computer.

## Shortcuts
F5 refresh, Ctrl+F search the thread, Ctrl+Shift+F search the board, Ctrl+W close tab, Ctrl+Tab next tab, Ctrl+, settings, Ctrl+B history and menu, Ctrl+plus/minus/0 zoom, Ctrl+T theme.

In the media viewer: drag sideways or use Left/Right for the previous or next file, click to hide the controls, Space pause, M sound, Up/Down volume, Shift+Left/Right skip 5 seconds, Esc close. Pull a file down to save it and up to close (can be changed). Right-click for more.

In the reply form: Ctrl+Enter sends, Ctrl+V attaches a copied picture, and files can be dropped on it.

## Portable version
Unzip the portable download and run `KurobaEx Desktop.exe`. Settings and logs are kept in its `data` folder.

## Installing
Download the installers from a successful build (see `BUILD.md`). Windows may warn that the publisher is unknown, because the installer is not code-signed.
