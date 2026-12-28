package kurobaex.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class Fake(override val length: Double) : Playing {
    override var position = 0.0
    override var running = false
    override var ended = false
    var looping = false

    override fun play() {
        if (!ended) running = true
    }

    override fun pause() {
        running = false
    }

    override fun seek(position: Double) {
        this.position = position
        ended = false
    }

    override fun loop(on: Boolean) {
        looping = on
    }

    fun pass(seconds: Double) {
        if (!running) return
        position += seconds
        if (position < length) return
        if (looping) position %= length
        else {
            position = length
            ended = true
            running = false
        }
    }
}

class SoundSyncTest {
    private var now = 0.0

    private fun run(sync: SoundSync, video: Fake, sound: Fake, seconds: Double, repeat: Boolean) {
        repeat((seconds * 10).toInt()) {
            sync.tick(now, repeat)
            video.pass(0.1)
            sound.pass(0.1)
            now += 0.1
        }
    }

    @Test
    fun aShortVideoIsRepeatedUntilTheSoundEnds() {
        val video = Fake(2.0).apply { running = true }
        val sound = Fake(7.0)
        val sync = SoundSync(video, sound)
        run(sync, video, sound, 5.0, repeat = false)
        assertTrue(video.looping && sound.running && abs(sound.position - 5.0) < 0.3)
        assertTrue(abs(video.position - sound.position % 2.0) < 0.3)
        run(sync, video, sound, 3.0, repeat = false)
        assertTrue(!video.running && !sound.running)
        // Pressing play starts both from the beginning.
        video.play()
        run(sync, video, sound, 1.0, repeat = false)
        assertTrue(sound.running && sound.position < 1.3)
        assertEquals(0, sync.corrections)
    }

    @Test
    fun aLongVideoLeadsAndTheSoundFollowsEveryJump() {
        val video = Fake(10.0).apply { running = true }
        val sound = Fake(4.0)
        val sync = SoundSync(video, sound)
        run(sync, video, sound, 6.0, repeat = true)
        assertTrue(video.running && !sound.running)
        video.seek(1.0)
        run(sync, video, sound, 1.0, repeat = true)
        assertTrue(sound.running && abs(sound.position - video.position) < 0.3)
        video.pause()
        run(sync, video, sound, 0.5, repeat = true)
        assertTrue(!sound.running)
        sound.position = 0.0
        video.play()
        run(sync, video, sound, 1.5, repeat = true)
        assertTrue(abs(sound.position - video.position) < 0.3)
        sync.restart()
        run(sync, video, sound, 0.5, repeat = true)
        assertTrue(sound.position < 0.7 && video.position < 0.7)
    }

    @Test
    fun aFinishedLoopStartsTheSoundAgain() {
        val video = Fake(3.0).apply { running = true }
        val sound = Fake(5.0)
        run(SoundSync(video, sound), video, sound, 6.0, repeat = true)
        assertTrue(sound.running && sound.position < 1.5)
    }
}
