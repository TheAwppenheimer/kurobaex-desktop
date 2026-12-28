package kurobaex.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ThemeFileTest {
    @Test
    fun themesSurviveTheirFile() {
        for (theme in listOf(Themes.Kuroneko, Themes.Shironeko)) assertEquals(theme, readTheme(writeTheme(theme)))
        val changed = Themes.Kuroneko.copy(name = "Mine").withColor("back_color", 0xFF102030)
        assertEquals(changed, readTheme(writeTheme(changed)))
        assertEquals(0xFF102030, changed.color("back_color"))
    }

    @Test
    fun brokenFiles() {
        assertEquals(null, readTheme(emptyMap()))
        assertEquals(null, readTheme(mapOf("name" to "x", "is_light_theme" to true)))
        val half = readTheme(mapOf("name" to "x", "is_light_theme" to true, "back_color" to "#000000", "accent_color" to "red"))!!
        assertEquals(0xFF000000, half.back)
        assertEquals(Themes.Shironeko.accent, half.accent)
    }
}
