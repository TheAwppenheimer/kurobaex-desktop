package kurobaex.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kurobaex.core.Duplicates
import kurobaex.sites.PostImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

private class MemoryDao : DownloadDao {
    val kept = LinkedHashMap<Long, DownloadEntity>()
    override suspend fun files() = kept.values.toList()
    override suspend fun put(files: List<DownloadEntity>) = files.forEach { kept[it.id] = it }
    override suspend fun remove(id: Long) { kept.remove(id) }
    override suspend fun threads() = emptyList<SavedThreadEntity>()
    override suspend fun put(thread: SavedThreadEntity) = Unit
    override suspend fun remove(board: String, thread: Long) = Unit
}

class DownloadsTest {
    private val folder: File = Files.createTempDirectory("downloads").toFile()
    private val dao = MemoryDao()

    private fun check(
        saved: List<DownloadEntity> = emptyList(),
        fetch: suspend (String, File, (Long) -> Unit) -> Unit = { url, target, _ -> target.writeText(url) },
        block: suspend (Downloads) -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        block(Downloads(dao, scope, saved, fetch))
        scope.cancel()
    }

    private suspend fun wait(done: () -> Boolean) = withTimeout(15_000) { while (!done()) yield() }
    private fun file(url: String) = Triple(PostImage("n", "png", "", url, false, 1), folder, "image.png")

    @Test
    fun sameNamesInOneAlbumNeverOverwriteEachOther() = check { queue ->
        for (rule in listOf(Duplicates.ASK, Duplicates.OVERWRITE, Duplicates.SKIP)) {
            folder.listFiles()!!.forEach { it.delete() }
            queue.add((1..8).map { file("$rule$it") }, rule)
            wait { !queue.busy }
            assertEquals((1..8).map { "$rule$it" }.toSet(), folder.listFiles()!!.map { it.readText() }.toSet())
        }
        wait { dao.kept.isEmpty() }
    }

    @Test
    fun aFileFromAnEarlierDayFollowsTheChosenRule() = check { queue ->
        val old = File(folder, "image.png")
        old.writeText("old")
        val asked = queue.add(listOf(file("new")), Duplicates.ASK).single()
        wait { queue.resolving }
        assertEquals("old", old.readText())
        wait { dao.kept.values.single().state == Saving.DUPLICATE.name } // Written a moment later.
        queue.resolve(mapOf(asked to Duplicates.OVERWRITE))
        wait { asked.state == Saving.DONE }
        assertEquals("new", old.readText())
    }

    @Test
    fun failuresAreTriedAgainAndThenTold() {
        var attempts = 0
        check(fetch = { url, target, _ ->
            attempts++
            if (url == "gone") throw FileGone()
            if (attempts < 2) throw IOException("cut off")
            target.writeText(url)
        }) { queue ->
            val shaky = queue.add(listOf(file("shaky")), Duplicates.ASK).single()
            wait { shaky.state == Saving.DONE }
            assertEquals(2, attempts)
            val gone = queue.add(listOf(file("gone")), Duplicates.NUMBER).single()
            wait { gone.state == Saving.FAILED }
            assertEquals(3, attempts)
            assertEquals("Finished downloading with errors: 0 saved, 1 failed", queue.summary)
        }
    }

    @Test
    fun anUnfinishedQueueGoesOnAfterARestart() {
        val never = CompletableDeferred<Unit>()
        check(fetch = { _, _, _ -> never.await() }) { queue ->
            queue.add((1..5).map { file("$it") }, Duplicates.NUMBER)
            wait { dao.kept.size == 5 }
            queue.remove(queue.all.first { it.state == Saving.RUNNING })
            wait { dao.kept.size == 4 && queue.all.count { it.state == Saving.RUNNING } == 3 }
        }
        check(saved = dao.kept.values.toList()) { queue ->
            wait { !queue.busy && dao.kept.isEmpty() }
            assertEquals(4, folder.listFiles()!!.size)
        }
    }
}
