package kurobaex.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Sample data written for these tests, in the shape of what the sites send.
class OtherSitesTest {
    private fun board(site: String) = Board("b", "Random", true, -1, site)

    @Test
    fun dvach() {
        val file = """{"name":"17.mp4","fullname":"my cat.mp4","path":"/b/src/1/17.mp4","thumbnail":"/b/thumb/1/17s.jpg","size":3,"width":4,"height":5}"""
        val json = """{"board":{"bump_limit":500},"unique_posters":7,"error":null,"threads":[{"posts":[
            {"num":1,"parent":0,"comment":"Hi","subject":"A &amp; B","name":"Аноним","timestamp":10,"sticky":0,"closed":0,"files":[$file,$file]},
            {"num":2,"parent":1,"comment":"<a href=\"/b/res/1.html#1\" class=\"post-reply-link\">>>1 (OP)</a><br><span class=\"unkfunc\">&gt;yes</span>","timestamp":11,"files":null}]}]}"""
        val posts = Dvach.readThread(json.reader(), board("2ch.hk"))
        assertEquals("A & B", posts[0].subject)
        assertNull(posts[0].name)
        assertEquals(7, posts[0].uniqueIps)
        assertEquals(2, posts[0].images.size)
        assertEquals(PostImage("my cat", "mp4", "https://2ch.life/b/thumb/1/17s.jpg", "https://2ch.life/b/src/1/17.mp4", false, 3072, 4, 5), posts[0].image)
        assertEquals(PostLink(1), posts[1].spans[0].target)
        assertEquals(SpanKind.GREENTEXT, posts[1].spans.last().kind)
        assertEquals(mapOf(1L to listOf(2L)), repliesByPost(posts))
        assertThrows(PageGone::class.java) { Dvach.readThread("""{"error":{"code":-3,"message":"x"}}""".reader(), board("2ch.hk")) }
    }

    @Test
    fun lynxchan() {
        val site = Sites.byName("Endchan")
        val file = """{"originalName":"01.jpg","path":"/.media/c4-imagejpeg.jpg","thumb":"/.media/t_c4-imagejpeg","mime":"image/jpeg","size":9,"width":4,"height":5}"""
        val op = """"threadId":10,"subject":"S","name":"Anonymous","markdown":"One<br>two","creation":"2026-12-06T16:52:00.000Z","pinned":true,"files":[$file]"""
        val catalog = site.readCatalog("""{"pageCount":3,"threads":[{$op,"omittedPosts":61,"omittedFiles":28,"posts":[{"postId":11,"files":[]}]}]}""".reader(), board("Endchan"))
        assertEquals(3, catalog.pages)
        assertEquals(62, catalog.threads[0].replies)
        assertTrue(catalog.threads[0].sticky)
        val posts = site.readThread(
            """{$op,"posts":[{"postId":11,"markdown":"<a class=\"quoteLink\" href=\"/b/res/10.html#10\">&gt&gt10</a> <span class=\"greenText\">&gt;a</span>"}]}""".reader(),
            board("Endchan"),
        )
        assertEquals(1796575920L, posts[0].unixSeconds)
        assertEquals("https://endchan.net/.media/c4-imagejpeg.jpg", posts[0].image?.imageUrl)
        assertEquals("01", posts[0].image?.fileName)
        assertEquals(Span(">>10", SpanKind.QUOTE, PostLink(10)), posts[1].spans[0])
    }

    @Test
    fun vichanWithItsVariants() {
        val plain = """{"no":1,"tim":"15","ext":".gif","filename":"a","resto":0,"extra_files":[{"tim":"16","ext":".webm"},[]]}"""
        fun addresses(name: String, post: String = plain) = Sites.byName(name)
            .readThread("""{"posts":[$post]}""".reader(), board(name))[0].images.map { it.thumbnailUrl to it.imageUrl }
        assertEquals("https://diochan.com/b/thumb/15.png" to "https://diochan.com/b/src/15.gif", addresses("Diochan")[0])
        assertEquals("https://370ch.lt/b/thumb/16.gif" to "https://370ch.lt/b/src/16.webm", addresses("370chan")[1])
        assertEquals("https://nerv.8kun.top/file_store/thumb/16.jpg" to "https://nerv.8kun.top/file_store/16.webm", addresses("8kun")[1])
        val modern = """{"no":1,"files":[{"tim":"15","ext":".png","file_path":"/b/src/15.png","thumb_path":"/b/thumb/15.webp","spoiler":false}]}"""
        assertEquals("https://leftypol.org/b/thumb/15.webp" to "https://leftypol.org/b/src/15.png", addresses("Leftypol", modern)[0])
    }

