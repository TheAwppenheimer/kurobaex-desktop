package kurobaex.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kurobaex.core.ProxyConfig
import kurobaex.core.Themes
import java.awt.GraphicsEnvironment
import java.io.File
import java.io.RandomAccessFile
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

/** 1200 x 800, or smaller when the screen without the taskbar has less room. */
private fun startSize(): DpSize {
    val room = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    return DpSize(minOf(1200, room.width).dp, minOf(800, room.height).dp)
}

fun main(args: Array<String>) {
    // Used by the build service to check that the program starts and can open its database.
    val smokeTest = "--smoke-test" in args
    val directory = dataDirectory()
    // Two copies would overwrite each other's bookmarks, so a second start only brings back the first.
    val showRequest = File(directory, "show-window")
    val lock = RandomAccessFile(File(directory, "app.lock"), "rw").channel.tryLock()
    if (lock == null) {
        showRequest.createNewFile()
        return
    }
    showRequest.delete()
    val log = setUpLogging(directory)
    val database = AppDatabase.open(File(directory, "kurobaex.db"))
    val dao = database.settings()
    // The build check starts clean, without what an earlier run saved.
    val saved = if (smokeTest) emptyMap() else runBlocking { dao.all().associate { it.key to it.value } }
    val savedHistory = if (smokeTest) emptyList() else runBlocking { database.history().all() }
    val savedPlaces = if (smokeTest) emptyList() else runBlocking {
        database.places().removeOlderThan(System.currentTimeMillis() - 60L * 24 * 60 * 60 * 1000)
        database.places().all()
    }
    val savedBookmarks = if (smokeTest) emptyList() else runBlocking { database.bookmarks().all() }
    val savedGroups = if (smokeTest) emptyList() else runBlocking { database.bookmarks().groups() }
    val savedPosts = if (smokeTest) emptyList() else runBlocking { database.bookmarks().posts() }
    val savedHides = if (smokeTest) emptyList() else runBlocking { database.hides().all() }
    val downloads = database.downloads()
    val store = if (smokeTest) DownloadStore(downloads, emptyList(), emptyList())
    else runBlocking { DownloadStore(downloads, downloads.files(), downloads.threads()) }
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
            val places = Places(database.places(), scope, savedPlaces)
            val bookmarks = Bookmarks(database.bookmarks(), scope, options, savedBookmarks, savedGroups, savedPosts)
            Browser(scope, directory, options, history, places, bookmarks, Hides(database.hides(), scope, savedHides), store, ::save) { proxy }.also {
                it.showBoards()
                if (options.restoreCatalog.on) it.restoreBoards()
                if (options.restoreThread.on) it.restoreTabs()
            }
        }

        var hidden by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { browser.keepFresh { section != Section.SETTINGS && !hidden && !windowState.isMinimized } }

        fun showWindow() {
            hidden = false
            windowState.isMinimized = false
        }

        fun close() {
            if (browser.options.stayInTray.on) hidden = true else exitApplication()
        }

        LaunchedEffect(Unit) { browser.savedThreads.keepUpdated() }
        LaunchedEffect(Unit) { browser.watchFilters() }
        LaunchedEffect(Unit) { browser.watchBookmarks { hidden || windowState.isMinimized } }
        LaunchedEffect(Unit) {
            while (true) {
                delay(700)
                if (withContext(Dispatchers.IO) { showRequest.delete() }) showWindow()
            }
        }

        val appIcon = remember { BitmapPainter(Options::class.java.classLoader.getResourceAsStream("icon.png")!!.use(::loadImageBitmap)) }
        val tray = rememberTrayState()
        var clicked by remember { mutableStateOf<BookmarkEntity?>(null) }
        val options = browser.options
        if (options.stayInTray.on || options.notifyReplies.on || options.notifyPosts.on || options.notifyLastPage.on) {
            Tray(
                appIcon, tray, tooltip = "KurobaEx Desktop",
                onAction = {
                    showWindow()
                    val wanted = clicked
                    clicked = null
                    if (wanted != null) browser.openBookmark(wanted)
                },
            ) {
                Item("Open", onClick = ::showWindow)
                Item("Exit", onClick = ::exitApplication)
            }
        }
        LaunchedEffect(Unit) {
            browser.notify = { title, text, open ->
                clicked = open
                tray.sendNotification(Notification(title, text))
            }
        }

        fun toggleTheme() {
            theme = if (theme.isLight) Themes.Kuroneko else Themes.Shironeko
            scope.launch { dao.put(SettingEntity("theme", theme.name)) }
        }

        Window(
            onCloseRequest = ::close,
            title = "KurobaEx Desktop",
            icon = appIcon,
            visible = !hidden,
            state = windowState,
            onPreviewKeyEvent = { event ->
                val popups = browser.activeTab?.popups
                val escape = event.key == Key.Escape
                when {
                    event.type != KeyEventType.KeyDown -> false
                    // Typing in a download dialog must not steer the viewer underneath.
                    browser.downloadDialogOpen -> escape && browser.closeDownloadDialog()
                    escape && !popups.isNullOrEmpty() -> {
                        popups.removeAt(popups.lastIndex)
                        true
                    }
                    browser.viewer?.onKey(event) { browser.viewer = null } == true -> true
                    escape && !drawerOpen && browser.activeTab?.search != null -> {
                        browser.activeTab?.search = null
                        true
                    }
                    escape && drawerOpen -> {
                        drawerOpen = false
                        true
                    }
                    escape && section == Section.BROWSE && browser.closeSidePage() -> true
                    event.key == Key.F5 -> {
                        browser.refresh()
                        true
                    }
                    !event.isCtrlPressed || event.isAltPressed -> false
                    event.key == Key.Tab -> {
                        browser.switchTab(if (event.isShiftPressed) -1 else 1)
                        true
                    }
                    else -> {
                        val zoom = browser.options.zoom
                        when (event.key) {
                            Key.W -> browser.activeTab?.let(browser::closeTab)
                            Key.F -> {
                                val thread = browser.activeTab
                                if (thread != null && !event.isShiftPressed) thread.search = thread.search ?: ""
                                else browser.activeBoard?.let { it.search = it.search ?: "" }
                            }
                            Key.T -> toggleTheme()
                            Key.B -> drawerOpen = !drawerOpen
                            Key.D -> browser.activeTab?.let(browser::toggleBookmark)
                            Key.Comma -> section = if (section == Section.SETTINGS) Section.BROWSE else Section.SETTINGS
                            Key.Equals, Key.Plus, Key.NumPadAdd -> zoom.value += 10
                            Key.Minus, Key.NumPadSubtract -> zoom.value -= 10
                            Key.Zero, Key.NumPad0 -> zoom.value = 100
                            else -> return@Window false
                        }
                        true
                    }
                }
            },
        ) {
            val frameless = remember { FramelessWindow.of(window) }
            val maximized = windowState.placement == WindowPlacement.Maximized
            val actions = remember(maximized) {
                frameless?.let {
                    WindowActions(
                        maximized,
                        onDrag = it::startDrag,
                        onMinimize = { windowState.isMinimized = true },
                        onMaximize = {
                            windowState.placement = if (maximized) WindowPlacement.Floating else WindowPlacement.Maximized
                        },
                        onClose = ::close,
                    )
                }
            }

            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density * browser.options.zoom.value / 100f, density.fontScale),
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
                    window = actions,
                    minimized = windowState.isMinimized,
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
            }

            if (smokeTest) {
                LaunchedEffect(Unit) {
                    delay(3_000)
                    try {
                        val samples = File(args.first { it.startsWith("--samples=") }.substringAfter('='))
                        runSmokeTest(
                            dao, browser, samples, { catalogView = it }, { drawerOpen = it }, { section = it }, window,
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
