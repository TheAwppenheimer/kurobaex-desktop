// KurobaEx's theme files (core-themes: ThemeParser.kt). GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 28 December 2026.
package kurobaex.core

private class Field(val key: String, val title: String, val get: (KurobaTheme) -> Long, val set: KurobaTheme.(Long) -> KurobaTheme)

private val fields = listOf(
    Field("accent_color", "Accent", { it.accent }) { copy(accent = it) },
    Field("primary_color", "Bars", { it.primary }) { copy(primary = it) },
    Field("back_color", "Background", { it.back }) { copy(back = it) },
    Field("back_color_secondary", "Second background", { it.backSecondary }) { copy(backSecondary = it) },
    Field("error_color", "Errors", { it.error }) { copy(error = it) },
    Field("text_color_primary", "Text", { it.textPrimary }) { copy(textPrimary = it) },
    Field("text_color_secondary", "Second text", { it.textSecondary }) { copy(textSecondary = it) },
    Field("text_color_hint", "Hints", { it.textHint }) { copy(textHint = it) },
    Field("divider_color", "Lines", { it.divider }) { copy(divider = it) },
    Field("post_subject_color", "Post subject", { it.postSubject }) { copy(postSubject = it) },
    Field("post_name_color", "Post name", { it.postName }) { copy(postName = it) },
    Field("post_inline_quote_color", "Greentext", { it.postGreentext }) { copy(postGreentext = it) },
    Field("post_quote_color", "Quotes", { it.postQuote }) { copy(postQuote = it) },
    Field("post_link_color", "Links", { it.postLink }) { copy(postLink = it) },
    Field("post_highlighted_color", "Highlighted post", { it.postHighlight }) { copy(postHighlight = it) },
    Field("post_unseen_label_color", "Unseen posts", { it.postUnseen }) { copy(postUnseen = it) },
    Field("bookmark_counter_not_watching_color", "Counter, not watched", { it.counterNotWatching }) { copy(counterNotWatching = it) },
    Field("bookmark_counter_has_replies_color", "Counter, replies to you", { it.counterReplies }) { copy(counterReplies = it) },
    Field("bookmark_counter_normal_color", "Counter", { it.counterNormal }) { copy(counterNormal = it) },
)

/** The colours by their key in theme files, with a readable title. */
val themeColors: List<Pair<String, String>> = fields.map { it.key to it.title }

fun KurobaTheme.color(key: String): Long = fields.first { it.key == key }.get(this)
fun KurobaTheme.withColor(key: String, color: Long): KurobaTheme = fields.first { it.key == key }.set(this, color)

fun colorText(color: Long): String = "#%08x".format(color)

/** Written so that KurobaEx can read it too. It also wants a few colours that this app does not use on their own. */
fun writeTheme(theme: KurobaTheme): Map<String, Any> = buildMap {
    put("name", theme.name)
    put("is_light_theme", theme.isLight)
    put("light_status_bar", theme.isLight)
    put("light_nav_bar", theme.isLight)
    for (field in fields) put(field.key, colorText(field.get(theme)))
    put("post_saved_reply_color", colorText(theme.postHighlight))
    put("post_details_color", colorText(theme.textHint))
    put("post_highlight_quote_color", colorText(theme.accent))
    put("post_spoiler_color", "#ff000000")
    put("post_spoiler_reveal_text_color", "#ffffffff")
}

/** Colours that are missing or unreadable are taken from the built-in theme. Null when it is not a theme at all. */
fun readTheme(values: Map<String, Any?>): KurobaTheme? {
    val name = (values["name"] as? String)?.trim()?.take(60)?.ifEmpty { null } ?: return null
    val light = values["is_light_theme"] as? Boolean ?: return null
    if (fields.none { it.key in values }) return null
    return fields.fold((if (light) Themes.Shironeko else Themes.Kuroneko).copy(name = name)) { theme, field ->
        val color = (values[field.key] as? String)?.let { runCatching { parseColor(it) }.getOrNull() }
        if (color == null) theme else field.set(theme, color)
    }
}
