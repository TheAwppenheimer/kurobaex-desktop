package kurobaex.app

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kurobaex.sites.PostImage
import okhttp3.Request
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Base64
import javax.imageio.ImageIO

/**
 * Run by the build service with --smoke-test. It uses a small web server on the same machine, so it
 * checks the app's own parts (database, downloads, images, video, browser window) and no real site.
 */
suspend fun runSmokeTest(dao: SettingDao, browser: Browser, samples: File, screenshots: Boolean) {
    dao.put(SettingEntity("smoke-test", "ok"))
    check(dao.get("smoke-test") == "ok") { "Database round trip failed" }
    println("Smoke: database ok")

    val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    server.createContext("/") { exchange ->
        val path = exchange.requestURI.path
        val body = when (path) {
            "/check" -> "<h1>Test page</h1><script>setTimeout(()=>document.cookie='passed=yes;path=/',1500)</script>".toByteArray()
            "/cookies" -> (exchange.requestHeaders.getFirst("Cookie").orEmpty() + "|" +
                exchange.requestHeaders.getFirst("User-Agent").orEmpty()).toByteArray()
            else -> File(samples, path.substringAfterLast('/')).readBytes()
        }
        if (path == "/check") exchange.responseHeaders.add("Content-Type", "text/html")
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }
    server.executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    server.start()
    val root = "http://127.0.0.1:${server.address.port}"

    try {
        val items = listOf("png", "webm").map { PostImage("sample", it, "", "$root/sample.$it", false, 39_000) }
        val viewer = ViewerState(items, 0)
        browser.viewer = viewer
        withTimeout(20_000) { while (viewer.shownImage == null) delay(100) }
        check(viewer.shownImage!!.width == 640) { "Wrong image size" }
        delay(1_000)
        println("Smoke: image ok")
        if (screenshots) screenshot("image")

        viewer.move(1)
        withTimeout(30_000) {
            while ((viewer.video?.property("time-pos")?.toDoubleOrNull() ?: 0.0) < 0.5) delay(100)
        }
        check(viewer.video!!.property("vo-configured") == "yes") { "Video plays but nothing is drawn" }
        println("Smoke: video ok, drawn with ${viewer.video!!.property("current-vo")}")
        delay(1_000)
        if (screenshots) screenshot("video")
        browser.viewer = null
        delay(1_000)

        val profile = Files.createTempDirectory("kurobaex-check").toFile()
        val count = withTimeout(60_000) {
            runBrowserCheck("$root/check", "passed", null, profile, browser.session)
        }
        check(count == 1) { "Expected one cookie, got $count" }
        val seen = withContext(Dispatchers.IO) {
            browser.client().newCall(Request.Builder().url("$root/cookies").build()).execute().use { it.body.string() }
        }
        check(seen.startsWith("passed=yes|Mozilla/")) { "The app did not send the cookie back: $seen" }
        println("Smoke: browser window ok")
    } finally {
        server.stop(0)
    }
}

/** Writes a small screenshot into the build log as text. Only test pictures are ever on screen here. */
private suspend fun screenshot(name: String) = withContext(Dispatchers.IO) {
    runCatching {
        val full = Robot().createScreenCapture(Rectangle(Toolkit.getDefaultToolkit().screenSize))
        val small = BufferedImage(full.width * 3 / 4, full.height * 3 / 4, BufferedImage.TYPE_INT_RGB)
        small.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(full, 0, 0, small.width, small.height, null)
            dispose()
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(small, "jpg", it) }.toByteArray()
        Base64.getEncoder().encodeToString(bytes).chunked(4_000).forEach { println("SHOT $name $it") }
    }.onFailure { println("Screenshot failed: $it") }
}
