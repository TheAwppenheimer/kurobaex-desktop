package kurobaex.app

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import java.io.File

@Entity(tableName = "setting")
data class SettingEntity(@PrimaryKey val key: String, val value: String)

/** A visited thread, or a visited catalog when [thread] is 0. */
@Entity(tableName = "nav_history", primaryKeys = ["board", "thread"])
data class HistoryEntity(
    val board: String,
    val thread: Long,
    val title: String,
    val thumbnail: String?,
    val pinned: Boolean,
    /** Higher is nearer the top. */
    val position: Long,
)

/** How far a thread was read. */
@Entity(tableName = "thread_place", primaryKeys = ["board", "thread"])
data class PlaceEntity(
    val board: String,
    val thread: Long,
    /** The newest post that was on screen. */
    val lastSeen: Long,
    /** The post at the top of the screen. */
    val topPost: Long,
    val updated: Long,
)

@Entity(tableName = "bookmark", primaryKeys = ["board", "thread"])
data class BookmarkEntity(
    val board: String,
    val thread: Long,
    val title: String,
    val thumbnail: String?,
    val groupId: Long,
    val created: Long,
    /** The place in the custom order. */
    val position: Long,
    val watching: Boolean = true,
    /** False until the first check has answered. */
    val fetched: Boolean = false,
    val total: Int = 0,
    val unread: Int = 0,
    val unreadReplies: Int = 0,
    val lastPost: Long = 0,
    /** Posts up to this one were already told about. */
    val notified: Long = 0,
    val archived: Boolean = false,
    val closed: Boolean = false,
    val deleted: Boolean = false,
    val failed: Boolean = false,
    val bumpLimit: Boolean = false,
    val imageLimit: Boolean = false,
    val page: Int = 0,
    val pages: Int = 0,
    /** The site's own "last changed" time, sent along to save it work. */
    val lastChanged: String? = null,
) {
    val onLastPage get() = page in 1..<100 && page == pages && watching
}

/** [matchers] is a list of GroupMatcher, written as JSON. */
@Entity(tableName = "bookmark_group")
data class BookmarkGroupEntity(
    @PrimaryKey val id: Long,
    val name: String,
    val expanded: Boolean,
    val position: Int,
    val matchers: String,
)

/** A post marked as the person's own. */
@Entity(tableName = "saved_post", primaryKeys = ["board", "thread", "post"])
data class SavedPostEntity(val board: String, val thread: Long, val post: Long)

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmark")
    suspend fun all(): List<BookmarkEntity>

    @Upsert
    suspend fun put(entries: List<BookmarkEntity>)

    @Query("DELETE FROM bookmark WHERE board = :board AND thread = :thread")
    suspend fun remove(board: String, thread: Long)

    @Query("SELECT * FROM bookmark_group")
    suspend fun groups(): List<BookmarkGroupEntity>

    @Upsert
    suspend fun putGroups(groups: List<BookmarkGroupEntity>)

    @Query("DELETE FROM bookmark_group WHERE id = :id")
    suspend fun removeGroup(id: Long)

    @Query("SELECT * FROM saved_post")
    suspend fun posts(): List<SavedPostEntity>

    @Upsert
    suspend fun putPost(post: SavedPostEntity)

    @Query("DELETE FROM saved_post WHERE board = :board AND thread = :thread AND post = :post")
    suspend fun removePost(board: String, thread: Long, post: Long)
}

/** A hidden or removed post. For a hidden thread, [post] is the thread itself. */
@Entity(tableName = "post_hide", primaryKeys = ["board", "thread", "post"])
data class HideEntity(
    val board: String,
    val thread: Long,
    val post: Long,
    val onlyHide: Boolean,
    val withReplies: Boolean,
    val restored: Boolean,
)

@Dao
interface HideDao {
    @Query("SELECT * FROM post_hide")
    suspend fun all(): List<HideEntity>

    @Upsert
    suspend fun put(hide: HideEntity)

    @Query("DELETE FROM post_hide WHERE board = :board AND thread = :thread AND post = :post")
    suspend fun remove(board: String, thread: Long, post: Long)

    @Query("DELETE FROM post_hide")
    suspend fun clear()
}

@Dao
interface SettingDao {
    @Query("SELECT value FROM setting WHERE `key` = :key")
    suspend fun get(key: String): String?

