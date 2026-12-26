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

@Database(entities = [SettingEntity::class, HistoryEntity::class, PlaceEntity::class], version = 3, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun settings(): SettingDao
    abstract fun history(): HistoryDao
    abstract fun places(): PlaceDao

    companion object {
        fun open(file: File): AppDatabase =
            Room.databaseBuilder<AppDatabase>(name = file.absolutePath)
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(AddHistory, AddPlaces)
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
