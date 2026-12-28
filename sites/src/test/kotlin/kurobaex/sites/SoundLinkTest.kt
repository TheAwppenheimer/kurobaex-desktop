package kurobaex.sites

import org.junit.Assert.assertEquals
import org.junit.Test

class SoundLinkTest {
    @Test
    fun soundsAreFoundInFileNames() {
        assertEquals("https://files.catbox.moe/a1.mp3", soundLink("cat [sound=files.catbox.moe%2Fa1.mp3]"))
        assertEquals("https://files.catbox.moe/a1.mp3", soundLink("[sound=https%3A%2F%2Fwww.files.catbox.moe%2Fa1.mp3]x"))
        assertEquals("https://files.catbox.moe/a1.ogg", soundLink("[sound=files.catbox.moe_2Fa1.ogg]"))
        assertEquals("https://a.example/b%20c.webm?d=1", soundLink("[sound=http%3A%2F%2Fa.example%2Fb%20c.webm%3Fd=1]"))
        for (wrong in listOf(
            "cat", "[sound=]", "[sound=files.catbox.moe%2Fa1.exe]", "[sound=files.catbox.moe]", "[sound=localhost%2Fa.mp3]",
            "[sound=192.168.1.1%2Fa.mp3]", "[sound=file%3A%2F%2F%2Fc%2Fa.mp3]", "[sound=me@a.example%2Fa.mp3]", "[sound=a.example%2]",
            "[sound=router.local%2Fa.mp3]", "[sound=a.example%3A80%2Fa.mp3]",
        )) assertEquals(wrong, null, soundLink(wrong))
    }
}