    @Test
    fun boardLists() {
        fun codes(json: String) = readBoardList(com.google.gson.JsonParser.parseString(json), "x").boards.map { it.code to it.title }
        assertEquals(listOf("a" to "A"), codes("""{"boards":[{"code":"a","name":"A","sfw":true}]}"""))
        assertEquals(listOf("a" to "A"), codes("""[{"uri":"a","title":"A"}]"""))
        assertEquals(listOf("a" to "A"), codes("""{"status":"ok","data":{"pageCount":2,"boards":[{"boardUri":"a","boardName":"A"}]}}"""))
        val page = """<div class="boardlist"><a href="/">home</a><a href="/b/index.html" title="Random">b</a><a href="/%CE%BB/">λ</a><a href="https://other.org/x/">x</a></div>"""
        assertEquals(listOf("b" to "Random", "λ" to "λ"), boardsOnPage(page, "some.org"))
    }

    @Test
    fun paragraphsAndStyles() {
        val spans = commentSpans("""<p class="body-line ltr">One</p><p class="body-line empty"></p><p class="body-line ltr quote">&gt;two</p>""")
        assertEquals("One\n\n>two", spans.joinToString("") { it.text })
        assertEquals(SpanKind.GREENTEXT, spans.last().kind)
        assertEquals(
            listOf(Span("a", SpanKind.PLAIN, bold = true), Span("b", SpanKind.PLAIN, crossed = true), Span("c", SpanKind.SPOILER)),
            commentSpans("""<strong>a</strong><del>b</del><span class="spoiler">c</span>"""),
        )
    }

    @Test
    fun linksOpenHereOnlyForActiveSites() {
        val link = "https://2ch.su/b/res/5.html#6"
        assertEquals(WebLink(link), linkTarget(link))
        Dvach.active = true
        assertEquals(ThreadLink("b", 5, 6, "2ch.hk"), linkTarget(link))
        assertEquals(ThreadLink("b", 5, null, "2ch.hk"), parseIdentifier("2ch.life/b/res/5.html", null))
        assertEquals(BoardLink("λ"), linkTarget("/%CE%BB/"))
        Dvach.active = false
        assertEquals("Endchan /b/", boardLabel(boardKey("Endchan", "b")))
        assertEquals("g" to "4chan", codeOf("g") to siteOf("g"))
    }

    @Test
    fun postersOfOtherSites() {
        fun dvach(fields: String) = Dvach.readThread("""{"threads":[{"posts":[{"num":1,$fields}]}]}""".reader(), board("2ch.hk"))[0]
        val named = dvach(""""email":"mailto:sage","name":"Аноним ID: <span style=\"color:rgb(1,2,3);\">Some Cat</span>","icon":"<img src=\"/flags/JO.png\" title=\"Jordan\">"""")
        assertNull(named.name)
        assertEquals(Poster(null, "Some Cat", 0x010203, null, true, listOf(PostIcon("https://2ch.life/flags/JO.png", "Jordan"))), named.poster)
        assertEquals("adm", dvach(""""trip":"!!%adm%!!"""").poster.capcode)
        assertEquals("!x", dvach(""""trip":"!x","name":"Someone"""").poster.trip)
        val vichan = Sites.byName("Leftypol").readThread("""{"posts":[{"no":1,"country":"weed","country_name":"Weed","id":"a1"}]}""".reader(), board("Leftypol"))[0]
        assertEquals(Poster(id = "a1", icons = listOf(PostIcon("https://leftypol.org/static/flags/weed.png", "Weed"))), vichan.poster)
        val lynx = Sites.byName("Endchan").readThread(
            """{"threadId":1,"id":"b2","signedRole":"Root","flag":"/.static/flags/jo.png","flagCode":"-jo","flagName":"Jordan","posts":[]}""".reader(), board("Endchan"),
        )[0]
        assertEquals(Poster(id = "b2", capcode = "Root", icons = listOf(PostIcon("https://endchan.net/.static/flags/jo.png", "Jordan"))), lynx.poster)
    }
}
