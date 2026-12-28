// Themes: one dark and one light, each of which can be changed, as in KurobaEx. GPLv3.
package kurobaex.app

import kotlinx.coroutines.flow.first
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Slider
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kurobaex.core.KurobaTheme
import kurobaex.core.Themes
import kurobaex.core.color
import kurobaex.core.colorText
import kurobaex.core.parseColor
import kurobaex.core.readTheme
import kurobaex.core.themeColors
import kurobaex.core.withColor
import kurobaex.core.writeTheme
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

private const val GALLERY = "https://api.github.com/repos/K1rakishou/KurobaEx-themes/contents/themes"

private fun parseTheme(json: String?): KurobaTheme? = runCatching {
    @Suppress("UNCHECKED_CAST")
    readTheme(Gson().fromJson(json, Map::class.java) as Map<String, Any?>)
}.getOrNull()

class ThemeStore(saved: Map<String, String>, private val save: (String, String) -> Unit) {
    private var lightInUse by mutableStateOf(saved["theme"] == Themes.Shironeko.name)
    private var darkTheme by mutableStateOf(parseTheme(saved["theme-dark"])?.takeIf { !it.isLight } ?: Themes.Kuroneko)
    private var lightTheme by mutableStateOf(parseTheme(saved["theme-light"])?.takeIf { it.isLight } ?: Themes.Shironeko)

    var isLight: Boolean
        get() = lightInUse
        set(value) {
            lightInUse = value
            save("theme", if (value) Themes.Shironeko.name else Themes.Kuroneko.name)
        }

    val current get() = of(lightInUse)
    fun of(isLight: Boolean) = if (isLight) lightTheme else darkTheme

    /** Takes the place of the dark or the light theme, whichever it is. */
    fun put(theme: KurobaTheme) {
        if (theme.isLight) lightTheme = theme else darkTheme = theme
        save(if (theme.isLight) "theme-light" else "theme-dark", Gson().toJson(writeTheme(theme)))
    }

    fun reset(isLight: Boolean) = put(if (isLight) Themes.Shironeko else Themes.Kuroneko)
}

/** KurobaEx's collection of themes made by its users. */
private suspend fun loadGallery(client: OkHttpClient): List<KurobaTheme> = withContext(Dispatchers.IO) {
    fun get(url: String) = client.newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) throw IOException("Server answered ${it.code}")
        it.body.string()
    }
    JsonParser.parseString(get(GALLERY)).asJsonArray.map { it.asJsonObject }
        .filter { it.get("name").asString.endsWith(".json") && it.get("size").asLong in 1..128 * 1024 }
        .mapNotNull { file -> runCatching { parseTheme(get(file.get("download_url").asString)) }.getOrNull() }
}

@Composable
private fun Swatches(theme: KurobaTheme) = Row(Modifier.border(1.dp, Color.Gray)) {
    listOf(theme.primary, theme.back, theme.backSecondary, theme.accent, theme.textPrimary, theme.postSubject, theme.postQuote)
        .forEach { Box(Modifier.size(20.dp).background(Color(it))) }
}

