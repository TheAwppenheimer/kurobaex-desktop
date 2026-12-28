package kurobaex.app

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kurobaex.core.ProxyConfig
import kurobaex.core.ProxyType
import kurobaex.sites.Sites
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.io.File
import java.io.IOException

/** Thrown when a site wants the person to pass a check in a real browser. Not [certain] when it only sent a web page instead of data. */
class BrowserCheckNeeded(val url: String, val certain: Boolean = true) : IOException("This site asks for a browser check.")

/** Cookies that sign the person in or prove that a site knows them. They are worth keeping over a restart. */
private val lasting = setOf("4chan_pass", "pass_id", "pass_enabled", "passcode_auth", "usercode_auth", "bypass", "extraCookie")

/** Cookies from the sites and the browser window. Kept in memory only, except the [lasting] ones. */
class SiteSession : CookieJar, Interceptor {
    /** Called with the lasting cookies when one of them changes. */
    var onLasting: (List<String>) -> Unit = {}

    @Synchronized
    fun restore(lines: List<String>) {
        for (line in lines) {
            val (address, text) = line.split(' ', limit = 2).takeIf { it.size == 2 } ?: continue
            address.toHttpUrlOrNull()?.let { Cookie.parse(it, text) }?.let(cookies::add)
        }
    }

    @Synchronized
    fun cookie(host: String, name: String): String? =
        cookies.lastOrNull { it.name == name && it.expiresAt > System.currentTimeMillis() && (it.domain == host || host.endsWith(".${it.domain}") || it.domain.endsWith(".$host")) }?.value

    @Synchronized
    fun forget(host: String, names: Set<String>) {
        cookies.removeAll { it.name in names && (it.domain == host || it.domain.endsWith(".$host")) }
        tell()
    }

    private fun tell() = onLasting(cookies.filter { it.name in lasting && it.persistent }.map { "https://${it.domain}/ $it" })

    private val cookies = mutableListOf<Cookie>()
    private val userAgents = mutableMapOf<String, String>()

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        // Some sites want to see that their rules were accepted.
        val fixed = Sites.byHost(url.host)?.cookies.orEmpty()
            .map { (name, value) -> Cookie.Builder().name(name).value(value).domain(url.host).build() }
        return fixed + cookies.filter { it.matches(url) }
    }

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = cookies.forEach(::put)

    private fun put(cookie: Cookie) {
        cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
        cookies.add(cookie)
        if (cookie.name in lasting) tell()
    }

    // A site ties a passed check to the browser that passed it, so that site gets the same browser name.
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val agent = synchronized(this) {
            userAgents.entries.firstOrNull { (domain, _) ->
                request.url.host == domain || request.url.host.endsWith(".$domain")
            }?.value
        }
        val changed = request.newBuilder()
        if (agent != null) changed.header("User-Agent", agent)
        Sites.byHost(request.url.host)?.takeIf { it.sendsReferer }?.let { changed.header("Referer", it.address) }
        return chain.proceed(changed.build())
    }

    @Synchronized
    fun add(userAgent: String, received: List<Cookie>) {
        received.forEach { cookie ->
            put(cookie)
            userAgents[cookie.domain] = userAgent
        }
    }
}

/** Cloudflare marks its check pages with a header. POWBlock, used by 8chan.moe, only names itself in the page. */
fun Response.needsBrowserCheck(): Boolean {
    if (header("cf-mitigated") == "challenge") return true
    return header("Content-Type").orEmpty().startsWith("text/html") && "POWBlock" in peekBody(20_000).string()
}

/**
 * Opens the browser window and waits for the person.
 * Returns how many cookies came back, or null if they closed the window.
 */
suspend fun runBrowserCheck(
    url: String,
    waitForCookie: String?,
    proxy: ProxyConfig?,
    profile: File,
    session: SiteSession,
): Int? {
    val program = resourceFile("browser/KurobaBrowser.exe")
    if (!program.exists()) throw IOException("The browser window is missing from this build.")
    val proxyText = proxy?.let { (if (it.type == ProxyType.SOCKS) "socks5" else "http") + "://${it.host}:${it.port}" }

    return withContext(Dispatchers.IO) {
        val process = ProcessBuilder(
            program.absolutePath, url, profile.absolutePath, waitForCookie ?: "-", proxyText ?: "-",
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            val output = runInterruptible { process.inputStream.readBytes().toString(Charsets.UTF_8) }
            val code = runInterruptible { process.waitFor() }
            if (code == 3) return@withContext null
            if (output.isBlank()) throw IOException("The browser window stopped unexpectedly ($code).")
            val root = JsonParser.parseString(output).asJsonObject
            root.get("error")?.let { throw IOException(it.asString) }
            val cookies = root.getAsJsonArray("cookies").map { it.asJsonObject }.mapNotNull { item ->
                runCatching {
                    val domain = item.get("domain").asString
                    Cookie.Builder()
                        .name(item.get("name").asString)
                        .value(item.get("value").asString)
                        .path(item.get("path").asString)
                        .apply {
                            if (domain.startsWith(".")) domain(domain.drop(1)) else hostOnlyDomain(domain)
                            if (item.get("secure").asBoolean) secure()
                        }
                        .build()
                }.getOrNull()
            }
            session.add(root.get("userAgent").asString, cookies)
            cookies.size
        } finally {
            process.destroy()
        }
    }
}
