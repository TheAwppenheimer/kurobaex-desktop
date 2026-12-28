// Keeps a sound and a video together. Rules and numbers from KurobaEx's SoundPostPlayer.kt. GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 28 December 2026.
package kurobaex.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min

/** A video or a sound that is being played. Times are in seconds. */
interface Playing {
    /** 0 while it is not known. */
    val length: Double
    val position: Double
    val running: Boolean
    val ended: Boolean
    fun play()
    fun pause()
    fun seek(position: Double)
    fun loop(on: Boolean)
}

private const val SAME_LENGTH = 0.25
private const val NEAR_END = 0.05
private const val WRAP_WINDOW = 1.5
private const val SEEK_NOTICED = 1.0
private const val DRIFT = 0.2
private const val CORRECT_EVERY = 1.0

/**
 * Call [tick] about ten times per second. A video that is longer than the sound leads. A shorter one is repeated until
 * the sound is over.
 */
class SoundSync(private val video: Playing, private val sound: Playing, private val startSound: Double = 0.0) {
    private var restoring = true
    private var before: Triple<Double, Boolean, Double>? = null
    private var corrected = Double.NEGATIVE_INFINITY

    /** The sound is over and nothing is repeated. */
    private var finished = false

    /** How often the two had to be pulled together. For the build check. */
    var corrections = 0
        private set

    @Volatile private var restart = false

    /** Both from the beginning. */
    fun restart() {
        restart = true
    }

    fun tick(now: Double, repeat: Boolean) {
        val soundLength = sound.length
        if (soundLength <= 0) return
        val videoLength = video.length
        if (videoLength <= 0) {
            if (sound.running) sound.pause()
            before = null
            return
        }
        if (restart) {
            restart = false
            restoring = false
            again(now)
            video.play()
            sound.play()
            return
        }
        val position = video.position.coerceIn(0.0, videoLength)
        val running = video.running
        val videoShorter = videoLength + SAME_LENGTH < soundLength
        video.loop(if (videoShorter) !finished || repeat else repeat)

        if (restoring) {
            restoring = false
            val wanted = if (videoShorter && startSound > 0) floor(startSound / videoLength) * videoLength + position else position
            if (wanted < soundLength) sound.seek(wanted)
            corrected = now
        }

        val last = before
        before = Triple(position, running, now)
        var wrapped = false
        var sought = false
        if (last != null) {
            val expected = if (last.second) last.first + (now - last.third) else last.first
            val window = min(WRAP_WINDOW, videoLength / 3)
            wrapped = position < last.first && last.first >= videoLength - window && position <= window
            sought = !wrapped && abs(position - expected) > SEEK_NOTICED
        }
        if (videoShorter) followSound(now, repeat, soundLength, videoLength, position, running, wrapped, sought)
        else followVideo(now, soundLength, position, running, wrapped || sought)
    }

    private fun followVideo(now: Double, soundLength: Double, position: Double, running: Boolean, jumped: Boolean) {
        val inside = position < soundLength - NEAR_END
        if (!running || !inside) {
            if (sound.running) sound.pause()
            if (inside && jumped) sound.seek(position)
            return
        }
        val drifted = abs(sound.position - position) > DRIFT && now - corrected > CORRECT_EVERY
        if (jumped || drifted || sound.ended) {
            sound.seek(position)
            corrected = now
            if (drifted && !jumped) corrections++
        }
        if (!sound.running) sound.play()
    }

    private fun followSound(
        now: Double, repeat: Boolean, soundLength: Double, videoLength: Double, position: Double,
        running: Boolean, wrapped: Boolean, sought: Boolean,
    ) {
        if (finished) {
            if (running) {
                again(now)
                sound.play()
            } else if (sound.running) sound.pause()
            return
        }
        val at = sound.position
        if (sound.ended || at >= soundLength - NEAR_END) {
            if (repeat) {
                again(now)
                if (running) sound.play()
            } else {
                finished = true
                video.pause()
                sound.pause()
            }
            return
        }
        if (sought) {
            val wanted = floor(at / videoLength) * videoLength + position
            if (wanted < soundLength) sound.seek(wanted)
            corrected = now
        } else if (running && !wrapped && now - corrected > CORRECT_EVERY) {
            // The shorter way round, because the video starts over and over.
            var difference = position - at % videoLength
            if (difference > videoLength / 2) difference -= videoLength
            if (difference < -videoLength / 2) difference += videoLength
            if (abs(difference) > DRIFT) {
                video.seek(at % videoLength)
                before = null
                corrected = now
                corrections++
            }
        }
        if (running) {
            if (!sound.running) sound.play()
        } else if (sound.running) sound.pause()
    }

    private fun again(now: Double) {
        finished = false
        before = null
        corrected = now
        video.seek(0.0)
        sound.seek(0.0)
    }
}
