package kurobaex.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Sample data written for these tests, in the shape of 4chan's public JSON.
class Chan4Test {
    private val board = Board("g", "Technology", true, -1)

    @Test
    fun readsBoards() {
        val json = """{"boards":[{"board":"g","title":"Technology","ws_board":1,"cooldowns":{"threads":600}}],"troll_flags":{}}"""
        assertEquals(listOf(board), Chan4.readBoards(json.reader()).boards)
    }

    @Test
    fun readsCatalogAcrossPages() {
        val json = """[
            {"page":1,"threads":[{"no":1,"sub":"A &amp; B","time":10,"replies":3,"tim":1700000000000,"ext":".png","filename":"cat","extra":[1]}]},
            {"page":2,"threads":[{"no":2,"time":11}]}]"""
        val threads = Chan4.readCatalog(json.reader(), board).threads
        assertEquals(listOf(1L, 2L), threads.map { it.number })
        assertEquals("A & B", threads[0].subject)
        assertEquals("https://i.4cdn.org/g/1700000000000s.jpg", threads[0].image?.thumbnailUrl)
        assertEquals("https://i.4cdn.org/g/1700000000000.png", threads[0].image?.imageUrl)
        assertNull(threads[1].image)
    }

    @Test
    fun deletedFilesAreNotShownAndSpoilersAreHidden() {
        val json = """{"posts":[
            {"no":1,"tim":5,"ext":".jpg","filedeleted":1},
            {"no":2,"tim":6,"ext":".jpg","spoiler":1}]}"""
        val posts = Chan4.readThread(json.reader(), board)
        assertNull(posts[0].image)
        assertEquals("https://s.4cdn.org/image/spoiler.png", posts[1].image?.thumbnailUrl)
    }

    @Test
    fun splitsCommentIntoColouredPieces() {
        val spans = commentSpans("""<a href="#p1" class="quotelink">&gt;&gt;1</a><br><span class="quote">&gt;yes</span> <s>secret</s>""")
        assertEquals(
            listOf(
                Span(">>1", SpanKind.QUOTE, PostLink(1)), Span("\n", SpanKind.PLAIN), Span(">yes", SpanKind.GREENTEXT),
                Span(" ", SpanKind.PLAIN), Span("secret", SpanKind.SPOILER),
            ),
            spans,
        )
    }

    @Test
    fun understandsLinkAddresses() {
        assertEquals(PostLink(12), linkTarget("#p12"))
        assertEquals(ThreadLink("g", 5, 7), linkTarget("/g/thread/5#p7"))
        assertEquals(ThreadLink("g", 5, null, "4chan"), linkTarget("https://boards.4chan.org/g/thread/5/some-title"))
        assertEquals(BoardLink("wsg", "4chan"), linkTarget("//boards.4chan.org/wsg/"))
        assertEquals(BoardLink("g", "4chan"), linkTarget("//boards.4chan.org/g/catalog#s=linux"))
        assertEquals(WebLink("https://example.com/a"), linkTarget("//example.com/a"))
        assertNull(linkTarget("javascript:alert(1)"))
    }

    @Test
    fun findsWebAddressesSplitByLineBreakHints() {
        val spans = commentSpans("See (https://example.com/long<wbr>name), ok")
        assertEquals(
            listOf(
                Span("See (", SpanKind.PLAIN),
                Span("https://example.com/longname", SpanKind.LINK, WebLink("https://example.com/longname")),
                Span("), ok", SpanKind.PLAIN),
            ),
            spans,
        )
    }

    @Test
    fun collectsReplies() {
        fun post(number: Long, html: String?) =
            Post(number, null, null, html, 0, 0, 0, false, false, null)
        val quote = """<a href="#p1" class="quotelink">&gt;&gt;1</a>"""
        val posts = listOf(post(1, null), post(2, quote + quote), post(3, quote))
        assertEquals(mapOf(1L to listOf(2L, 3L)), repliesByPost(posts))
    }

    @Test
    fun understandsIdentifiers() {
        assertEquals(BoardLink("g"), parseIdentifier(" /g/ ", null))
        assertEquals(BoardLink("wsg"), parseIdentifier("wsg", null))
        assertEquals(ThreadLink("g", 123, null), parseIdentifier(">>123", "g"))
        assertEquals(ThreadLink("v", 123, null), parseIdentifier("/v/123", "g"))
        assertEquals(ThreadLink("v", 5, 6, "4chan"), parseIdentifier("https://boards.4chan.org/v/thread/5#p6", null))
        assertNull(parseIdentifier("123", null))
        assertNull(parseIdentifier("not a board", "g"))
    }

