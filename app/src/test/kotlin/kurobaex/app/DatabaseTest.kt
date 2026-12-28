package kurobaex.app

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class DatabaseTest {
    /** Settings made with versions 0.2 to 0.4 must survive the update. */
    @Test
    fun oldDatabaseIsUpdatedWithoutLosingSettings() {
        val file = File.createTempFile("kurobaex", ".db").apply { delete() }
        val old = BundledSQLiteDriver().open(file.absolutePath)
        old.execSQL("CREATE TABLE `setting` (`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))")
        old.execSQL("INSERT INTO setting VALUES ('theme', 'Shironeko')")
        old.execSQL("PRAGMA user_version = 1")
        old.close()

        val database = AppDatabase.open(file)
        runBlocking {
            assertEquals("Shironeko", database.settings().get("theme"))
            val entry = HistoryEntity("g", 5, "Title", null, pinned = false, position = 1)
            database.history().put(listOf(entry))
            assertEquals(listOf(entry), database.history().all())
            val place = PlaceEntity("g", 5, lastSeen = 9, topPost = 7, updated = 1)
            database.places().put(place)
            assertEquals(listOf(place), database.places().all())
            val bookmark = BookmarkEntity("g", 5, "Title", null, DEFAULT_GROUP, created = 1, position = 1)
            database.bookmarks().put(listOf(bookmark))
            assertEquals(listOf(bookmark), database.bookmarks().all())
            val hide = HideEntity("g", 5, 6, onlyHide = true, withReplies = false, restored = false)
            database.hides().put(hide)
            assertEquals(listOf(hide), database.hides().all())
            val download = DownloadEntity(1, "u", "t", "n", "png", 5, "f", "n.png", "ASK", "WAITING", null)
            database.downloads().put(listOf(download))
            assertEquals(listOf(download), database.downloads().files())
            val thread = SavedThreadEntity("g", 5, "Title", null, media = true, status = "RUNNING", created = 1)
            database.downloads().put(thread)
            assertEquals(listOf(thread), database.downloads().threads())
            database.downloads().remove("g", 5)
            assertEquals(emptyList<SavedThreadEntity>(), database.downloads().threads())
        }
        database.close()
    }
}
