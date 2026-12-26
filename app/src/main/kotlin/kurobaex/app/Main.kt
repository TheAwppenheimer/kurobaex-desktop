package kurobaex.app

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kurobaex.core.ProxyConfig
import kurobaex.core.Themes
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

fun main(args: Array<String>) {
    // Used by the build service to check that the program starts and can open its database.
    val smokeTest = "--smoke-test" in args
    val directory = dataDirectory()
    val log = setUpLogging(directory)
    val dao = AppDatabase.open(File(directory, "kurobaex.db")).settings()
    val savedTheme = runBlocking { dao.get("theme") }
    val savedProxy = ProxyConfig.deserialize(runBlocking { dao.get("proxy") })
    log.info("Started")

    application {
        var theme by remember { mutableStateOf(Themes.byName(savedTheme)) }
        var proxy by remember { mutableStateOf(savedProxy) }
        var section by remember { mutableStateOf(Section.BOARDS) }
        var drawerOpen by remember { mutableStateOf(true) }
        val scope = rememberCoroutineScope()

        val browser = remember { Browser(scope, directory) { proxy }.also { it.loadBoards() } }

        fun toggleTheme() {
            theme = if (theme.isLight) Themes.Kuroneko else Themes.Shironeko
            scope.launch { dao.put(SettingEntity("theme", theme.name)) }
        }

        Window(
            onCloseRequest = ::exitApplication,
            title = "KurobaEx Desktop",
            state = rememberWindowState(size = DpSize(1200.dp, 800.dp)),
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
            }

            MainScreen(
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

            if (smokeTest) {
                LaunchedEffect(Unit) {
                    delay(3_000)
                    try {
                        val samples = File(args.first { it.startsWith("--samples=") }.substringAfter('='))
                        runSmokeTest(dao, browser, samples, screenshots = "--screenshots" in args)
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

        browser.viewer?.let { viewer ->
            key(viewer) { MediaViewerWindow(theme, browser, viewer) { browser.viewer = null } }
        }
    }
}