    @Test
    fun sortsWithPinnedThreadsFirst() {
        fun thread(number: Long, replies: Int, time: Long, pinned: Boolean = false) =
            Post(number, null, null, null, time, replies, 0, pinned, false, null)
        val threads = listOf(thread(1, 5, 10), thread(2, 9, 90), thread(3, 0, 1, pinned = true))
        fun order(by: CatalogOrder) = sortCatalog(threads, by, 100).map { it.number }
        assertEquals(listOf(3L, 1L, 2L), order(CatalogOrder.BUMP))
        assertEquals(listOf(3L, 2L, 1L), order(CatalogOrder.REPLY))
        assertEquals(listOf(3L, 1L, 2L), order(CatalogOrder.OLDEST))
        assertEquals(listOf(3L, 2L, 1L), order(CatalogOrder.ACTIVITY))
    }

    @Test
    fun removedPostsStayMarkedAsDeleted() {
        fun post(number: Long) = Post(number, null, null, null, 0, 0, 0, false, false, null)
        val merged = mergePosts(listOf(post(1), post(2), post(3)), listOf(post(1), post(3), post(4)))
        assertEquals(listOf(1L, 2L, 3L, 4L), merged.map { it.number })
        assertEquals(listOf(2L), merged.filter { it.deleted }.map { it.number })
        assertEquals(merged, mergePosts(merged, listOf(post(1), post(3), post(4))))
    }

    @Test
    fun readsPages() {
        val json = """[{"page":1,"threads":[{"no":5,"replies":2},{"no":6}]},{"page":2,"threads":[{"no":7}]}]"""
        assertEquals(listOf(listOf(5L, 6L), listOf(7L)), Chan4.readPages(json.reader()))
    }

    @Test
    fun readsTheArchivePage() {
        val html = """<table id="arc-list"><thead><tr><td>No.</td><td>Excerpt</td></tr></thead><tbody>
            <tr><td>123</td><td class="teaser-col"><b>Title</b>: some &amp; text</td><td>[<a href="#">View</a>]</td></tr>
            <tr><td>45</td><td>Other</td><td></td></tr></tbody></table>"""
        assertEquals(listOf(ArchivedThread(123, "Title: some & text"), ArchivedThread(45, "Other")), Chan4.readArchive(html.reader()))
        assertEquals(emptyList<ArchivedThread>(), Chan4.readArchive("<p>Nothing".reader()))
    }

    @Test
    fun hidingFollowsReplyChains() {
        val replies = mapOf(1L to listOf(2L, 5L), 2L to listOf(3L), 3L to listOf(4L, 1L))
        val chain = PostHide(onlyHide = true, withReplies = true)
        assertEquals(mapOf(2L to true, 3L to true, 4L to true), hiddenPosts(1, replies, mapOf(2L to chain)))
        assertEquals(mapOf(2L to false), hiddenPosts(1, replies, mapOf(2L to PostHide(onlyHide = false, withReplies = false))))
        // A restored post also ends the chain behind it.
        assertEquals(mapOf(2L to true), hiddenPosts(1, replies, mapOf(2L to chain, 3L to chain.copy(restored = true))))
        assertEquals(emptyMap<Long, Boolean>(), hiddenPosts(1, replies, mapOf(1L to chain)))
    }

    @Test
    fun readsWhatIsKnownAboutThePoster() {
        val json = """{"posts":[{"no":1,"trip":"!abc","id":"XyZ","capcode":"mod","country":"JO","country_name":"Jordan","since4pass":2020},
            {"no":2,"board_flag":"TW","flag_name":"Twilight"},{"no":3}]}"""
        val posts = Chan4.readThread(json.reader(), board).map { it.poster }
        val flag = PostIcon("https://s.4cdn.org/image/country/jo.gif", "Jordan")
        val leaf = PostIcon("https://s.4cdn.org/image/minileaf.gif", "Pass user since 2020")
        assertEquals(Poster("!abc", "XyZ", null, "mod", false, listOf(flag, leaf)), posts[0])
        assertEquals(listOf(PostIcon("https://s.4cdn.org/image/flags/g/tw.gif", "Twilight")), posts[1].icons)
        assertEquals(Poster(), posts[2])
    }
}
