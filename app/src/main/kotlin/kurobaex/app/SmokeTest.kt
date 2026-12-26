package kurobaex.app

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kurobaex.sites.Board
import kurobaex.sites.Chan4
import kurobaex.sites.PostImage
import kurobaex.sites.PostLink
import okhttp3.Request
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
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
 * checks the app's own parts (database, downloads, images, video, browser window) and uses only made-up posts.
 */
suspend fun runSmokeTest(
    dao: SettingDao,
    browser: Browser,
    samples: File,
    showView: (CatalogView) -> Unit,
    screenshots: Boolean,
) {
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
        val board = Board("test", "Build check", workSafe = true, customSpoilers = -1)
        val posts = File(samples, "thread.json").reader().use { Chan4.readThread(it, board) }.map { post ->
            post.copy(image = post.image?.copy(thumbnailUrl = "$root/sample.png", imageUrl = "$root/sample.png"))
        }
        browser.showSamples(board, (0L..6L).map { posts[0].copy(number = 100 + it, subject = "Sample thread ${it + 1}") }, posts)
        for (view in CatalogView.entries) {
            showView(view)
            delay(1_500)
            if (screenshots) screenshot("catalog${view.name.lowercase()}")
        }
        val tab = browser.activeTab!!
        check(tab.replies[100L] == listOf(101L, 102L)) { "Wrong replies: ${tab.replies}" }
        browser.follow(tab, PostLink(101))
        delay(1_000)
        if (screenshots) screenshot("popup")
        tab.popups.clear()
        browser.switchTab(-1)
        check(browser.activeTab == browser.tabs.last()) { "Switching tabs did not wrap around" }
        browser.closeTab(browser.activeTab!!)
        check(browser.tabs.size == 6 && browser.activeTab == browser.tabs.last()) { "Closing a tab went wrong" }
        withTimeout(5_000) { while (dao.get("tabs")?.contains("Sample thread 6") != true) delay(50) }
        println("Smoke: catalog, tabs and popup ok")

        val items = listOf("png", "webm").map { PostImage("sample", it, "", "$root/sample.$it", false, 39_000) }
        browser.showMedia(items, 0)
        val viewer = browser.viewer!!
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
        // Real key presses and a real click, sent through Windows, as a person would.
        val video = viewer.video!!
        suspend fun expect(name: String, value: String) = try {
            withTimeout(5_000) { while (video.property(name) != value) delay(50) }
        } catch (late: TimeoutCancellationException) {
            error("Expected $name to be $value, but it is ${video.property(name)}")
        }
        check(video.property("aid") == "1") { "The sound track was not found" }
        expect("mute", "yes")
        press(KeyEvent.VK_M)
        expect("mute", "no")
        press(KeyEvent.VK_SPACE)
        expect("pause", "yes")
        val corner = video.locationOnScreen
        withContext(Dispatchers.IO) {
            Robot().apply {
                mouseMove(corner.x + video.width / 3, corner.y + video.height / 3)
                mousePress(InputEvent.BUTTON1_DOWN_MASK)
                mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            }
        }
        expect("pause", "no")
        press(KeyEvent.VK_M)
        expect("mute", "yes")
        println("Smoke: video keys and click ok")
        delay(1_000)
        if (screenshots) screenshot("video")
        press(KeyEvent.VK_ESCAPE)
        withTimeout(5_000) { while (browser.viewer != null) delay(50) }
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

private suspend fun press(key: Int) = withContext(Dispatchers.IO) {
    Robot().apply {
        keyPress(key)
        keyRelease(key)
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
