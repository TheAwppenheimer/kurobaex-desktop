// Small dialogs of the viewer: image search (KurobaEx's ImageSearch.kt), gestures and the order of the buttons. GPLv3.
package kurobaex.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kurobaex.core.KurobaTheme
import java.net.URLEncoder

private val searchEngines = listOf(
    "Google" to "https://www.google.com/searchbyimage?sbisrc=cr_1&safe=off&image_url=",
    "Google Lens" to "https://lens.google.com/uploadbyurl?url=",
    "iqdb" to "https://iqdb.org/?url=",
    "SauceNao" to "https://saucenao.com/search.php?url=",
    "TinEye" to "https://tineye.com/search/?url=",
    "WAIT (trace.moe)" to "https://trace.moe/?url=",
    "Yandex" to "https://yandex.com/images/search?rpt=imageview&url=",
)

@Composable
fun ImageSearchDialog(theme: KurobaTheme, browser: Browser, image: String, onClose: () -> Unit) {
    DialogBox(theme, 380, onClose) {
        Column(Modifier.padding(vertical = 16.dp)) {
            Text("Image search", Modifier.padding(horizontal = 20.dp), fontWeight = FontWeight.Bold)
            Text("Opens in your web browser.", Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = Color(theme.textHint), fontSize = 13.sp)
            searchEngines.forEach { (name, address) ->
                Text(name, Modifier.fillMaxWidth().clickable {
                    browser.openWebsite(address + URLEncoder.encode(image, Charsets.UTF_8))
                    onClose()
                }.padding(horizontal = 20.dp, vertical = 10.dp))
            }
        }
    }
}

@Composable
fun GestureDialog(theme: KurobaTheme, options: Options, onClose: () -> Unit) {
    DialogBox(theme, 420, onClose) {
        Column(Modifier.padding(20.dp)) {
            Text("Media viewer gestures settings", fontWeight = FontWeight.Bold)
            for ((title, choice) in listOf("Pulling a file up" to options.pullUp, "Pulling a file down" to options.pullDown)) {
                Text(title, Modifier.padding(top = 12.dp), color = Color(theme.accent))
                choice.values.forEach { action ->
                    Row(Modifier.fillMaxWidth().clickable { choice.value = action }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(choice.value == action, onClick = null)
                        Text(action.title, Modifier.padding(start = 10.dp), fontSize = 14.sp)
                    }
                }
            }
            TextButton(onClick = onClose, Modifier.align(Alignment.End)) { Text("Done") }
        }
    }
}

/** Puts things in order with arrows. [onChange] is called after every move. */
@Composable
fun <T> ReorderDialog(theme: KurobaTheme, title: String, start: List<T>, name: (T) -> String, onClose: () -> Unit, onChange: (List<T>) -> Unit) {
    var items by remember { mutableStateOf(start) }
    fun move(from: Int, to: Int) {
        if (to !in items.indices) return
        items = items.toMutableList().apply { add(to, removeAt(from)) }
        onChange(items)
    }
    DialogBox(theme, 420, onClose) {
        Column(Modifier.padding(20.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            LazyColumn(Modifier.heightIn(max = 460.dp).padding(top = 8.dp)) {
                itemsIndexed(items) { index, item ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(name(item), Modifier.weight(1f), fontSize = 14.sp)
                        IconAction("up", "Move up", Color(theme.textPrimary), enabled = index > 0) { move(index, index - 1) }
                        IconAction("down", "Move down", Color(theme.textPrimary), enabled = index < items.lastIndex) { move(index, index + 1) }
                    }
                }
            }
            TextButton(onClick = onClose, Modifier.align(Alignment.End)) { Text("Done") }
        }
    }
}
