package kurobaex.app

import com.google.gson.Gson
import com.sun.jna.Native
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.win32.StdCallLibrary
import java.util.Base64

@Structure.FieldOrder("size", "data")
internal class Blob : Structure() {
    @JvmField var size: Int = 0
    @JvmField var data: Pointer? = null
}

private interface Crypt32 : StdCallLibrary {
    fun CryptProtectData(input: Blob, description: String?, entropy: Pointer?, reserved: Pointer?, prompt: Pointer?, flags: Int, output: Blob): Boolean
    fun CryptUnprotectData(input: Blob, description: Pointer?, entropy: Pointer?, reserved: Pointer?, prompt: Pointer?, flags: Int, output: Blob): Boolean
}

private interface Kernel32 : StdCallLibrary {
    fun LocalFree(memory: Pointer?): Pointer?
}

private const val NEVER_ASK = 1 // CRYPTPROTECT_UI_FORBIDDEN

/**
 * Sign-ins and the passwords of own posts. Windows encrypts them for this Windows user, so they are of no use
 * to anyone who copies the data folder. That also means they do not move to another computer.
 */
class Secrets(private val options: Options) {
    private class Content(val cookies: List<String> = emptyList(), val passwords: Map<String, String> = emptyMap(), val words: Map<String, String> = emptyMap())

    private var content: Content = runCatching {
        Gson().fromJson(run(Base64.getDecoder().decode(options.saved["secrets"]!!), protect = false)!!.toString(Charsets.UTF_8), Content::class.java)
    }.getOrNull() ?: Content()

    /** Lines that SiteSession understands. */
    var cookies: List<String>
        get() = content.cookies
        set(value) = change(Content(value, content.passwords, content.words))

    fun word(name: String): String? = content.words[name]
    fun remember(name: String, word: String) = change(Content(content.cookies, content.passwords, content.words + (name to word)))

    fun password(board: String, post: Long): String? = content.passwords["$board/$post"]

    fun rememberPassword(board: String, post: Long, password: String) =
        change(Content(content.cookies, (content.passwords + ("$board/$post" to password)).entries.toList().takeLast(1_000).associate { it.key to it.value }, content.words))

    @Synchronized
    private fun change(new: Content) {
        content = new
        // If Windows cannot encrypt, nothing is written; it is then only remembered until the app closes.
        run(Gson().toJson(new).toByteArray(), protect = true)?.let { options.save("secrets", Base64.getEncoder().encodeToString(it)) }
    }

    private fun run(bytes: ByteArray, protect: Boolean): ByteArray? = runCatching {
        val crypt = Native.load("crypt32", Crypt32::class.java, com.sun.jna.win32.W32APIOptions.UNICODE_OPTIONS)
        val input = Blob().apply {
            size = bytes.size
            data = Memory(bytes.size.toLong().coerceAtLeast(1)).apply { write(0, bytes, 0, bytes.size) }
        }
        val output = Blob()
        val done = if (protect) crypt.CryptProtectData(input, null, null, null, null, NEVER_ASK, output)
        else crypt.CryptUnprotectData(input, null, null, null, null, NEVER_ASK, output)
        if (!done) return@runCatching null
        try {
            output.data!!.getByteArray(0, output.size)
        } finally {
            Native.load("kernel32", Kernel32::class.java).LocalFree(output.data)
        }
    }.getOrNull()
}
