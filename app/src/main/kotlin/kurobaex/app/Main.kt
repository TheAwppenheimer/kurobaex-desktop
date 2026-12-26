package kurobaex.app

import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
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

/** The zoom levels, in percent. */
private val ZOOMS = 50..200

/** 1200 x 800, or smaller when the screen without the taskbar has less room. */
private fun startSize(): DpSize {
    val room = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    return DpSize(minOf(1200, room.width).dp, minOf(800, room.height).dp)
}

fun main(args: Array<String>) {
    // Used by the build service to check that the program starts and can open its database.
    val smokeTest = "--smoke-test" in args
    val directory = dataDirectory()
    val log = setUpLogging(directory)
    val database = AppDatabase.open(File(directory, "kurobaex.db"))
    val dao = database.settings()
    // The build check starts clean, without what an earlier run saved.
    val saved = if (smokeTest) emptyMap() else runBlocking { dao.all().associate { it.key to it.value } }
    val savedHistory = if (smokeTest) emptyList() else runBlocking { database.history().all() }
    val savedTheme = saved["theme"]
    val savedProxy = ProxyConfig.deserialize(saved["proxy"])
    val savedView = saved["catalog-view"]
    log.info("Started")

    application {
        var theme by remember { mutableStateOf(Themes.byName(savedTheme)) }
        var proxy by remember { mutableStateOf(savedProxy) }
        var section by remember { mutableStateOf(Section.BROWSE) }
        var drawerOpen by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()

        var catalogView by remember {
            mutableStateOf(CatalogView.entries.firstOrNull { it.name == savedView } ?: CatalogView.LIST)
        }

        fun save(key: String, value: String) {
            scope.launch { dao.put(SettingEntity(key, value)) }
        }

        val windowState = rememberWindowState(size = startSize(), position = WindowPosition(Alignment.Center))
        val browser = remember {
            val options = Options(saved, ::save)
            val history = History(database.history(), scope, options, savedHistory)
            Browser(scope, directory, options, history, ::save) { proxy }.also {
                it.loadBoards()
                if (options.restoreCatalog.on) it.restoreBoards()
                if (options.restoreThread.on) it.restoreTabs()
            }
        }

        var zoom by remember { mutableStateOf(saved["zoom"]?.toIntOrNull()?.coerceIn(ZOOMS) ?: 100) }

        fun changeZoom(value: Int) {
            zoom = value.coerceIn(ZOOMS)
            save("zoom", zoom.toString())
        }

        fun toggleTheme() {
            theme = if (theme.isLight) Themes.Kuroneko else Themes.Shironeko
            scope.launch { dao.put(SettingEntity("theme", theme.name)) }
        }

        Window(
            onCloseRequest = ::exitApplication,
            title = "KurobaEx Desktop",
            state = windowState,
            onPreviewKeyEvent = { event ->
                val popups = browser.activeTab?.popups
                val escape = event.key == Key.Escape
                when {
                    event.type != KeyEventType.KeyDown -> false
                    escape && !popups.isNullOrEmpty() -> {
                        popups.removeAt(popups.lastIndex)
                        true
                    }
                    browser.viewer?.onKey(event) { browser.viewer = null } == true -> true
                    escape && drawerOpen -> {
                        drawerOpen = false
                        true
                    }
                    event.key == Key.Tab && event.isCtrlPressed -> {
                        browser.switchTab(if (event.isShiftPressed) -1 else 1)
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
                    Item("Larger", shortcut = KeyShortcut(Key.Equals, ctrl = true)) { changeZoom(zoom + 10) }
                    Item("Smaller", shortcut = KeyShortcut(Key.Minus, ctrl = true)) { changeZoom(zoom - 10) }
                    Item("Normal size", shortcut = KeyShortcut(Key.Zero, ctrl = true)) { changeZoom(100) }
                    Item("History and menu", shortcut = KeyShortcut(Key.B, ctrl = true)) {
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

            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density * zoom / 100f, density.fontScale),
            ) {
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
                    onDrawer = { drawerOpen = it },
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
                    key(viewer) { KurobaMaterial(theme) { MediaViewer(theme, browser, viewer, windowState.isMinimized) { browser.viewer = null } } }
                }
            }

            if (smokeTest) {
                LaunchedEffect(Unit) {
                    delay(3_000)
                    try {
                        val samples = File(args.first { it.startsWith("--samples=") }.substringAfter('='))
                        runSmokeTest(
                            dao, browser, samples, { catalogView = it }, { drawerOpen = it }, window,
                            screenshots = "--screenshots" in args,
                        )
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
