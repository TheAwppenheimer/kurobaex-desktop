// Backup, updates, log, licences and what is new.
package kurobaex.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Button
import androidx.compose.material.Checkbox
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kurobaex.core.KurobaTheme
import kurobaex.core.ProxyConfig
import kurobaex.core.ProxyType
import kurobaex.core.isNewerVersion
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Written by the packaging. A run from the source code has none. */
val appVersion: String = System.getProperty("jpackage.app-version") ?: "development"
private const val RELEASES = "https://api.github.com/repos/TheAwppenheimer/kurobaex-desktop/releases/latest"

/** What is looked up and shown on one click, in place of one dialog on top of another. */
enum class AboutPage(val title: String) { NEWS("What is new"), LOG("Log"), LICENCES("Licences"), PROXIES("Proxies") }

private fun resource(name: String) = Options::class.java.classLoader.getResource(name)?.readText().orEmpty()

/** A sentence for the person. */
suspend fun checkForUpdate(client: OkHttpClient, openPage: (String) -> Unit): String = try {
    runInterruptible(Dispatchers.IO) {
        client.newCall(Request.Builder().url(RELEASES).build()).execute().use { response ->
            when {
                response.code == 404 -> "No version has been published yet. New versions come from the build page."
                !response.isSuccessful -> "GitHub answered ${response.code}."
                else -> {
                    val release = JsonParser.parseString(response.body.string()).asJsonObject
                    val version = release.get("tag_name").asString
                    if (isNewerVersion(version, appVersion)) {
                        openPage(release.get("html_url").asString)
                        "Version $version is out. Its page was opened in your web browser."
                    } else "This is the newest version."
                }
            }
        }
    }
} catch (error: IOException) {
    "GitHub could not be reached: ${error.message}"
}

// ---- backup

private const val DATABASE = "kurobaex.db"
private const val RESTORE = "restore.zip"
private const val THREADS = "saved-threads"