@Composable
fun ThemesDialog(theme: KurobaTheme, browser: Browser, store: ThemeStore, onClose: () -> Unit) {
    var editing by remember { mutableStateOf<Boolean?>(null) }
    var gallery by remember { mutableStateOf<List<KurobaTheme>?>(null) }
    var showGallery by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    editing?.let { isLight -> return ThemeEditor(theme, store, store.of(isLight)) { editing = null } }

    DialogBox(theme, 600, onClose) {
        Column(Modifier.padding(20.dp)) {
            Text("Themes", fontWeight = FontWeight.Bold)
            for (isLight in listOf(false, true)) {
                val slot = store.of(isLight)
                Text(if (isLight) "Light theme" else "Dark theme", Modifier.padding(top = 12.dp), color = Color(theme.accent))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Swatches(slot)
                    Text(slot.name, Modifier.weight(1f))
                    TextButton(onClick = { store.isLight = isLight }) { Text(if (store.isLight == isLight) "In use" else "Use") }
                    TextButton(onClick = {
                        store.isLight = isLight
                        editing = isLight
                    }) { Text("Edit") }
                    TextButton(onClick = {
                        saveFile("Save the theme", "${slot.name}.json")?.let { file ->
                            message = runCatching { file.writeText(Gson().newBuilder().setPrettyPrinting().create().toJson(writeTheme(slot))) }
                                .fold({ "Saved to ${file.path}" }, { "Could not save: ${it.message}" })
                        }
                    }) { Text("Export") }
                    TextButton(onClick = { store.reset(isLight) }) { Text("Reset") }
                }
            }
            Row(Modifier.padding(top = 8.dp)) {
                TextButton(onClick = {
                    openFile("Choose a theme file")?.let { file ->
                        val found = if (file.length() > 128 * 1024) null else parseTheme(runCatching { file.readText() }.getOrNull())
                        if (found != null) {
                            store.put(found)
                            store.isLight = found.isLight
                        }
                        message = if (found == null) "This is not a KurobaEx theme." else "\"${found.name}\" is now the ${if (found.isLight) "light" else "dark"} theme."
                    }
                }) { Text("Import a file") }
                TextButton(onClick = { showGallery = true }) { Text("Theme gallery") }
            }
            message?.let { Text(it, color = Color(theme.textSecondary), fontSize = 13.sp) }
            if (showGallery) {
                LaunchedEffect(Unit) {
                    if (gallery != null) return@LaunchedEffect
                    message = "Loading the gallery from GitHub..."
                    try {
                        gallery = loadGallery(browser.client())
                        message = null
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        message = "The gallery could not be loaded: ${error.message}"
                        showGallery = false
                    }
                }
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(gallery.orEmpty()) { found ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                store.put(found)
                                store.isLight = found.isLight
                            }.padding(vertical = 6.dp),
                            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                        ) {
                            Swatches(found)
                            Text(found.name, Modifier.weight(1f))
                            Text(if (found.isLight) "light" else "dark", color = Color(theme.textHint), fontSize = 12.sp)
                        }
                    }
                }
            }
            TextButton(onClick = onClose, Modifier.align(Alignment.End)) { Text("Done") }
        }
    }
}

/** Changes show at once, everywhere. */
@Composable
private fun ThemeEditor(theme: KurobaTheme, store: ThemeStore, before: KurobaTheme, onClose: () -> Unit) {
    val edited = store.of(before.isLight)
    var chosen by remember { mutableStateOf(themeColors.first().first) }
    var text by remember(chosen) { mutableStateOf(colorText(edited.color(chosen))) }
    val color = edited.color(chosen)
    fun change(new: Long) {
        store.put(edited.withColor(chosen, new))
        text = colorText(new)
    }
    DialogBox(theme, 560, onClose) {
        Column(Modifier.padding(20.dp)) {
            OutlinedTextField(edited.name, { store.put(edited.copy(name = it.take(60).ifBlank { " " })) }, Modifier.fillMaxWidth(), label = { Text("Name of the theme") }, singleLine = true)
            Row(Modifier.padding(top = 8.dp)) {
                LazyColumn(Modifier.width(220.dp).heightIn(max = 360.dp)) {
                    items(themeColors) { (key, title) ->
                        Row(
                            Modifier.fillMaxWidth().background(if (key == chosen) Color(theme.backSecondary) else Color.Transparent)
                                .clickable { chosen = key }.padding(6.dp),
                            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(18.dp).background(Color(edited.color(key))).border(1.dp, Color.Gray))
                            Text(title, fontSize = 14.sp)
                        }
                    }
                }
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    OutlinedTextField(text, {
                        text = it
                        runCatching { parseColor(it.trim()) }.getOrNull()?.let { new -> store.put(edited.withColor(chosen, new)) }
                    }, label = { Text("Colour, for example #ff8800") }, singleLine = true)
                    for ((name, shift) in listOf("Red" to 16, "Green" to 8, "Blue" to 0, "Opacity" to 24)) {
                        val part = (color shr shift) and 0xFF
                        Text("$name: $part", fontSize = 12.sp, color = Color(theme.textHint))
                        Slider(part.toFloat(), { change((color and (0xFFL shl shift).inv()) or (it.toLong() shl shift)) }, valueRange = 0f..255f)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                TextButton(onClick = {
                    store.put(before)
                    onClose()
                }) { Text("Undo changes") }
                TextButton(onClick = onClose) { Text("Done") }
            }
        }
    }
}
