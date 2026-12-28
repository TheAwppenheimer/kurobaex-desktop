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
}
