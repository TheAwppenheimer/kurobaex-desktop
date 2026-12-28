package kurobaex.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CoreTest {
    @Test
    fun opaqueAndTranslucentColors() {
        assertEquals(0xFFE0224EL, parseColor("#e0224e"))
        assertEquals(0x1EFFFFFFL, parseColor("#1effffff"))
    }

    @Test
    fun unknownThemeFallsBackToDark() {
        assertEquals(Themes.Kuroneko, Themes.byName("nope"))
        assertEquals(Themes.Shironeko, Themes.byName("Shironeko"))
    }

    @Test
    fun proxyRoundTrip() {
        val proxy = ProxyConfig.create(ProxyType.SOCKS, " 127.0.0.1 ", "9050")!!
        assertEquals(proxy, ProxyConfig.deserialize("SOCKS 127.0.0.1 9050"))
        assertEquals(true, proxy.serves(null))
        assertEquals(false, proxy.copy(sites = setOf("4chan")).serves("8kun"))
        assertEquals(false, proxy.copy(enabled = false).serves("4chan"))
    }

    @Test
    fun badProxiesAreRejected() {
        assertNull(ProxyConfig.create(ProxyType.HTTP, "", "80"))
        assertNull(ProxyConfig.create(ProxyType.HTTP, "host", "70000"))
        assertNull(ProxyConfig.create(ProxyType.HTTP, "http://host", "80"))
        assertNull(ProxyConfig.deserialize("garbage"))
    }

    @Test
    fun fileNamesAreMadeSafe() {
        assertEquals("cat.png", safeFileName("cat", "png"))
        assertEquals(".._.._evil.exe", safeFileName("../../evil", "e/x.e"))
        assertEquals("_CON.jpg", safeFileName("CON", "jpg"))
        assertEquals("_.webm", safeFileName(" .. ", "webm"))
    }

    @Test
    fun quietAndLargeThreadsAreCheckedLessOften() {
        assertEquals(20, refreshWait(0, 100))
        assertEquals(300, refreshWait(50, 100))
        assertEquals(40, refreshWait(0, 5000))
        assertEquals(600, refreshWait(50, 9000))
    }

    @Test
    fun patternsInAllThreeForms() {
        fun found(pattern: String, text: String) = compilePattern(pattern).matcher(text).find()
        assertEquals(true, found("/linux \\d+/i", "Linux 6"))
        assertEquals(false, found("/linux/", "Linux"))
        assertEquals(true, found("\"c++ (new)\"", "About C++ (new)"))
        assertEquals(true, found("cat dog", "my dog"))
        assertEquals(false, found("cat", "category"))
        assertEquals(true, found("cat*", "category"))
        assertFailsWith<IllegalArgumentException> { compilePattern("/(/") }
        assertFailsWith<IllegalArgumentException> { compilePattern("/a/x") }
        assertFailsWith<IllegalArgumentException> { compilePattern("  ") }
    }

    @Test
    fun groupRulesAreJoinedWithAndOr() {
        val board = GroupMatcher(MatcherPart.BOARD, "g")
        val subject = GroupMatcher(MatcherPart.SUBJECT, "linux")
        fun fits(rules: List<GroupMatcher>, board: String, subject: String) = matchesGroup(rules, "4chan", board, subject, "")
        assertEquals(true, fits(listOf(board, subject), "g", "Linux"))
        assertEquals(false, fits(listOf(board, subject), "v", "Linux"))
        assertEquals(true, fits(listOf(board.copy(orNext = true), subject), "v", "Linux"))
        assertEquals(false, fits(emptyList(), "g", "Linux"))
    }

    @Test
    fun downloadFoldersAndNames() {
        val plain = SaveOptions(root = "root")
        assertEquals(File("root"), plain.folder("4chan", "g", 5, "Cats"))
        val all = plain.copy(site = true, board = true, thread = true, subject = true, folders = "a\\b")
        assertEquals(File("root/4chan/g/5-Cats_ dogs/a/b"), all.folder("4chan", "g", 5, "Cats: dogs"))
        assertEquals(File("root/4chan/g/5/a/b"), all.folder("4chan", "g", 5, " "))
        assertEquals(File("root/Cats"), plain.copy(subject = true).folder("4chan", "g", 5, "Cats"))
        assertEquals(null, plain.copy(folders = "..\\secret").folder("4chan", "g", 5, ""))
        assertEquals(null, plain.copy(folders = "what?").folder("4chan", "g", 5, ""))
        // A subject written by a stranger must not lead out of the folder.
        assertEquals(File("root/_"), plain.copy(subject = true).folder("4chan", "g", 5, ".."))
        assertEquals("a cat.png", plain.fileName("a cat", "https://x/g/123.png?a=1", "png"))
        assertEquals("123.png", plain.copy(originalNames = false).fileName("a cat", "https://x/g/123.png?a=1", "png"))
        assertEquals("123.png", plain.fileName("", "https://x/g/123.png", "png"))
        val there = setOf(File("root/a.png"), File("root/a_(1).png"))
        assertEquals(File("root/a_(2).png"), freeFile(File("root"), "a.png") { it in there })
    }

    @Test
    fun versions() {
        assertEquals(true, isNewerVersion("v0.14.0", "0.13.9"))
        assertEquals(true, isNewerVersion("1.2.10", "1.2.9"))
        assertEquals(false, isNewerVersion("1.2", "1.2.0"))
        assertEquals(false, isNewerVersion("0.9.0", "0.10.0"))
    }
}
