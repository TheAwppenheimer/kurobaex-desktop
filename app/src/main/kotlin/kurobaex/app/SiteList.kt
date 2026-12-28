package kurobaex.app

import kotlinx.coroutines.flow.first
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Checkbox
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import kotlinx.coroutines.launch
import kurobaex.core.KurobaTheme
import kurobaex.sites.Archive
import kurobaex.sites.ChanSite
import kurobaex.sites.FOURCHAN
import kurobaex.sites.Lynxchan
import kurobaex.sites.Sites
import kurobaex.sites.Vichan
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private class SavedBoard(val code: String, val title: String)
private class CustomSite(val name: String, val address: String, val engine: String, val boards: List<SavedBoard>?)
private class SavedSites(
    val active: List<String>?,
    val current: String?,
    val addresses: Map<String, String>?,
    val custom: List<CustomSite>?,
)

/** Which sites are turned on, their addresses, and the ones the person added. */
class SiteList(options: Options, private val save: (String, String) -> Unit) {
    private var custom = emptyList<CustomSite>()

    /** Counts changes, so that everything on screen that shows sites is drawn again. */
    private var version by mutableStateOf(0)
    private var chosen by mutableStateOf(FOURCHAN)

    val all: List<ChanSite> get() = version.let { Sites.all }
    val active: List<ChanSite> get() = all.filter { it.active }
    val current: ChanSite get() = active.firstOrNull { it.name == chosen } ?: active.firstOrNull() ?: Sites.byName(FOURCHAN)

    init {
        val saved = runCatching { Gson().fromJson(options.saved["sites"], SavedSites::class.java) }.getOrNull()
        custom = saved?.custom.orEmpty()
        Sites.custom = custom.map(::build)
        for (site in Sites.all) {
            site.active = site.name in (saved?.active ?: listOf(FOURCHAN))
            site.address = saved?.addresses?.get(site.name) ?: site.defaultAddress
        }
        chosen = saved?.current ?: FOURCHAN
    }

    private fun build(site: CustomSite): ChanSite =
        if (site.engine == "lynxchan") Lynxchan(site.name, site.address)
        else Vichan(site.name, site.address, site.boards?.map { it.code to it.title }, if (site.boards == null) "boards.json" else null)

    private fun store() {
        version++
        val moved = Sites.all.filter { it.address != it.defaultAddress }.associate { it.name to it.address }
        save("sites", Gson().toJson(SavedSites(Sites.all.filter { it.active }.map { it.name }, chosen, moved, custom)))
    }

    fun choose(site: ChanSite) {
        site.active = true
        chosen = site.name
        store()
    }

    /** Turns a site on without showing its boards. */
    fun turnOn(site: ChanSite) {
        if (site.active) return
        site.active = true
        store()
    }

    fun toggle(site: ChanSite) {
        if (site.active && active.size == 1) return // Something has to be left to browse.
        site.active = !site.active
        store()
    }

    /** Returns false when the text is not a web address. An empty one brings back the usual address. */
    fun move(site: ChanSite, text: String): Boolean {
        site.address = if (text.isBlank()) site.defaultAddress else rootOf(webAddress(text) ?: return false)
        store()
        return true
    }

    /** [boards] is null when the site sends its own list. */
    fun add(address: HttpUrl, engine: String, boards: List<Pair<String, String>>?): ChanSite {
        val root = rootOf(address)
        val entry = CustomSite(root.substringAfter("://"), root, engine, boards?.map { SavedBoard(it.first, it.second) })
        custom = custom.filter { it.name != entry.name } + entry
        Sites.custom = Sites.custom.filter { it.name != entry.name } + build(entry)
        return Sites.byName(entry.name).also(::choose)
    }

    fun isCustom(site: ChanSite) = custom.any { it.name == site.name }

    fun remove(site: ChanSite) {
        if (site.active && active.size == 1) return
        custom = custom.filter { it.name != site.name }
        Sites.custom = Sites.custom - site
        store()
    }
}

/** "https://some.site", with the port only when it is unusual. */
fun rootOf(url: HttpUrl) = url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().removeSuffix("/")

/** People leave out "https://" when they type an address. */
fun webAddress(text: String): HttpUrl? {
    val clean = text.trim()
    val url = (if ("://" in clean) clean else "https://$clean").toHttpUrlOrNull() ?: return null
    return url.takeIf { '.' in it.host || it.host == "localhost" }
}

/** Type the site to browse, or pick one from KurobaEx's list. */
@Composable
fun SitesDialog(theme: KurobaTheme, browser: Browser, onClose: () -> Unit) {
    val sites = browser.sites
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var moving by remember { mutableStateOf<String?>(null) }

    fun add() {
        if (busy || text.isBlank()) return
        busy = true
        problem = null
        scope.launch {
            problem = browser.addSite(text)
            busy = false
            if (problem == null) onClose()
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        text = {
            Column(Modifier.width(560.dp)) {
                Text("Which site do you want to browse?")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        text,
                        {
                            text = it
                            problem = null
                        },
                        Modifier.weight(1f), singleLine = true, isError = problem != null,
                        label = { Text("Site name or address, for example endchan.net") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
                    )
                    TextButton(enabled = !busy && text.isNotBlank(), onClick = ::add) { Text("Open") }
                }
                if (busy) Text("Looking at the site...", color = Color(theme.textHint), fontSize = 13.sp)
                problem?.let { Text(it, color = Color(theme.error), fontSize = 13.sp) }
                val scroll = rememberScrollState()
                Column(Modifier.heightIn(max = 360.dp).dragToScroll(scroll).verticalScroll(scroll)) {
                    val (archives, boards) = sites.all.partition { it is Archive }
                    (boards + archives).forEach { site ->
                        val heading = when (site) {
                            boards.first() -> "Sites"
                            archives.first() -> "Archives of 4chan"
                            else -> null
                        }
                        if (heading != null) Text(heading, Modifier.padding(top = 14.dp, bottom = 4.dp), color = Color(theme.accent))
                        Row(
                            Modifier.fillMaxWidth().clickable { sites.toggle(site) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Checkbox(site.active, onCheckedChange = null)
                            Column(Modifier.weight(1f)) {
                                Text(site.name + site.nickname?.let { " ($it)" }.orEmpty())
                                Text(site.host, color = Color(theme.textHint), fontSize = 12.sp)
                            }
                            if (sites.isCustom(site)) TextButton(onClick = { sites.remove(site) }) { Text("Remove") }
                            // 4chan is spread over several addresses, so it has none to change.
                            else if (site.name != FOURCHAN) TextButton(onClick = { moving = if (moving == site.name) null else site.name }) { Text("Address") }
                        }
                        if (moving == site.name) {
                            var address by remember { mutableStateOf(site.address) }
                            var wrong by remember { mutableStateOf(false) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    address, { address = it }, Modifier.weight(1f), singleLine = true, isError = wrong,
                                    label = { Text("New address, or empty for ${site.defaultAddress}") },
                                )
                                TextButton(onClick = { if (sites.move(site, address)) moving = null else wrong = true }) { Text("Save") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
