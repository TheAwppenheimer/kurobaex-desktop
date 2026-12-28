package kurobaex.app

import androidx.compose.foundation.DarkDefaultContextMenuRepresentation
import androidx.compose.foundation.LightDefaultContextMenuRepresentation
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Slider
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.darkColors
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.awt.Cursor
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kurobaex.core.KurobaTheme
import kurobaex.core.ProxyConfig
import kurobaex.core.ProxyType
import kurobaex.sites.readableSize

enum class Section(val title: String, val icon: String) {
    BROWSE("Browse", "browse"), BOOKMARKS("Bookmarks", "bookmarks"),
    DOWNLOADS("Downloads", "download"), SETTINGS("Settings", "settings")
}

@Composable
fun KurobaMaterial(theme: KurobaTheme, content: @Composable () -> Unit) {
    val base = if (theme.isLight) lightColors() else darkColors()
    val colors = base.copy(
        primary = Color(theme.accent),
        secondary = Color(theme.accent),
        background = Color(theme.back),
        surface = Color(theme.back),
        error = Color(theme.error),
        onPrimary = Color.White,
        onBackground = Color(theme.textPrimary),
        onSurface = Color(theme.textPrimary),
    )
    // KurobaEx's default text size.
    val text = MaterialTheme.typography.run { copy(body1 = body1.copy(fontSize = 16.sp, letterSpacing = 0.sp)) }
    val menus = if (theme.isLight) LightDefaultContextMenuRepresentation else DarkDefaultContextMenuRepresentation
    MaterialTheme(colors = colors, typography = text) {
        CompositionLocalProvider(LocalContextMenuRepresentation provides menus, content = content)
    }
}

@Composable
fun MainScreen(
    catalogView: CatalogView,
    onCatalogView: (CatalogView) -> Unit,
    theme: KurobaTheme,
    section: Section,
    drawerOpen: Boolean,
    window: WindowActions?,
    minimized: Boolean,
    proxy: ProxyConfig?,
    browser: Browser,
    onSection: (Section) -> Unit,
    onDrawer: (Boolean) -> Unit,
    onToggleTheme: () -> Unit,
    themes: ThemeStore,
    onProxy: (ProxyConfig?) -> Unit,
) {
    KurobaMaterial(theme) {
        CompositionLocalProvider(LocalDragToScroll provides browser.options.dragToScroll.on) { Surface(Modifier.fillMaxSize()) {
            Column {
                BoardBar(theme, browser, section, window, onSection) { onDrawer(!drawerOpen) }
                // Everything else opens below the top bar, so the window can always be moved and closed.
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (section) {
                        Section.SETTINGS ->
                            SettingsPane(theme, proxy, browser, { onSection(Section.BROWSE) }, onToggleTheme, onProxy)
                        else -> SplitPanes(theme, section, browser, catalogView, !minimized, { onSection(Section.BROWSE) }, onCatalogView)
                    }
                    ArchiveDialogs(theme, browser)
                    if (browser.showSites) SitesDialog(theme, browser) { browser.showSites = false }
                    browser.viewer?.let { viewer ->
                        key(viewer) { MediaViewer(theme, browser, viewer, catalogView, minimized) { browser.viewer = null } }
                    }
                    DownloadDialogs(theme, browser, themes)
                    if (drawerOpen) {
                        Box { Drawer(theme, browser, { onSection(Section.BROWSE) }, onToggleTheme) { onDrawer(false) } }
                    }
                }
            }
        } }
    }
}

