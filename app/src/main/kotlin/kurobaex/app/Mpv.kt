package kurobaex.app

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.min
import kotlin.math.roundToInt

private fun interface UpdateCallback : Callback {
    fun invoke(context: Pointer?)
}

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
    fun mpv_render_context_create(result: PointerByReference, handle: Pointer, parameters: Pointer): Int
    fun mpv_render_context_set_update_callback(context: Pointer, callback: UpdateCallback, data: Pointer?)
    fun mpv_render_context_update(context: Pointer): Long
    fun mpv_render_context_render(context: Pointer, parameters: Pointer): Int
    fun mpv_render_context_free(context: Pointer)
}

// From mpv's render.h.
private const val PARAM_API_TYPE = 1
private const val PARAM_SW_SIZE = 17
private const val PARAM_SW_FORMAT = 18
private const val PARAM_SW_STRIDE = 19
private const val PARAM_SW_POINTER = 20
private const val UPDATE_FRAME = 1L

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
 * Plays one file. mpv decodes and draws each picture into memory, and the app shows it, so buttons
 * can be placed on top of the video.
 *
 * [onFrame] receives each picture on the player's own thread and must close it when done.
 */
class MpvPlayer(
    private val file: File,
    private val settings: Map<String, String>,
    private val onFrame: (Image) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val lock = Any()
    private var handle: Pointer? = null

    /** Changes asked for while the player was still starting. */
    private val early = LinkedHashMap<String, String>()
    private val wake = Semaphore(0)

    @Volatile private var closing = false
    @Volatile private var room = 0 to 0

    // Kept in a field, because mpv calls it for as long as the player lives.
    private val onUpdate = UpdateCallback { wake.release() }

    init {
        thread(name = "mpv-video", isDaemon = true) {
            try {
                run(library.getOrThrow())
            } catch (error: Throwable) {
                if (!closing) onError(error.message ?: error.javaClass.simpleName)
            }
        }
    }

    /** The space on screen, in pixels. Pictures are never made larger than this. */
    fun resize(width: Int, height: Int) {
        if (room == width to height) return
        room = width to height
        redraw = true
        wake.release()
    }

    @Volatile private var redraw = false

    fun close() {
        closing = true
        wake.release()
    }

    private fun run(mpv: LibMpv) {
        val player = mpv.mpv_create() ?: error("Could not start the video player.")
        var context: Pointer? = null
        try {
            val options = mapOf(
                "vo" to "libmpv", "hwdec" to "auto-copy-safe", "audio-fallback-to-null" to "yes",
                "osc" to "no", "ytdl" to "no", "load-scripts" to "no",
            ) + settings
            options.forEach { (name, value) -> mpv.mpv_set_option_string(player, name, value) }
            fun verify(result: Int) = check(result >= 0) { "Video player: ${mpv.mpv_error_string(result)}" }
            verify(mpv.mpv_initialize(player))

            val api = Memory(3).apply { setString(0, "sw") }
            val result = PointerByReference()
            verify(mpv.mpv_render_context_create(result, player, parameters(PARAM_API_TYPE to api)))
            context = result.value
            mpv.mpv_render_context_set_update_callback(context, onUpdate, null)
            synchronized(lock) {
                handle = player
                early.forEach { (name, value) -> mpv.mpv_set_property_string(player, name, value) }
            }
            mpv.mpv_command(player, arrayOf("loadfile", file.absolutePath, null))

            val canvas = FrameMemory()
            while (!closing) {
                wake.tryAcquire(1, TimeUnit.SECONDS)
                wake.drainPermits()
                val fresh = mpv.mpv_render_context_update(context) and UPDATE_FRAME != 0L
                if (closing || !(fresh || redraw)) continue
                val (width, height) = pictureSize() ?: continue
                redraw = false
                canvas.prepare(width, height)
                if (mpv.mpv_render_context_render(context, canvas.parameters!!) >= 0) onFrame(canvas.image())
            }
        } finally {
            synchronized(lock) { handle = null }
            context?.let(mpv::mpv_render_context_free)
            mpv.mpv_terminate_destroy(player)
        }
    }

    /** The video's own size, or smaller when the space on screen is smaller. */
    private fun pictureSize(): Pair<Int, Int>? {
        val width = property("dwidth")?.toIntOrNull() ?: return null
        val height = property("dheight")?.toIntOrNull() ?: return null
        val (roomWidth, roomHeight) = room
        if (width <= 0 || height <= 0 || roomWidth <= 0 || roomHeight <= 0) return null
        val scale = min(1f, min(roomWidth / width.toFloat(), roomHeight / height.toFloat()))
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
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

    fun set(name: String, value: String): Unit = synchronized(lock) {
        if (handle == null) early[name] = value
        use { mpv, player -> mpv.mpv_set_property_string(player, name, value) }
    }

    fun command(vararg words: String) {
        use { mpv, player -> mpv.mpv_command(player, arrayOf(*words, null)) }
    }

    private fun <T> use(action: (LibMpv, Pointer) -> T): T? = synchronized(lock) {
        val player = handle ?: return null
        action(library.getOrNull() ?: return null, player)
    }
}

/** A null-terminated list of mpv_render_param: a number, padding, and a pointer. */
private fun parameters(vararg entries: Pair<Int, Pointer>): Memory {
    val memory = Memory(16L * (entries.size + 1))
    memory.clear()
    entries.forEachIndexed { index, (type, data) ->
        memory.setInt(16L * index, type)
        memory.setPointer(16L * index + 8, data)
    }
    return memory
}

/** The memory mpv draws a picture into. Reused until the size changes. */
private class FrameMemory {
    private var width = 0
    private var height = 0
    private var stride = 0
    private var bytes = ByteArray(0)
    private var pixels: Pointer? = null
    private val keep = mutableListOf<Memory>()
    var parameters: Memory? = null
        private set

    fun prepare(newWidth: Int, newHeight: Int) {
        if (newWidth == width && newHeight == height) return
        width = newWidth
        height = newHeight
        stride = (width * 4 + 63) / 64 * 64 // mpv is fastest with rows aligned to 64 bytes
        bytes = ByteArray(stride * height)
        keep.clear()
        val aligned = Memory(stride.toLong() * height + 64).also(keep::add).align(64)
        pixels = aligned
        val size = Memory(8).also(keep::add).apply { setInt(0, width); setInt(4, height) }
        val format = Memory(5).also(keep::add).apply { setString(0, "bgr0") }
        val row = Memory(8).also(keep::add).apply { setLong(0, stride.toLong()) }
        parameters = parameters(
            PARAM_SW_SIZE to size, PARAM_SW_FORMAT to format, PARAM_SW_STRIDE to row, PARAM_SW_POINTER to aligned,
        )
    }

    fun image(): Image {
        pixels!!.read(0, bytes, 0, bytes.size)
        return Image.makeRaster(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), bytes, stride)
    }
}
