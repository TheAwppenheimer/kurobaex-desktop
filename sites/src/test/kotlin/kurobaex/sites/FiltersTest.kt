package kurobaex.sites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FiltersTest {
    private fun post(text: String, subject: String? = null, poster: Poster = Poster(), image: PostImage? = null, sticky: Boolean = false) =
        Post(5, subject, "Name", text, 0, 0, 0, sticky, false, image, poster = poster, board = "g", thread = 5)

    private fun verdict(filter: PostFilter, post: Post, first: Boolean = false, mine: Boolean = false, board: String = "g") =
        FilterSet(listOf(filter)).judge(board, post, first, mine)

    @Test
    fun partsAndConditions() {
        val cats = PostFilter("cat*")
        assertEquals(PostHide(true, false), verdict(cats, post("my category")).hide)
        assertNull(verdict(cats, post("dogs")).hide)
        assertNull(verdict(cats, post("cats", sticky = true)).hide)
        assertNull(verdict(cats, post("cats", poster = Poster(capcode = "mod"))).hide)
        assertNull(verdict(cats.copy(enabled = false), post("cats")).hide)
        assertNull(verdict(cats.copy(boards = setOf("v")), post("cats")).hide)
        assertNull(verdict(cats.copy(onlyFirst = true), post("cats")).hide)
        assertNotNull(verdict(cats.copy(onlyMine = true), post("cats"), mine = true).hide)
        assertNull(verdict(cats.copy(parts = setOf(FilterPart.NAME)), post("cats")).hide)
        assertNotNull(verdict(cats.copy(emptyComments = true), post(" ")).hide)
        val flag = post("x", poster = Poster(icons = listOf(PostIcon("https://s/image/country/jo.gif", "Jordan"))))
        assertNotNull(verdict(PostFilter("/^JO$/", setOf(FilterPart.COUNTRY)), flag).hide)
        val picture = PostImage("cat", "png", "", "", false, 1, md5 = "0123456789abcdef0123456789abcdef")
        assertNotNull(verdict(PostFilter("0123456789abcdef0123456789abcdef", setOf(FilterPart.IMAGE)), post("x", image = picture)).hide)
        assertNotNull(verdict(PostFilter("\"cat.png\"", setOf(FilterPart.FILENAME)), post("x", image = picture)).hide)
    }

    @Test
    fun removingWinsOverHidingAndColoursStay() {
        val all = listOf(
            PostFilter("a", action = FilterAction.HIDE), PostFilter("a", action = FilterAction.HIGHLIGHT, color = 1),
            PostFilter("a", action = FilterAction.HIGHLIGHT, color = 2), PostFilter("a", action = FilterAction.REMOVE, withReplies = true),
            PostFilter("/(/"),
        )
        assertEquals(Verdict(PostHide(false, true), 1), FilterSet(all).judge("g", post("a"), false, false))
    }

    @Test
    fun watchFilters() {
        val watch = PostFilter("linux", action = FilterAction.WATCH, boards = setOf("g"))
        val set = FilterSet(listOf(watch, PostFilter("arch", action = FilterAction.AVOID_WATCH, boards = setOf("g"))))
        assertEquals(setOf("g"), set.watched)
        assertEquals(watch, set.watches("g", post("", "Linux")))
        assertNull(set.watches("g", post("arch", "Linux")))
        assertNull(set.watches("v", post("", "Linux")))
        assertNotNull(watch.copy(boards = emptySet()).problem())
        assertNotNull(PostFilter("").problem())
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", hexHash("1B2M2Y8AsgTpgAmY7PhCfg=="))
    }
}
