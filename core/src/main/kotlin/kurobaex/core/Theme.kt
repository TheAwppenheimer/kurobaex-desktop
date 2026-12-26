// Color values ported from KurobaEx (core-themes: Kuroneko.kt, Shironeko.kt).
// https://github.com/K1rakishou/Kuroba-Experimental - GPLv3
package kurobaex.core

/** Colors are stored as ARGB, the same layout Android uses. */
data class KurobaTheme(
    val name: String,
    val isLight: Boolean,
    val accent: Long,
    val primary: Long,
    val back: Long,
    val backSecondary: Long,
    val error: Long,
    val textPrimary: Long,
    val textSecondary: Long,
    val textHint: Long,
    val divider: Long,
    val postSubject: Long,
    val postName: Long,
    val postGreentext: Long,
    val postQuote: Long,
    val postLink: Long,
    val postHighlight: Long,
    val postUnseen: Long,
    val counterNotWatching: Long,
    val counterReplies: Long,
    val counterNormal: Long,
)

/** Parses "#rrggbb" (fully opaque) or "#aarrggbb". */
fun parseColor(hex: String): Long {
    require(hex.startsWith("#") && (hex.length == 7 || hex.length == 9)) { "Bad color: $hex" }
    val value = hex.substring(1).toLong(16)
    return if (hex.length == 7) value or 0xFF000000L else value
}

object Themes {
    val Kuroneko = KurobaTheme(
        name = "Kuroneko", isLight = false,
        accent = parseColor("#e0224e"), primary = parseColor("#090909"),
        back = parseColor("#212121"), backSecondary = parseColor("#171717"),
        error = parseColor("#ff4444"), textPrimary = parseColor("#aeaed6"),
        textSecondary = parseColor("#8c8ca1"), textHint = parseColor("#7b7b85"),
        divider = parseColor("#1effffff"),
        postSubject = parseColor("#d5a6bd"), postName = parseColor("#996878"),
        postGreentext = parseColor("#794e94"), postQuote = parseColor("#ab4d63"),
        postLink = parseColor("#ab4d7e"), postHighlight = parseColor("#60947383"),
        postUnseen = parseColor("#bf3232"),
        counterNotWatching = parseColor("#898989"), counterReplies = parseColor("#ff4444"),
        counterNormal = parseColor("#33B5E5"),
    )
    val Shironeko = KurobaTheme(
        name = "Shironeko", isLight = true,
        accent = parseColor("#b01a3e"), primary = parseColor("#c8c5e8"),
        back = parseColor("#EEF2FF"), backSecondary = parseColor("#dbd8f5"),
        error = parseColor("#ff4444"), textPrimary = parseColor("#1b1b4a"),
        textSecondary = parseColor("#42427d"), textHint = parseColor("#5b5b82"),
        divider = parseColor("#dbdbdb"),
        postSubject = parseColor("#d15665"), postName = parseColor("#5E2C51"),
        postGreentext = parseColor("#794e94"), postQuote = parseColor("#ab4d63"),
        postLink = parseColor("#ab4d7e"), postHighlight = parseColor("#60a3a6b5"),
        postUnseen = parseColor("#bf3232"),
        counterNotWatching = parseColor("#898989"), counterReplies = parseColor("#ff5744"),
        counterNormal = parseColor("#6033e5"),
    )

    fun byName(name: String?): KurobaTheme = if (name == Shironeko.name) Shironeko else Kuroneko
}