    @Query("SELECT * FROM setting")
    suspend fun all(): List<SettingEntity>

    @Upsert
    suspend fun put(setting: SettingEntity)

    @Query("DELETE FROM setting WHERE `key` = :key")
    suspend fun remove(key: String)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM nav_history")
    suspend fun all(): List<HistoryEntity>

    @Upsert
    suspend fun put(entries: List<HistoryEntity>)

    @Query("DELETE FROM nav_history WHERE board = :board AND thread = :thread")
    suspend fun remove(board: String, thread: Long)

    @Query("DELETE FROM nav_history")
    suspend fun clear()
}

@Dao
interface PlaceDao {
    @Query("SELECT * FROM thread_place")
    suspend fun all(): List<PlaceEntity>

    @Upsert
    suspend fun put(place: PlaceEntity)

    @Query("DELETE FROM thread_place WHERE updated < :time")
    suspend fun removeOlderThan(time: Long)
}

@Database(
    entities = [
        SettingEntity::class, HistoryEntity::class, PlaceEntity::class,
        BookmarkEntity::class, BookmarkGroupEntity::class, SavedPostEntity::class, HideEntity::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun settings(): SettingDao
    abstract fun history(): HistoryDao
    abstract fun places(): PlaceDao
    abstract fun bookmarks(): BookmarkDao
    abstract fun hides(): HideDao

    companion object {
        fun open(file: File): AppDatabase =
            Room.databaseBuilder<AppDatabase>(name = file.absolutePath)
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(AddHistory, AddPlaces, AddBookmarks, AddHides)
                .build()
    }
}

private object AddHistory : Migration(1, 2) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `nav_history` (`board` TEXT NOT NULL, `thread` INTEGER NOT NULL, " +
                "`title` TEXT NOT NULL, `thumbnail` TEXT, `pinned` INTEGER NOT NULL, `position` INTEGER NOT NULL, " +
                "PRIMARY KEY(`board`, `thread`))",
        )
    }
}

private object AddPlaces : Migration(2, 3) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `thread_place` (`board` TEXT NOT NULL, `thread` INTEGER NOT NULL, " +
                "`lastSeen` INTEGER NOT NULL, `topPost` INTEGER NOT NULL, `updated` INTEGER NOT NULL, " +
                "PRIMARY KEY(`board`, `thread`))",
        )
    }
}

private object AddBookmarks : Migration(3, 4) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `bookmark` (" +
                "`board` TEXT NOT NULL, `thread` INTEGER NOT NULL, `title` TEXT NOT NULL, `thumbnail` TEXT, `groupId`" +
                " INTEGER NOT NULL, `created` INTEGER NOT NULL, `position` INTEGER NOT NULL, `watching` INTEGER NOT NULL, " +
                "`fetched` INTEGER NOT NULL, `total` INTEGER NOT NULL, `unread` INTEGER NOT NULL, " +
                "`unreadReplies` INTEGER NOT NULL, `lastPost` INTEGER NOT NULL, `notified` INTEGER NOT NULL, " +
                "`archived` INTEGER NOT NULL, `closed` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, " +
                "`failed` INTEGER NOT NULL, `bumpLimit` INTEGER NOT NULL, `imageLimit` INTEGER NOT NULL, " +
                "`page` INTEGER NOT NULL, `pages` INTEGER NOT NULL, " +
                "`lastChanged` TEXT, PRIMARY KEY(`board`, `thread`))",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `bookmark_group` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
                "`expanded` INTEGER NOT NULL, `position` INTEGER NOT NULL, `matchers` TEXT NOT NULL, PRIMARY KEY(`id`))",
        )
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `saved_post` (`board` TEXT NOT NULL, `thread` INTEGER NOT NULL, " +
                "`post` INTEGER NOT NULL, PRIMARY KEY(`board`, `thread`, `post`))",
        )
    }
}

private object AddHides : Migration(4, 5) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `post_hide` (`board` TEXT NOT NULL, `thread` INTEGER NOT NULL, " +
                "`post` INTEGER NOT NULL, `onlyHide` INTEGER NOT NULL, `withReplies` INTEGER NOT NULL, " +
                "`restored` INTEGER NOT NULL, PRIMARY KEY(`board`, `thread`, `post`))",
        )
    }
}
