package kurobaex.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Sample data written for these tests, following what KurobaEx's readers expect of the archives.
class ArchivesTest {
    private val desu = Sites.byName("desuarchive.org") as Archive
    private val warosu = Sites.byName("warosu.org") as Archive
    private val board = Board("g", "", true, -1, "desuarchive.org")

    @Test
    fun foolFuukaThread() {
        val media = """{"spoiler":"0","media_orig":"1700.png","media_filename_processed":"my cat.png","media_w":"4","media_h":"5","media_size":"9",
            "banned":"0","media_link":null,"remote_media_link":"https://files.org/g/1700.png","thumb_link":"//files.org/g/1700s.jpg"}"""
        val json = """{"10":{"op":{"num":"10","subnum":"0","op":"1","timestamp":5,"title_processed":"A &amp; B","name_processed":"Anonymous",
            "comment_processed":"One<br />\ntwo","deleted":"0","media":$media},"posts":{
            "11":{"num":"11","subnum":"0","op":"0","timestamp":6,"deleted":"1","media":null,"comment_processed":
            "<span class=\"greentext\"><a href=\"https://desuarchive.org/g/thread/10/#10\" class=\"backlink\">&gt;&gt;10</a></span><br />\n<a href=\"https://desuarchive.org/v/post/77/\">&gt;&gt;&gt;/v/77</a>"},
            "11_1":{"num":"11","subnum":"1","op":"0","comment_processed":"ghost"}}}}"""
        val posts = desu.readThread(json.reader(), board)
        assertEquals(listOf(10L, 11L), posts.map { it.number })
        assertEquals("One\ntwo", posts[0].text)
        assertTrue(posts[0].archived && posts[1].deleted && !posts[0].deleted)
        assertEquals(PostImage("my cat", "png", "https://files.org/g/1700s.jpg", "https://files.org/g/1700.png", false, 9, 4, 5), posts[0].image)
        assertEquals(PostLink(10), posts[1].spans[0].target)
        assertEquals(ThreadLink("v", 0, 77), posts[1].spans.last().target)
        assertThrows(PageGone::class.java) { desu.readThread("""{"error":"Thread not found."}""".reader(), board) }
        assertEquals(10L, desu.readThreadOfPost("""{"num":"11","thread_num":"10"}""".reader()))
    }

    private val box = """<div class="thread_image_box"><a href="/files/1.png" class="thread_image_link"><img src="/thumb/1s.jpg" class="thread_image"></a>
        <div class="post_file">92KiB, 640x480, <a class="post_file_filename" title="long name.png">long(...).png</a></div></div>"""

    @Test
    fun foolFuukaCatalogAndSearch() {
        val html = """<div id="main"><article id="10" class="clearfix thread doc_id_5"> $box <header><h2 class="post_title">Title</h2>
            <span class="post_author">Someone</span><time datetime="2026-01-01T00:00:10+00:00">x</time></header>
            <div class="text">Hello <br /> there</div><span class="omitted_text"><span class="omitted_posts">7</span> posts
            and <span class="omitted_images">2</span> images</span><aside class="posts"><article class="post doc_id_6" id="11">$box</article></aside></article></div>"""
        val page = desu.readCatalog(html.reader(), board)
        val thread = page.threads.single()
        assertEquals(listOf(10L, 1767225610L, 8L, 3L), listOf(thread.number, thread.unixSeconds, thread.replies.toLong(), thread.imageCount.toLong()))
        assertEquals("Title" to "Someone", thread.subject to thread.name)
        assertEquals(PostImage("long name", "png", "https://desuarchive.org/thumb/1s.jpg", "https://desuarchive.org/files/1.png", false, 94208, 640, 480), thread.image)
        assertEquals(0, desu.readCatalog("<div id='main'></div>".reader(), board).pages)

        val results = """<article class="clearfix thread"><aside class="posts"><article class="post doc_id_6" id="11" data-board="g">
            <header><a href="https://desuarchive.org/g/thread/10/#q11" data-function="quote">11</a></header><div class="text">found</div></article></aside></article>
            <div class="paginate"><ul><li><a href="https://desuarchive.org/g/search/text/x/page/3/">3</a></li></ul></div>"""
        val found = desu.readSearch(results.reader(), board, 2)
        assertEquals(listOf(11L to 10L), found.posts.map { it.number to it.thread })
        assertTrue(found.hasMore && !desu.readSearch(results.reader(), board, 3).hasMore)
        assertEquals("https://desuarchive.org/g/search/text/a%20b/page/2/", desu.searchUrl("g", "a b", "", 2))
    }

    @Test
    fun fuuka() {
        fun cell(number: Int, text: String) = """<label><span class="filetitle">S$number</span><span class="postername"><span>Anonymous</span></span>
            <span class="posttime" title="1700000000000">x</span></label><a href="/g/thread/10#p$number" onclick="x">No.</a>
            <span class="fileinfo">File: 1.5 KB, 20x30, a, b.jpg</span><a href="https://i.warosu.org/data/g/img/1.jpg"><img src="https://i.warosu.org/data/g/thumb/1s.jpg"></a>
            <blockquote><p>$text</p></blockquote>"""
        val html = """<form id="postForm"><div class="comment"><div id="p10">${cell(10, "One")}</div></div><table><tr>
            <td class="comment reply"><div></div><table><tr><td id="p11">${cell(11, "<a href='https://warosu.org/g/thread/S10#p10'>&gt;&gt;10</a>")}</td></tr></table></td></tr></table></form>"""
        val here = board.copy(site = "warosu.org")
        val posts = warosu.readThread(html.reader(), here)
        assertEquals(listOf(10L, 11L), posts.map { it.number })
        assertEquals(1700000000L, posts[0].unixSeconds)
        assertEquals(PostImage("a, b", "jpg", "https://i.warosu.org/data/g/thumb/1s.jpg", "https://i.warosu.org/data/g/img/1.jpg", false, 1536, 20, 30), posts[0].image)
        assertEquals(PostLink(10), posts[1].spans[0].target)
        val results = """<form id="postform"><div class="content"><table itemtype="x"><tbody><tr><td class="reply">${cell(11, "found")}</td></tr></tbody></table></div></form>"""
        assertEquals(listOf(11L to 10L), warosu.readSearch(results.reader(), here, 1).posts.map { it.number to it.thread })
    }

    @Test
    fun deadQuotesAndArchivesOfABoard() {
        val spans = commentSpans("""<span class="deadlink">&gt;&gt;123</span> <span class="deadlink">&gt;&gt;&gt;/v/45</span>""")
        assertEquals(listOf(DeadLink(null, 123), DeadLink("v", 45)), spans.mapNotNull { it.target })
        assertEquals(listOf("desuarchive.org", "arch.b4k.dev", "warosu.org", "archived.moe"), Sites.archivesOf(Board("g", "", true, -1)).map { it.name })
        assertEquals(listOf("arch.b4k.dev", "warosu.org", "archived.moe"), Sites.archivesOf(board).map { it.name })
        assertTrue(Sites.archivesOf(Board("g", "", true, -1, "Endchan")).isEmpty())
    }
}
