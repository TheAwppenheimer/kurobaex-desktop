package kurobaex.app

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kurobaex.core.ProxyConfig
import kurobaex.core.Themes
import java.awt.GraphicsEnvironment
import java.io.File
import java.util.logging.FileHandler
import java.util.logging.Logger
import java.util.logging.SimpleFormatter
import javax.swing.JPopupMenu
import kotlin.system.exitProcess

private fun dataDirectory(): File {
    // Portable mode: a file named portable.txt beside the .exe keeps all data in that folder.
    val programFolder = System.getProperty("jpackage.app-path")?.let { File(it).parentFile }
    if (programFolder != null && File(programFolder, "portable.txt").exists()) {
        return File(programFolder, "data").apply { mkdirs() }
    }
    val base = System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home")
    return File(base, "KurobaExDesktop").apply { mkdirs() }
}

private fun setUpLogging(directory: File): Logger {
    val logs = File(directory, "logs").apply { mkdirs() }
    val logger = Logger.getLogger("kurobaex")
    val handler = FileHandler(File(logs, "app.log").absolutePath, 1_000_000, 3, true)
    handler.formatter = SimpleFormatter()
    logger.addHandler(handler)
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        logger.severe("Crash on ${thread.name}: ${error.stackTraceToString()}")
    }
    return logger
}

/** 1200 x 800, or smaller when the screen without the taskbar has less room. */
private fun startSize(): DpSize {
    val room = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    return DpSize(minOf(1200, room.width).dp, minOf(800, room.height).dp)
}

fun main(args: Array<String>) {
    // Used by the build service to check that the program starts and can open its database.
    val smokeTest = "--smoke-test" in args
    // Otherwise menus would open behind a playing video.
    JPopupMenu.setDefaultLightWeightPopupEnabled(false)
    val directory = dataDirectory()
    val log = setUpLogging(directory)
    val dao = AppDatabase.open(File(directory, "kurobaex.db")).settings()
    val savedTheme = runBlocking { dao.get("theme") }
    val savedProxy = ProxyConfig.deserialize(runBlocking { dao.get("proxy") })
    val savedView = runBlocking { dao.get("catalog-view") }
    // The build check starts clean, without the tabs of an earlier run.
    val savedTabs = if (smokeTest) null else runBlocking { dao.get("tabs") }
    log.info("Started")

    application {
        var theme by remember { mutableStateOf(Themes.byName(savedTheme)) }
        var proxy by remember { mutableStateOf(savedProxy) }
        var section by remember { mutableStateOf(Section.BOARDS) }
        var drawerOpen by remember { mutableStateOf(true) }
        val scope = rememberCoroutineScope()

        var catalogView by remember {
            mutableStateOf(CatalogView.entries.firstOrNull { it.name == savedView } ?: CatalogView.LIST)
        }

        val browser = remember {
            Browser(
                scope, directory,
                onTabsChanged = { text -> scope.launch { dao.put(SettingEntity("tabs", text)) } },
                proxy = { proxy },
            ).also {
                it.loadBoards()
                it.restoreTabs(savedTabs)
            }
        }

        fun toggleTheme() {
            theme = if (theme.isLight) Themes.Kuroneko else Themes.Shironeko
            scope.launch { dao.put(SettingEntity("theme", theme.name)) }
        }

        Window(
            onCloseRequest = ::exitApplication,
            title = "KurobaEx Desktop",
            state = rememberWindowState(size = startSize(), position = WindowPosition(Alignment.Center)),
            onPreviewKeyEvent = { event ->
                val popups = browser.activeTab?.popups
                when {
                    event.type != KeyEventType.KeyDown -> false
                    browser.viewer?.onKey(event) { browser.viewer = null } == true -> true
                    event.key == Key.Tab && event.isCtrlPressed -> {
                        browser.switchTab(if (event.isShiftPressed) -1 else 1)
                        true
                    }
                    event.key == Key.Escape && !popups.isNullOrEmpty() -> {
                        popups.removeAt(popups.lastIndex)
                        true
                    }
                    else -> false
                }
            },
        ) {
            MenuBar {
                Menu("File", mnemonic = 'F') {
                    Item("Settings", shortcut = KeyShortcut(Key.Comma, ctrl = true)) { section = Section.SETTINGS }
                    Item("Exit", onClick = ::exitApplication)
                }
                Menu("View", mnemonic = 'V') {
                    Item("Refresh", shortcut = KeyShortcut(Key.F5)) { browser.refresh() }
                    Item("Show or hide the side panel", shortcut = KeyShortcut(Key.B, ctrl = true)) {
                        drawerOpen = !drawerOpen
                    }
                    Item("Switch light or dark theme", shortcut = KeyShortcut(Key.T, ctrl = true)) { toggleTheme() }
                }
                Menu("Tabs", mnemonic = 'T') {
                    Item("Close tab", shortcut = KeyShortcut(Key.W, ctrl = true)) {
                        browser.activeTab?.let(browser::closeTab)
                    }
                    Item("Next tab (Ctrl+Tab)") { browser.switchTab(1) }
                    Item("Previous tab (Ctrl+Shift+Tab)") { browser.switchTab(-1) }
                }
            }

            MainScreen(
                catalogView = catalogView,
                onCatalogView = { chosen ->
                    catalogView = chosen
                    scope.launch { dao.put(SettingEntity("catalog-view", chosen.name)) }
                },
                theme = theme,
                section = section,
                drawerOpen = drawerOpen,
                proxy = proxy,
                browser = browser,
                onSection = { section = it },
                onToggleTheme = ::toggleTheme,
                onProxy = { newProxy ->
                    proxy = newProxy
                    scope.launch {
                        if (newProxy == null) dao.remove("proxy")
                        else dao.put(SettingEntity("proxy", newProxy.serialize()))
                    }
                },
            )

            browser.viewer?.let { viewer ->
                key(viewer) { KurobaMaterial(theme) { MediaViewer(theme, browser, viewer) { browser.viewer = null } } }
            }

            if (smokeTest) {
                LaunchedEffect(Unit) {
                    delay(3_000)
                    try {
                        val samples = File(args.first { it.startsWith("--samples=") }.substringAfter('='))
                        runSmokeTest(dao, browser, samples, { catalogView = it }, screenshots = "--screenshots" in args)
                        println("Smoke test passed")
                        exitProcess(0)
                    } catch (error: Throwable) {
                        println("Smoke test failed: ${error.stackTraceToString()}")
                        log.severe("Smoke test failed: ${error.stackTraceToString()}")
                        exitProcess(1)
                    }
                }
            }
        }
    }
}
