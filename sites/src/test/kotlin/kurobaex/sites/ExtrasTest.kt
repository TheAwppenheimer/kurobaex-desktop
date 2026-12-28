package kurobaex.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExtrasTest {
    @Test
    fun linksToVideosAndMusic() {
        fun address(link: String) = linkQuestion(link)?.address
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", address("https://youtu.be/dQw4w9WgXcQ?t=5"))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", address("https://m.youtube.com/watch?a=b&v=dQw4w9WgXcQ&c=d"))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", address("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("https://soundcloud.com/a-b/sets/c", address("https://m.soundcloud.com/a-b/sets/c?x=1"))
        assertEquals("https://api.streamable.com/videos/abc1", address("https://streamable.com/abc1"))
        assertNull(address("https://example.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun titlesAndLengths() {
        assertEquals("[YouTube] A & B [3:05]", readLinkInfo(LinkService.YOUTUBE, """<meta property="og:title" content="A &amp; B"> "lengthSeconds":"185"""")?.text)
        assertEquals("[SoundCloud] Song [1:02:03]", readLinkInfo(LinkService.SOUNDCLOUD, """<meta property="og:title" content="Song"><meta itemprop="duration" content="PT01H02M03S" />""")?.text)
        assertEquals("[Streamable] Clip [0:09]", readLinkInfo(LinkService.STREAMABLE, """{"title":"Clip","files":{"mp4":{"duration":9.6}}}""")?.text)
        assertNull(readLinkInfo(LinkService.STREAMABLE, "<html>"))
        assertNull(readLinkInfo(LinkService.YOUTUBE, """<meta property="og:title" content="">"""))
    }

    @Test
    fun pictureSources() {
        val hash = "0123456789abcdef0123456789abcdef"
        val source = PictureSource(address = "https://p.example/find?md5={key}&a=1", fullKey = "file_url", previewKey = "small", widthKey = "w", tagsKey = "tags", bannedTags = "bad worse")
        val image = PostImage(hash, "png", "", "", false, 1)
        assertEquals(hash, source.hashOf(image))
        assertNull(source.hashOf(image.copy(md5 = hash)))
        assertNull(source.hashOf(image.copy(fileName = "cat")))
        assertEquals("https://p.example/find?md5=$hash&a=1", source.addressFor(hash))
        val answer = """{"posts":[{"id":5,"file":{"file_url":"//p.example/a.jpg"},"small":"https://p.example/s.jpg","w":"800","tags":"cat good"}]}"""
        val found = source.readAnswer(answer, hash)!!
        assertEquals(listOf("https://p.example/a.jpg", "https://p.example/s.jpg", "jpg", "800"), listOf(found.imageUrl, found.thumbnailUrl, found.extension, "${found.width}"))
        assertNull(source.readAnswer(answer.replace("good", "bad"), hash))
        assertNull(source.readAnswer("[]", hash))
        assertNull(source.readAnswer(answer.replace("//p.example/a.jpg", "file:///c:/a.jpg"), hash))
    }

    @Test
    fun combinedCatalogsAreMixedEvenly() {
        fun list(vararg numbers: Long) = numbers.map { Post(it, null, null, null, 0, 0, 0, false, false, null) }
        assertEquals(listOf(1L, 10L, 2L, 3L, 20L, 4L), mixCatalogs(listOf(list(1, 2, 3, 4), list(10, 20))).map { it.number })
    }

    @Test
    fun replyChains() {
        val replies = mapOf(1L to listOf(2L, 9L), 2L to listOf(3L), 3L to listOf(4L), 9L to listOf(10L))
        assertEquals(setOf(1L, 2L, 3L, 4L), replyChain(3, replies))
        assertEquals(setOf(7L), replyChain(7, replies))
    }

    @Test
    fun searchOfLivingThreads() {
        assertEquals("https://find.4chan.org/?q=a+cat&b=g&o=10", Chan4Search.searchUrl("g", "a cat", "", 2))
        val page = """<html><body><form><div class="board"><div class="thread" id="t100">
            <div class="postContainer opContainer" id="pc100"><div class="post op"><div class="file"><div class="fileText">File: <a href="//i.4cdn.org/g/5.png" title="a cat.png">a c...</a></div>
            <a class="fileThumb" href="//i.4cdn.org/g/5.png"><img src="//i.4cdn.org/g/5s.jpg"></a></div>
            <div class="postInfo desktop"><span class="subject">Cats</span><span class="nameBlock"><span class="name">Me</span></span><span class="dateTime postNum" data-utc="1700000000"><a href="//boards.4chan.org/g/thread/100">No.</a></span></div>
            <blockquote class="postMessage">First</blockquote></div></div>
            <div class="postContainer replyContainer" id="pc105"><div class="post reply"><span class="name">You</span><a href="//boards.4chan.org/g/thread/100#p105">No.</a><blockquote class="postMessage">a <b>cat</b></blockquote></div></div>
            </div></div></form><div class="mPagelist mobile"><div class="pages">[<a href="?q=x&o=0">1</a>] [<a href="?q=x&o=10">2</a>]</div></div></body></html>"""
        val found = Chan4Search.readSearch(page.reader(), Board("g", "", true, -1), 1)
        assertEquals(listOf(100L to 100L, 105L to 100L), found.posts.map { it.number to it.thread })
        assertEquals(listOf("Cats", "https://i.4cdn.org/g/5.png", "https://i.4cdn.org/g/5s.jpg", "a cat"), found.posts[0].let { listOf(it.subject, it.image!!.imageUrl, it.image!!.thumbnailUrl, it.image!!.fileName) })
        assertEquals("a cat", found.posts[1].text)
        assertEquals(true, found.hasMore)
        assertEquals(false, Chan4Search.readSearch(page.reader(), Board("g", "", true, -1), 2).hasMore)
    }
}
