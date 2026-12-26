package kurobaex.app

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.awt.Canvas
import java.awt.Color
import java.io.File
import kotlin.concurrent.thread

/** The few functions of mpv's C interface that the player needs. */
private interface LibMpv : Library {
    fun mpv_create(): Pointer?
    fun mpv_set_option_string(handle: Pointer, name: String, value: String): Int
    fun mpv_initialize(handle: Pointer): Int
    fun mpv_command(handle: Pointer, arguments: Array<String?>): Int
    fun mpv_get_property_string(handle: Pointer, name: String): Pointer?
    fun mpv_set_property_string(handle: Pointer, name: String, value: String): Int
    fun mpv_free(data: Pointer)
    fun mpv_error_string(error: Int): String
    fun mpv_terminate_destroy(handle: Pointer)
}

/** Folder with the Windows-only parts, packed beside the program. */
fun resourceFile(path: String): File =
    File(System.getProperty("compose.application.resources.dir") ?: "resources", path)

private val library: Result<LibMpv> by lazy {
    runCatching {
        val file = resourceFile("libmpv-2.dll")
        check(file.exists()) { "The video library is missing from this build." }
        Native.load(file.absolutePath, LibMpv::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
    }
}

/**
 * A video surface. mpv only draws here: inside another program's window it receives no mouse or
 * keyboard input, so the viewer has its own controls.
 */
class MpvCanvas(
    private val file: File,
    private val muted: Boolean,
    private val volume: Int,
    private val onError: (String) -> Unit,
) : Canvas() {
    // Guards the handle, because its state is read on a background thread while the window may close.
    private val lock = Any()
    private var handle: Pointer? = null

    init {
        background = Color.BLACK
        // Keys must keep going to the app, also after a click on the video.
        isFocusable = false
    }

    override fun addNotify() {
        super.addNotify()
        try {
            start(library.getOrThrow())
        } catch (error: Throwable) {
            onError(error.message ?: error.javaClass.simpleName)
        }
    }

    private fun start(mpv: LibMpv) {
        val created = mpv.mpv_create() ?: error("Could not start the video player.")
        synchronized(lock) { handle = created }
        val options = listOf(
            "wid" to Native.getComponentID(this).toString(),
            "hwdec" to "auto-safe",
            "loop-file" to "inf",
            "mute" to if (muted) "yes" else "no",
            "volume" to volume.toString(),
            "audio-fallback-to-null" to "yes",
            "osc" to "no",
            "ytdl" to "no",
            "load-scripts" to "no",
        )
        options.forEach { (name, value) -> mpv.mpv_set_option_string(created, name, value) }
        val result = mpv.mpv_initialize(created)
        check(result >= 0) { "Video player: ${mpv.mpv_error_string(result)}" }
        mpv.mpv_command(created, arrayOf("loadfile", file.absolutePath, null))
    }

    /** Reads mpv's own state, for example "time-pos". */
    fun property(name: String): String? = use { mpv, player ->
        mpv.mpv_get_property_string(player, name)?.let { pointer ->
            try {
                pointer.getString(0, "UTF-8")
            } finally {
                mpv.mpv_free(pointer)
            }
        }
    }

    fun set(name: String, value: String) {
        use { mpv, player -> mpv.mpv_set_property_string(player, name, value) }
    }

    fun command(vararg words: String) {
        use { mpv, player -> mpv.mpv_command(player, arrayOf(*words, null)) }
    }

    private fun <T> use(action: (LibMpv, Pointer) -> T): T? = synchronized(lock) {
        val player = handle ?: return null
        action(library.getOrNull() ?: return null, player)
    }

    override fun removeNotify() {
        val old = synchronized(lock) { handle.also { handle = null } }
        // Off the window thread, because mpv waits for its own drawing thread to finish.
        if (old != null) library.getOrNull()?.let { mpv -> thread(name = "mpv-close") { mpv.mpv_terminate_destroy(old) } }
        super.removeNotify()
    }
}