/** Catalog on the left, thread on the right, with a divider that can be dragged. */
@Composable
private fun SplitPanes(
    theme: KurobaTheme,
    section: Section,
    browser: Browser,
    catalogView: CatalogView,
    visible: Boolean,
    onBrowse: () -> Unit,
    onCatalogView: (CatalogView) -> Unit,
) {
    val split = browser.options.split
    var fraction by remember { mutableStateOf(split.value / 1000f) }
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var moving by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val total = maxWidth
        val totalPixels = with(LocalDensity.current) { total.toPx() }

        Row(Modifier.fillMaxSize()) {
            val left = Modifier.width(total * fraction)
            if (section == Section.BROWSE) CatalogPane(theme, browser, catalogView, onCatalogView, left)
            else if (section == Section.DOWNLOADS) DownloadsPane(theme, browser, onBrowse, left)
            else BookmarksPane(theme, browser, onBrowse, left)
            // Drag to resize; a double-click goes back to one third. The place is remembered.
            Box(
                Modifier.width(10.dp).fillMaxHeight()
                    .background(Color(if (hovered || moving) theme.accent else theme.backSecondary))
                    .hoverable(source)
                    .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            fraction = 1f / 3f
                            split.value = 333
                        })
                    }
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta ->
                            fraction = (fraction + delta / totalPixels).coerceIn(0.15f, 0.8f)
                        },
                        onDragStarted = { moving = true },
                        onDragStopped = {
                            moving = false
                            split.value = (fraction * 1000).roundToInt()
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                // A small grip, so it is clear that this can be moved.
                Box(Modifier.width(3.dp).height(48.dp).background(Color(theme.textHint), CircleShape))
            }
            ThreadPane(theme, browser, visible, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SettingsPane(
    theme: KurobaTheme,
    proxy: ProxyConfig?,
    browser: Browser,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onProxy: (ProxyConfig?) -> Unit,
) {
    var type by remember { mutableStateOf(proxy?.type ?: ProxyType.HTTP) }
    var host by remember { mutableStateOf(proxy?.host ?: "") }
    var port by remember { mutableStateOf(proxy?.port?.toString() ?: "") }
    var status by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    var askClearMedia by remember { mutableStateOf(false) }
    var askClear by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().dragToScroll(scroll).verticalScroll(scroll).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = onBack) { Text("Back to browsing") }
        Text("Sites", color = Color(theme.accent))
        Button(onClick = { browser.showSites = true }) { Text("Sites (${browser.sites.active.size} turned on)") }

        Text("Appearance", color = Color(theme.accent))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onToggleTheme) { Text("Theme: ${theme.name}") }
            Button(onClick = { browser.showThemes = true }) { Text("Themes...") }
        }
        AmountSlider("Thumbnail size", browser.options.thumbnails)
        AmountSlider("Size of everything", browser.options.zoom)
        OptionItem("Drag with the mouse to scroll, as on a touch screen", browser.options.dragToScroll)

        Text("Threads", color = Color(theme.accent))
        Column {
            OptionItem("Automatically refresh the open thread", browser.options.autoRefresh)
            OptionItem("Mark unseen posts", browser.options.markUnseen)
            OptionItem("Dim threads you have opened in the catalog", browser.options.markSeenThreads)
            OptionItem("Show the full date on posts", browser.options.fullDate)
            OptionItem("Show file info on posts", browser.options.fileInfo)
            OptionItem("Always show \"Anonymous\" name", browser.options.showAnonymous)
            OptionItem("Make everyone Anonymous", browser.options.hideNames)
            OptionItem("Hide IDs", browser.options.hideIds)
        }
        Button(enabled = browser.hides.count > 0, onClick = { askClear = true }) {
            Text("Clear all post hides (${browser.hides.count})")
        }
        if (askClear) {
            AlertDialog(
                onDismissRequest = { askClear = false },
                text = { Text("Show all hidden and removed threads and posts again?") },
                confirmButton = {
                    TextButton(onClick = {
                        browser.hides.clear()
                        askClear = false
                    }) { Text("Yes") }
                },
                dismissButton = { TextButton(onClick = { askClear = false }) { Text("Do not") } },
            )
        }

        Text("Posting", color = Color(theme.accent))
        OutlinedTextField(browser.options.defaultName.value, { browser.options.defaultName.value = it }, label = { Text("Default post name") }, singleLine = true)
        OptionItem("Bookmark threads you post in", browser.options.bookmarkOwn)
        Button(onClick = { browser.signIn = true }) { Text("Sign in with a 4chan Pass or a 2ch passcode") }

        Text("Links and pictures in posts", color = Color(theme.accent))
        Column {
            OptionItem("Show titles and lengths of YouTube links", browser.options.youtubeTitles)
            OptionItem("Show titles and lengths of SoundCloud links", browser.options.soundcloudTitles)
            OptionItem("Show titles and lengths of Streamable links", browser.options.streamableTitles)
        }
        Button(onClick = { browser.showThirdEye = true }) { Text("Third eye settings (${if (browser.thirdEye.on) "on" else "off"})") }

        Text("Filters", color = Color(theme.accent))
        Button(onClick = { browser.showFilters = true }) { Text("Filters (${browser.filters.all.size})") }
        OptionItem("Bookmark new threads that match a watch filter", browser.options.watchFilters)
        AmountSlider("Check the catalogs every", browser.options.filterMinutes, " min", 5)

        Text("Bookmarks", color = Color(theme.accent))
        Column {
            OptionItem("Watch bookmarked threads for new posts", browser.options.watchBookmarks)
            OptionItem("Notify when your posts are being replied to", browser.options.notifyReplies)
            OptionItem("Notify about any new post in a bookmarked thread", browser.options.notifyPosts)
            OptionItem("Notify when a bookmarked thread hits the last page", browser.options.notifyLastPage)
            OptionItem("Keep running beside the clock when the window is closed", browser.options.stayInTray)
        }
        AmountSlider("Check while minimized, every", browser.options.backgroundMinutes, " min", 1)

        Text("Media", color = Color(theme.accent))
        Column {
            OptionItem("Enable sound posts (sounds come from other file hosts)", browser.options.soundPosts)
            OptionItem("Enable media prefetching (files of posts on screen are loaded in advance)", browser.options.prefetch)
        }
        AmountSlider("Prefetch files up to", browser.options.prefetchMegabytes, " MB", 1)
        AmountSlider("Media disk cache size", browser.options.cacheMegabytes, " MB", 100)
        var cached by remember { mutableStateOf(-1L) }
        LaunchedEffect(Unit) { cached = browser.cacheSize() }
        Button(enabled = cached > 0, onClick = {
            scope.launch {
                browser.clearCache()
                cached = browser.cacheSize()
            }
        }) { Text("Clear media cache" + if (cached >= 0) " (${readableSize(cached)})" else "") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { browser.gestureSettings = true }) { Text("Viewer gestures") }
            Button(onClick = { browser.buttonSettings = true }) { Text("Order of viewer buttons") }
        }

        Text("Downloads", color = Color(theme.accent))
        Button(onClick = { browser.saveDialog = emptyList() }) { Text("Download settings") }
        AmountSlider("Thread downloader update interval", browser.options.threadMinutes, " min", 10)
        val kept = browser.savedThreads
        Button(enabled = kept.all.any { it.bytes > 0 }, onClick = { askClearMedia = true }) {
            Text("Clear thread downloader disk cache (${readableSize(kept.all.sumOf { it.bytes })})")
        }
        if (askClearMedia) {
            AlertDialog(
                onDismissRequest = { askClearMedia = false },
                title = { Text("Clear thread downloader disk cache?") },
                text = { Text("This action will delete all downloaded media for all downloading/downloaded threads. Are you sure you want to do that?") },
                confirmButton = {
                    TextButton(onClick = {
                        kept.clearMedia()
                        askClearMedia = false
                    }) { Text("Clear cache") }
                },
                dismissButton = { TextButton(onClick = { askClearMedia = false }) { Text("Do not") } },
            )
        }

        Text("Proxy (one for all sites; per-site proxies are not built yet)", color = Color(theme.accent))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProxyType.entries.forEach { option ->
                RadioButton(selected = type == option, onClick = { type = option })
                Text(option.name, Modifier.padding(end = 12.dp))
            }
        }
        OutlinedTextField(host, { host = it }, label = { Text("Proxy address") }, singleLine = true)
        OutlinedTextField(port, { port = it }, label = { Text("Port") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val parsed = ProxyConfig.create(type, host, port)
                if (parsed == null) {
                    status = "Enter an address and a port from 1 to 65535."
                } else {
                    onProxy(parsed)
                    status = "Proxy saved."
                }
            }) { Text("Save proxy") }
            Button(onClick = {
                onProxy(null)
                host = ""
                port = ""
                status = "Proxy removed."
            }) { Text("Remove proxy") }
        }

        Text("Connection test (uses the saved proxy)", color = Color(theme.accent))
        Button(enabled = !testing, onClick = {
            testing = true
            status = "Connecting to 4chan..."
            scope.launch {
                status = try {
                    "Connected. 4chan reports ${countFourChanBoards(proxy)} boards."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    "Connection failed: ${error.message}"
                }
                testing = false
            }
        }) { Text("Test connection") }

        Text("Browser window for security checks (trial)", color = Color(theme.accent))
        Button(enabled = !testing, onClick = {
            testing = true
            status = "Waiting for the browser window. Click Done in it when the page has loaded."
            scope.launch {
                status = try {
                    when (val count = browser.browserCheck("https://boards.4chan.org/g/", null)) {
                        null -> "The browser window was closed without clicking Done."
                        else -> "The browser window works. The app received $count cookies."
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    "The browser window failed: ${error.message}"
                }
                testing = false
            }
        }) { Text("Try the browser window") }

        Box(Modifier.height(8.dp))
        Text(status)
    }
}

@Composable
private fun AmountSlider(title: String, amount: Amount, unit: String = "%", step: Int = 5) {
    // Applied on release: changing the size while dragging would move the slider away from the mouse.
    var chosen by remember(amount.value) { mutableStateOf(amount.value.toFloat()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$title: ${chosen.roundToInt()}$unit", Modifier.width(290.dp))
        Slider(
            chosen, { chosen = it }, Modifier.width(260.dp),
            valueRange = amount.range.first.toFloat()..amount.range.last.toFloat(),
            onValueChangeFinished = { amount.value = (chosen / step).roundToInt() * step },
        )
    }
}
