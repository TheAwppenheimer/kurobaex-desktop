package kurobaex.core

import kotlin.test.Test
import kotlin.test.assertEquals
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
        assertEquals(proxy, ProxyConfig.deserialize(proxy.serialize()))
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
}
