// Pattern rules from KurobaEx's RegexPatternCompiler.kt and ThreadBookmarkGroupMatchPattern.kt (GPLv3).
package kurobaex.core

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

private val regexForm = Regex("^/(.*)/(\\w+)?$")

/**
 * Three ways to write a pattern: `/regex/i`, `"exact sentence"`, or plain words, any of which may match and
 * in which * stands for any letters. Throws IllegalArgumentException with a readable reason when it is wrong.
 */
fun compilePattern(text: String): Pattern {
    regexForm.matchEntire(text)?.let { match ->
        var flags = 0
        for (letter in match.groupValues[2].lowercase()) {
            flags = flags or when (letter) {
                'i' -> Pattern.CASE_INSENSITIVE
                'm' -> Pattern.MULTILINE
                else -> throw IllegalArgumentException("Unknown letter after the last slash: $letter")
            }
        }
        try {
            return Pattern.compile(match.groupValues[1], flags)
        } catch (error: PatternSyntaxException) {
            throw IllegalArgumentException(error.description)
        }
    }
    if (text.length >= 2 && text.first() == '"' && text.last() == '"') {
        require(text.length > 2) { "The pattern is empty" }
        return Pattern.compile(Pattern.quote(text.substring(1, text.length - 1)), Pattern.CASE_INSENSITIVE)
    }
    val words = text.split(' ').filter { it.isNotBlank() }
    require(words.isNotEmpty()) { "The pattern is empty" }
    val joined = words.joinToString("|") { word ->
        "(\\b" + word.split('*').joinToString("\\S*") { if (it.isEmpty()) "" else Pattern.quote(it) } + "\\b)"
    }
    return Pattern.compile(joined, Pattern.CASE_INSENSITIVE)
}

enum class MatcherPart(val title: String) {
    SITE("Site name"), BOARD("Board code"), SUBJECT("Post subject"), COMMENT("Post comment")
}

/** One rule of a bookmark group. [orNext] says how it is joined with the rule after it: OR, otherwise AND. */
data class GroupMatcher(val part: MatcherPart, val pattern: String, val orNext: Boolean = false)

const val MAX_MATCHERS = 8

fun matchesGroup(rules: List<GroupMatcher>, site: String, board: String, subject: String, comment: String): Boolean {
    val rule = rules.firstOrNull() ?: return false
    val text = when (rule.part) {
        MatcherPart.SITE -> site
        MatcherPart.BOARD -> board
        MatcherPart.SUBJECT -> subject
        MatcherPart.COMMENT -> comment
    }
    val matches = runCatching { compilePattern(rule.pattern).matcher(text).find() }.getOrDefault(false)
    if (rules.size == 1) return matches
    fun rest() = matchesGroup(rules.drop(1), site, board, subject, comment)
    return if (rule.orNext) matches || rest() else matches && rest()
}
