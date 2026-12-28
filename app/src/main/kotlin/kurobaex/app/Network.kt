package kurobaex.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kurobaex.core.ProxyConfig
import kurobaex.core.ProxyType
import kurobaex.sites.FOURCHAN
import kurobaex.sites.Sites
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit

/** The person's proxies. The first one that serves a site is used for it. */
class Proxies(private val options: Options, private val secrets: Secrets) {
    private var list by mutableStateOf(
        read(options.saved["proxies"]) ?: listOfNotNull(ProxyConfig.deserialize(options.saved["proxy"])),
    )
    var all: List<ProxyConfig>
        get() = list
        set(value) {
            list = value
            options.save("proxies", Gson().toJson(value))
        }

    fun password(proxy: ProxyConfig) = secrets.word("proxy ${proxy.key}").orEmpty()
    fun setPassword(proxy: ProxyConfig, password: String) = secrets.remember("proxy ${proxy.key}", password)

    fun forHost(host: String): ProxyConfig? {
        // 4chan keeps its files and data under another name.
        val site = if (host.endsWith("4cdn.org")) FOURCHAN else Sites.byHost(host)?.name
        return list.firstOrNull { it.serves(site) }
    }

    val selector = object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> = listOf(forHost(uri.host.orEmpty())?.let(::javaProxy) ?: Proxy.NO_PROXY)
        override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) = Unit
    }

    /** Answers a web proxy that asks who is there. */
    val login = Authenticator { _, response ->
        val proxy = forHost(response.request.url.host)?.takeIf { it.user.isNotEmpty() }
        if (proxy == null || response.request.header("Proxy-Authorization") != null) null
        else response.request.newBuilder().header("Proxy-Authorization", Credentials.basic(proxy.user, password(proxy))).build()
    }

    init {
        // Java asks here for the name and password of SOCKS proxies.
        java.net.Authenticator.setDefault(object : java.net.Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication? =
                list.firstOrNull { it.user.isNotEmpty() && it.host == requestingHost && it.port == requestingPort }
                    ?.let { PasswordAuthentication(it.user, password(it).toCharArray()) }
        })
    }

    private companion object {
        @Suppress("SENSELESS_COMPARISON")
        fun read(json: String?): List<ProxyConfig>? = runCatching { Gson().fromJson(json, Array<ProxyConfig>::class.java) }.getOrNull()
            ?.filter { it.type != null && it.host.isNotBlank() && it.port in 1..65535 }
    }
}

// The name is resolved by the proxy, not here, so nothing about it leaks.
fun javaProxy(proxy: ProxyConfig) = Proxy(
    if (proxy.type == ProxyType.SOCKS) Proxy.Type.SOCKS else Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxy.host, proxy.port),
)

/** Cloudflare's service, as in KurobaEx. Its own addresses are given, so that nothing has to be looked up the old way. */
private val secureDns by lazy {
    DnsOverHttps.Builder().client(OkHttpClient()).url("https://cloudflare-dns.com/dns-query".toHttpUrl())
        .bootstrapDnsHosts(listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111").map(InetAddress::getByName)).build()
}

fun httpClient(proxies: Proxies?, options: Options?, session: SiteSession? = null): OkHttpClient {
    val builder = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
    if (options != null) {
        val agent = options.userAgent.value.trim()
        if (agent.isNotEmpty()) builder.addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(if (request.header("User-Agent") != null) request else request.newBuilder().header("User-Agent", agent).build())
        }
        if (options.secureDns.on) builder.dns { host -> if (host == "localhost" || host.first().isDigit()) okhttp3.Dns.SYSTEM.lookup(host) else secureDns.lookup(host) }
    }
    if (session != null) builder.cookieJar(session).addInterceptor(session)
    if (proxies != null) builder.proxySelector(proxies.selector).proxyAuthenticator(proxies.login)
    return builder.build()
}

/** A real request, used by the Settings screen to prove that networking and the proxies work. */
suspend fun countFourChanBoards(client: OkHttpClient): Int = withContext(Dispatchers.IO) {
    val request = Request.Builder().url("https://a.4cdn.org/boards.json").build()
    client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
        val root = JsonParser.parseString(response.body.string()).asJsonObject
        root.getAsJsonArray("boards").size()
    }
}
