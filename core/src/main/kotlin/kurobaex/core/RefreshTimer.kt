// Timing from KurobaEx's ChanThreadTicker.kt (GPLv3).
package kurobaex.core

private val WAITS = intArrayOf(20, 30, 45, 60, 90, 120, 180, 240, 300)
private const val LONGEST = 600

/**
 * Seconds until a thread is checked again. [quietChecks] counts the checks in a row that found nothing
 * new. Very large threads are checked less often.
 */
fun refreshWait(quietChecks: Int, postCount: Int): Int {
    val wait = WAITS[quietChecks.coerceIn(WAITS.indices)]
    val factor = postCount / 1000f / 2.5f
    return if (factor <= 1) wait else (wait * factor).toInt().coerceAtMost(LONGEST)
}
