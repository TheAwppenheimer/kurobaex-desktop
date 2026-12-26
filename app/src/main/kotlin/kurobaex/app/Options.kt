package kurobaex.app

import androidx.compose.material.Checkbox
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A yes/no setting that is saved as soon as it changes. */
class Option(private val key: String, default: Boolean, private val options: Options) {
    private var current by mutableStateOf(options.saved[key]?.toBooleanStrictOrNull() ?: default)
    var on: Boolean
        get() = current
        set(value) {
            current = value
            options.save(key, value.toString())
        }
}

/** Settings of the side panel and the viewer. The defaults are KurobaEx's. */
class Options(val saved: Map<String, String>, val save: (String, String) -> Unit) {
    private fun option(key: String, default: Boolean) = Option(key, default, this)

    val drawerGrid = option("drawer-grid", true)
    val drawerMoveToTop = option("drawer-move-to-top", true)
    val drawerHistory = option("drawer-history", true)
    val drawerDeleteButton = option("drawer-delete-button", true)
    val restoreCatalog = option("restore-catalog", true)
    val restoreThread = option("restore-thread", true)

    val transparency = option("viewer-transparency", false)
    val revealSpoilers = option("viewer-reveal-spoilers", true)
    val loop = option("video-loop", true)
    val startMuted = option("video-start-muted", true)
    val resetToStart = option("video-reset-to-start", false)
    val nextAfterDownload = option("viewer-next-after-download", false)
    val pauseInBackground = option("viewer-pause-in-background", true)
    /** Off: one file ahead and behind. On: two. */
    val preloadTwo = option("viewer-preload-two", false)
}

@Composable
fun OptionItem(title: String, option: Option) {
    DropdownMenuItem(onClick = { option.on = !option.on }) {
        Checkbox(option.on, onCheckedChange = null)
        Text(title, Modifier.padding(start = 10.dp), fontSize = 14.sp)
    }
}

/** An entry of KurobaEx's menu that this app does not have yet. */
@Composable
fun MissingItem(title: String, reason: String = "not built yet") {
    DropdownMenuItem(enabled = false, onClick = {}) { Text("$title ($reason)", fontSize = 14.sp) }
}
