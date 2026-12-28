package kurobaex.sites

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class PostingTest {
    private val file = DraftFile(File.createTempFile("cat", ".png").apply { writeText("abc") }, "cat.png", true)
    private fun draft(board: Board, thread: Long? = 5, captcha: CaptchaAnswer? = null) =
        Draft(board, thread, "Me", "sage", "Title", "Hello", "pw", listOf(file), captcha)

    @Test
    fun fourChan() {
        val board = Board("g", "", true, -1)
        val reply = Chan4Posting.request(draft(board, captcha = CaptchaAnswer("4chan", "abc", "012")))
        val fields = reply.fields.toMap()
        assertEquals("https://sys.4chan.org/g/post", reply.url)
        assertEquals(listOf("5", "abc", "012", "sage", "on", null), listOf("resto", "t-challenge", "t-response", "email", "spoiler", "sub").map { fields[it] })
        assertEquals("Title", Chan4Posting.request(draft(board, null)).fields.toMap()["sub"])
        fun read(body: String, code: Int = 200) = Chan4Posting.read(draft(board), code, "", body)
        assertEquals(PostResult.Posted(5, 6), read("<html><!-- thread:5,no:6 --></html>"))
        assertEquals(PostResult.Posted(7, 7), read("<!-- thread:0,no:7 -->"))
        assertEquals(PostResult.Wait(75), read("<span id=\"errmsg\">Error: You must wait 1 minute 15 seconds before posting.</span>"))
        assertTrue(read("Error: You seem to have mistyped the CAPTCHA") is PostResult.CaptchaNeeded)
        assertEquals(PostResult.Refused("Error: You are banned ;_;", true), read("<span id=\"errmsg\">Error: You are <a href=\"/banned\">banned</a> ;_;</span>"))
        assertTrue(read("", 500) is PostResult.Refused)
        assertNull(Chan4Posting.readDeletion(200, "<html>Updating index</html>"))
        assertEquals("Error: Password incorrect.", Chan4Posting.readDeletion(200, "<span id=\"errmsg\">Error: Password incorrect.</span>"))
    }

    @Test
    fun dvach() {
        val board = Board("b", "", false, -1, "2ch.hk")
        assertEquals("abc", DvachPosting.request(draft(board, captcha = CaptchaAnswer("emoji_captcha", "", "abc"))).fields.toMap()["emoji_captcha_id"])
        fun read(body: String, thread: Long? = 5) = DvachPosting.read(draft(board, thread), 200, "", body)
        assertEquals(PostResult.Posted(5, 9), read("""{"result":1,"error":null,"num":9}"""))
        assertEquals(PostResult.Posted(8, 8), read("""{"result":1,"thread":8}""", null))
        assertEquals(PostResult.CaptchaNeeded("no"), read("""{"result":0,"error":{"code":-5,"message":"no"}}"""))
        assertEquals(PostResult.Wait(35), read("""{"result":0,"error":{"code":-8,"message":"x"}}"""))
        assertEquals(PostResult.Refused("x"), read("""{"result":0,"error":{"code":-1,"message":"x"}}"""))
    }

    @Test
    fun lynxchan() {
        val end = Sites.byName("Endchan")
        val board = Board("a", "", false, -1, "Endchan")
        val json = JsonParser.parseString(end.posting!!.request(draft(board)).json).asJsonObject.getAsJsonObject("parameters")
        assertEquals("data:image/png;base64,YWJj", json.getAsJsonArray("files")[0].asJsonObject.get("content").asString)
        assertEquals("5", json.get("threadId").asString)
        val kohl = Sites.byName("Kohlchan").posting!!
        assertEquals("https://kohlchan.net/newThread.js?json=1", kohl.request(draft(board, null)).url)
        assertEquals(PostResult.Posted(5, 12), kohl.read(draft(board), 200, "", """{"status":"ok","data":12}"""))
        assertEquals(PostResult.CaptchaNeeded("Incorrect captcha"), kohl.read(draft(board), 200, "", """{"status":"error","data":"Incorrect captcha"}"""))
        assertEquals(PostResult.Refused("Flood"), kohl.read(draft(board), 200, "", """{"status":"error","data":"Flood"}"""))
    }

    @Test
    fun vichan() {
        val site = Sites.byName("Lainchan")
        val board = Board("b", "", false, -1, "Lainchan")
        val hidden = hiddenFields("<form name='post'><input name='board' value='x'><input name='hash' value='h1'><textarea name='q'>trap</textarea><input name='post' value='Reply'></form>")
        assertEquals(mapOf("hash" to "h1", "q" to "trap", "post" to "Reply"), hidden)
        val request = site.posting!!.request(draft(board), hidden)
        assertEquals("b", request.fields.toMap()["board"])
        assertEquals("h1", request.fields.toMap()["hash"])
        assertEquals(PostResult.Posted(5, 77), site.posting!!.read(draft(board), 200, "https://lainchan.org/b/res/5.html#77", "<html></html>"))
        assertEquals(PostResult.Posted(5, 5), site.posting!!.read(draft(board, null), 200, "https://lainchan.org/b/res/5.html", "<html></html>"))
        val refused = site.posting!!.read(draft(board), 200, "https://lainchan.org/post.php", "<html><title>Error</title><body><header><h1>Error</h1></header><div><h2>Flood detected; Post discarded.</h2></div></body></html>")
        assertEquals(PostResult.Refused("Flood detected; Post discarded."), refused)
        assertNull(Kun8.posting)
        assertNull(Combined.posting)
    }

    @Test
    fun captchas() {
        val picture = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
        val page = """<script>window.parent.postMessage({"twister":{"challenge":"c1","ttl":60,"ticket":"t1","tasks":[{"str":"Use the scroll bar below to <b>find</b><span style=\"display: none\">WRONG</span> the image {}, then click Next.<img src=\"data:image/png;base64,$picture\">","items":["$picture","$picture"]}]}}, '*');</script>"""
        val (captcha, ticket) = readChan4Captcha(page)
        captcha as Chan4Captcha.Tasks
        assertEquals(listOf("c1", 60, "Find the image {}", 1, 2, "t1"), listOf(captcha.challenge, captcha.seconds, captcha.tasks[0].title, captcha.tasks[0].titleImages.size, captcha.tasks[0].images.size, ticket.value))
        assertEquals(30, (readChan4Captcha("""{"twister":{"error":"Slow","cd":30}}""").first as Chan4Captcha.Cooldown).seconds)
        assertTrue((readChan4Captcha("""{"challenge":"noop"}""").first as Chan4Captcha.Tasks).tasks.isEmpty())
        assertTrue(readChan4Captcha("""{"ticket":false,"error":"x"}""").second.forget)
        assertTrue(readChan4Captcha("<script src='https://mcl.spur.us/x'>").first is Chan4Captcha.OtherCheck)
        assertTrue(readChan4Captcha("<html>").first is Chan4Captcha.Failed)
        assertEquals("ok", readEmojiCaptcha("i", """{"success":"ok"}""").second)
        assertEquals(2, readEmojiCaptcha("i", """{"image":"$picture","keyboard":["$picture","$picture"]}""").first!!.keys.size)
    }
}
