package kurobaex.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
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
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.darkColors
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kurobaex.core.KurobaTheme
import kurobaex.core.ProxyConfig
import kurobaex.core.ProxyType

enum class Section(val title: String) {
    BOARDS("Boards"), BOOKMARKS("Bookmarks"), HISTORY("History"), SETTINGS("Settings")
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
    MaterialTheme(colors = colors, content = content)
}

@Composable
fun MainScreen(
    catalogView: CatalogView,
    onCatalogView: (CatalogView) -> Unit,
    theme: KurobaTheme,
    section: Section,
    drawerOpen: Boolean,
    proxy: ProxyConfig?,
    browser: Browser,
    onSection: (Section) -> Unit,
    onToggleTheme: () -> Unit,
    onProxy: (ProxyConfig?) -> Unit,
) {
    KurobaMaterial(theme) {
        Surface(Modifier.fillMaxSize()) {
            Row {
                if (drawerOpen) SideDrawer(theme, section, onSection)
                if (section == Section.SETTINGS) {
                    SettingsPane(theme, proxy, browser, onToggleTheme, onProxy)
                } else {
                    SplitPanes(theme, section, browser, catalogView, onCatalogView)
                }
            }
        }
    }
}

@Composable
private fun SideDrawer(theme: KurobaTheme, current: Section, onSection: (Section) -> Unit) {
    Column(Modifier.width(200.dp).fillMaxHeight().background(Color(theme.backSecondary))) {
        Text("KurobaEx", Modifier.fillMaxWidth().background(Color(theme.primary)).padding(16.dp), fontSize = 20.sp)
        Section.entries.forEach { section ->
            Text(
                section.title,
                Modifier.fillMaxWidth().clickable { onSection(section) }.padding(16.dp),
                color = Color(if (section == current) theme.accent else theme.textPrimary),
            )
        }
    }
}

/** Catalog on the left, thread on the right, with a divider that can be dragged. */
@Composable
private fun SplitPanes(
    theme: KurobaTheme,
    section: Section,
    browser: Browser,
    catalogView: CatalogView,
    onCatalogView: (CatalogView) -> Unit,
) {
    var fraction by remember { mutableStateOf(0.4f) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val total = maxWidth
        val totalPixels = with(LocalDensity.current) { total.toPx() }

        Row(Modifier.fillMaxSize()) {
            val left = Modifier.width(total * fraction)
            if (section == Section.BOARDS) CatalogPane(theme, browser, catalogView, onCatalogView, left)
            else Placeholder(theme, "${section.title}: not built yet", left)
            Box(
                Modifier.width(6.dp).fillMaxHeight().background(Color(theme.divider))
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta ->
                            fraction = (fraction + delta / totalPixels).coerceIn(0.2f, 0.8f)
                        },
                    ),
            )
            ThreadPane(theme, browser, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Placeholder(theme: KurobaTheme, message: String, modifier: Modifier) {
    Box(modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
        Text(message, color = Color(theme.textHint))
    }
}

@Composable
private fun SettingsPane(
    theme: KurobaTheme,
    proxy: ProxyConfig?,
    browser: Browser,
    onToggleTheme: () -> Unit,
    onProxy: (ProxyConfig?) -> Unit,
) {
    var type by remember { mutableStateOf(proxy?.type ?: ProxyType.HTTP) }
    var host by remember { mutableStateOf(proxy?.host ?: "") }
    var port by remember { mutableStateOf(proxy?.port?.toString() ?: "") }
    var status by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Appearance", color = Color(theme.accent))
        Button(onClick = onToggleTheme) { Text("Theme: ${theme.name}") }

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