/** Bookmarks, history, settings, filters and the posts of saved threads; with [media] also their files. */
fun writeBackup(data: File, target: File, media: Boolean) = writeWhole(target) { partial ->
    // A clean copy, made by the database itself while the app goes on using it.
    val copy = File(data, "backup-copy.db").apply { delete() }
    try {
        val connection = BundledSQLiteDriver().open(File(data, DATABASE).absolutePath)
        try {
            connection.execSQL("VACUUM INTO '${copy.absolutePath.replace("'", "''")}'")
        } finally {
            connection.close()
        }
        ZipOutputStream(partial.outputStream().buffered()).use { zip ->
            fun put(name: String, file: File) {
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            put(DATABASE, copy)
            val threads = File(data, THREADS)
            threads.walk().filter { it.isFile && it.extension != "part" && (media || it.name == "thread.json") }
                .forEach { put("$THREADS/${it.relativeTo(threads).invariantSeparatorsPath}", it) }
        }
    } finally {
        copy.delete()
    }
}

/** Checks a backup and puts it aside. It takes effect when the app starts the next time. Returns what is wrong, or null. */
fun prepareRestore(data: File, backup: File): String? = try {
    ZipFile(backup).use { zip ->
        val entry = zip.getEntry(DATABASE) ?: return "This is not a backup of this app."
        val start = zip.getInputStream(entry).use { it.readNBytes(16) }
        if (!start.toString(Charsets.ISO_8859_1).startsWith("SQLite format 3")) return "The backup is damaged."
    }
    writeWhole(File(data, RESTORE)) { backup.copyTo(it, overwrite = true) }
    null
} catch (error: IOException) {
    "The backup could not be read: ${error.message}"
}

/** Called before the database is opened. What was there is kept beside it. */
fun restoreIfAsked(data: File) {
    val waiting = File(data, RESTORE)
    if (!waiting.exists()) return
    val fresh = File(data, "restored").apply { deleteRecursively(); mkdirs() }
    try {
        ZipFile(waiting).use { zip ->
            for (entry in zip.entries()) {
                val file = File(fresh, entry.name).canonicalFile
                // A made-up archive must not write anywhere else.
                if (entry.isDirectory || !file.path.startsWith(fresh.canonicalPath + File.separator)) continue
                file.parentFile.mkdirs()
                zip.getInputStream(entry).use { input -> file.outputStream().use { input.copyTo(it) } }
            }
        }
        val before = File(data, "before-restore").apply { deleteRecursively(); mkdirs() }
        listOf(DATABASE, "$DATABASE-wal", "$DATABASE-shm", THREADS).map { File(data, it) }.filter { it.exists() }.forEach { it.renameTo(File(before, it.name)) }
        fresh.listFiles().orEmpty().filter { it.name == DATABASE || it.name == THREADS }.forEach { it.renameTo(File(data, it.name)) }
    } finally {
        fresh.deleteRecursively()
        waiting.delete()
    }
}

// ---- dialogs

@Composable
fun AboutDialog(theme: KurobaTheme, browser: Browser, page: AboutPage, onClose: () -> Unit) {
    if (page == AboutPage.PROXIES) return ProxiesDialog(theme, browser, onClose)
    var licence by remember { mutableStateOf("GPL-3") }
    val text by produceState("", page, licence) {
        value = withContext(Dispatchers.IO) {
            when (page) {
                AboutPage.NEWS -> resource("changelog.txt")
                AboutPage.LOG -> File(browser.dataFolder, "logs").listFiles().orEmpty().filter { it.name.startsWith("app.log") && !it.name.endsWith(".lck") }.maxByOrNull { it.lastModified() }?.readLines()?.takeLast(500)?.joinToString("\n").orEmpty().ifEmpty { "The log is empty." }
                else -> resource("licences/$licence.txt") + (if (licence == "WebView2") resourceFile("licences/WebView2.txt").takeIf { it.exists() }?.readText() ?: "The text is in the program's folder of released builds." else "")
            }
        }
    }
    DialogBox(theme, 760, onClose) {
        Column(Modifier.padding(20.dp)) {
            Text("${page.title}, KurobaEx Desktop $appVersion", fontWeight = FontWeight.Bold)
            if (page == AboutPage.LICENCES) {
                listOf(
                    "GPL-3" to "KurobaEx, this app, mpv and FFmpeg", "Apache-2.0" to "Kotlin, Compose, Room, OkHttp, Gson, JNA",
                    "MIT-BSD" to "jsoup, Skia", "WebView2" to "Microsoft WebView2 SDK",
                ).forEach { (name, parts) ->
                    Text("$name: $parts", Modifier.fillMaxWidth().clickable { licence = name }.padding(vertical = 4.dp), color = Color(if (name == licence) theme.accent else theme.textSecondary), fontSize = 14.sp)
                }
            }
            SelectionContainer(Modifier.weight(1f, fill = false)) {
                LazyColumn(Modifier.heightIn(max = 520.dp).padding(vertical = 8.dp)) {
                    items(text.lines()) { Text(it, fontSize = 13.sp, fontFamily = if (page == AboutPage.NEWS) null else FontFamily.Monospace) }
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                if (page == AboutPage.LOG) TextButton(onClick = { browser.openFolder(File(browser.dataFolder, "logs")) }) { Text("Open the log folder") }
                TextButton(onClick = onClose) { Text("Close") }
            }
        }
    }
}

@Composable
private fun ProxiesDialog(theme: KurobaTheme, browser: Browser, onClose: () -> Unit) {
    val proxies = browser.proxies
    var editing by remember { mutableStateOf<Int?>(null) }
    val tint = Color(theme.textPrimary)
    editing?.let { place ->
        val start = proxies.all.getOrNull(place) ?: ProxyConfig()
        var type by remember { mutableStateOf(start.type) }
        var host by remember { mutableStateOf(start.host) }
        var port by remember { mutableStateOf(if (start.port > 0) "${start.port}" else "") }
        var user by remember { mutableStateOf(start.user) }
        var password by remember { mutableStateOf(if (start.host.isEmpty()) "" else proxies.password(start)) }
        var sites by remember { mutableStateOf(start.sites) }
        val made = ProxyConfig.create(type, host, port)?.copy(user = user.trim(), sites = sites, enabled = start.enabled)
        return DialogBox(theme, 520, { editing = null }) {
            Column(Modifier.padding(20.dp)) {
                Row {
                    ProxyType.entries.forEach { kind ->
                        Row(Modifier.clickable { type = kind }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(type == kind, onClick = null)
                            Text(kind.name, Modifier.padding(start = 6.dp))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(host, { host = it }, Modifier.weight(2f), label = { Text("Address") }, singleLine = true)
                    OutlinedTextField(port, { port = it }, Modifier.weight(1f), label = { Text("Port") }, singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(user, { user = it }, Modifier.weight(1f), label = { Text("User (if needed)") }, singleLine = true)
                    OutlinedTextField(password, { password = it }, Modifier.weight(1f), label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
                Text("Used for these sites. None chosen: for everything.", Modifier.padding(top = 8.dp), color = Color(theme.textHint), fontSize = 13.sp)
                LazyColumn(Modifier.heightIn(max = 220.dp)) {
                    items(browser.sites.active) { site ->
                        Row(Modifier.fillMaxWidth().clickable { sites = if (site.name in sites) sites - site.name else sites + site.name }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(site.name in sites, onCheckedChange = null)
                            Text(site.name, Modifier.padding(start = 8.dp))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), Arrangement.End) {
                    TextButton(onClick = { editing = null }) { Text("Cancel") }
                    Button(enabled = made != null, onClick = {
                        proxies.setPassword(made!!, password)
                        proxies.all = if (place < proxies.all.size) proxies.all.toMutableList().also { it[place] = made } else proxies.all + made
                        editing = null
                    }) { Text("Save") }
                }
            }
        }
    }
    DialogBox(theme, 560, onClose) {
        Column(Modifier.padding(20.dp)) {
            Text("Proxies", fontWeight = FontWeight.Bold)
            Text("The first one in the list that is meant for a site is used.", color = Color(theme.textHint), fontSize = 13.sp)
            if (proxies.all.isEmpty()) Text("No proxies. Everything is loaded directly.", Modifier.padding(vertical = 12.dp))
            proxies.all.forEachIndexed { index, proxy ->
                fun change(action: MutableList<ProxyConfig>.() -> Unit) {
                    proxies.all = proxies.all.toMutableList().apply(action)
                }
                Row(Modifier.fillMaxWidth().clickable { editing = index }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(proxy.enabled, { on -> change { this[index] = proxy.copy(enabled = on) } })
                    Column(Modifier.weight(1f)) {
                        Text("${proxy.type} ${proxy.key}")
                        Text(if (proxy.sites.isEmpty()) "all sites" else proxy.sites.joinToString(", "), color = Color(theme.textHint), fontSize = 12.sp)
                    }
                    IconAction("up", "Move up", tint, enabled = index > 0) { change { add(index - 1, removeAt(index)) } }
                    IconAction("clear", "Delete", tint) { change { removeAt(index) } }
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                TextButton(onClick = { editing = proxies.all.size }) { Text("Add a proxy") }
                TextButton(onClick = onClose) { Text("Done") }
            }
        }
    }
}
