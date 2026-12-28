package kurobaex.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadFileTest {
    private val picture = PostImage("a \"cat\"", "png", "https://x/t/1.png", "https://x/f/1.png", false, 2048, 640, 480)
    private val posts = listOf(
        Post(
            5, "Cats & <dogs>", "Me", "Hello<br><span class=\"quote\">&gt;green</span>", 1_700_000_000, 1, 2, true, false,
            picture, archived = true, moreImages = listOf(picture.copy(imageUrl = "https://x/f/2.png")),
            poster = Poster("!trip", "ID1", 0x102030, "mod", true, listOf(PostIcon("https://x/us.gif", "United States"))),
            board = "g", thread = 5,
        ),
        Post(
            6, null, null, "<a href=\"#p5\" class=\"quotelink\">&gt;&gt;5</a><br>&lt;script&gt;alert(1)&lt;/script&gt;",
            1_700_000_001, 0, 0, false, false, null, deleted = true, board = "g", thread = 5,
        ),
    )

    @Test
    fun aStoredThreadComesBackUnchanged() {
        val back = readThreadFile(writeThreadFile(posts).reader())
        assertEquals(posts, back)
        assertEquals(posts.map { it.spans }, back.map { it.spans })
        assertEquals(emptyList<Post>(), readThreadFile("".reader()))
    }

    @Test
    fun theWebPageLinksPostsAndFilesAndHoldsNoForeignMarkup() {
        val html = threadAsHtml(posts, { image -> image.imageUrl.substringAfterLast('/').takeIf { it == "1.png" } }, { "thumbs/1.png" })
        assertTrue(html.contains("Cats &amp; &lt;dogs&gt;"))
        assertTrue(html.contains("<a href=\"#p5\">&gt;&gt;5</a>"))
        assertTrue(html.contains("<span class=\"green\">&gt;green</span>"))
        assertTrue(html.contains("<a href=\"1.png\">a &quot;cat&quot;.png, 2 KB, 640x480</a>"))
        assertTrue(html.contains("(not saved)"))
        assertFalse(html.contains("<script"))
    }
}
