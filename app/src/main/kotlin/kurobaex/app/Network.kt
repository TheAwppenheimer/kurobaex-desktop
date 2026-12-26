package kurobaex.app

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kurobaex.core.ProxyConfig
import kurobaex.core.ProxyType
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

fun httpClient(proxy: ProxyConfig?, session: SiteSession? = null): OkHttpClient {
    val builder = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
    if (session != null) builder.cookieJar(session).addInterceptor(session)
    if (proxy != null) {
        val type = if (proxy.type == ProxyType.SOCKS) Proxy.Type.SOCKS else Proxy.Type.HTTP
        builder.proxy(Proxy(type, InetSocketAddress.createUnresolved(proxy.host, proxy.port)))
    }
    return builder.build()
}

/** A real request, used by the Settings screen to prove that networking and the proxy work. */
suspend fun countFourChanBoards(proxy: ProxyConfig?): Int = withContext(Dispatchers.IO) {
    val request = Request.Builder().url("https://a.4cdn.org/boards.json").build()
    httpClient(proxy).newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
        val root = JsonParser.parseString(response.body.string()).asJsonObject
        root.getAsJsonArray("boards").size()
    }
}
