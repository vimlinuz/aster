package dev.aster

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity
data class Task(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val key: String,
    val mode: Mode,
    val destination: String,
    val batch: String,
    val stage: Stage = Stage.Queued,
    val detail: String = "",
    val percent: Int = -1,
    val uri: String? = null,
    val repeat: Boolean = false,
    val originalAudio: Boolean? = null,
    val artwork: String? = null,
    val format: String? = null,
    val quality: Int? = null,
    val embed: Boolean? = null,
    val subfolder: String? = null,
)

@Entity(primaryKeys = ["key", "mode", "destination"])
data class Archive(val key: String, val mode: Mode, val destination: String)

fun Task.archive() = Archive(key, mode, destination)

@Dao
abstract class Queue {
    @Query(
        "SELECT * FROM Task WHERE stage IN ('Extracting','Waiting','Downloading','Processing','Publishing') ORDER BY id LIMIT 1"
    )
    abstract fun observeActive(): Flow<Task?>

    @Query("SELECT * FROM Task ORDER BY id") abstract fun observe(): Flow<List<Task>>

    @Query(
        "UPDATE Task SET stage=:stage, detail=:detail, percent=:percent WHERE id=:id AND stage IN ('Queued','Extracting','Waiting','Downloading','Processing')"
    )
    abstract suspend fun transition(
        id: Long,
        stage: Stage,
        detail: String = "",
        percent: Int = -1,
    ): Int

    @Query("DELETE FROM Task WHERE stage IN ('Completed','Skipped','Cancelled')")
    abstract suspend fun clearHistory()

    @Query(
        "UPDATE Task SET stage='Paused' WHERE stage IN ('Queued','Extracting','Waiting','Downloading','Processing')"
    )
    abstract suspend fun pauseAll()

    @Query("UPDATE Task SET stage='Queued' WHERE stage='Paused'") abstract suspend fun resumeAll()

    @Query("UPDATE Task SET stage='Cancelled', detail='' WHERE id=:id AND stage='Paused'")
    abstract suspend fun cancelPaused(id: Long): Int

    @Query("SELECT * FROM Task WHERE id=:id") abstract suspend fun get(id: Long): Task?

    @Query("SELECT * FROM Task WHERE stage='Queued' ORDER BY id LIMIT 1")
    abstract suspend fun next(): Task?

    @Query(
        "SELECT EXISTS(SELECT 1 FROM Archive WHERE `key`=:key AND mode=:mode AND destination=:destination)"
    )
    abstract suspend fun archived(key: String, mode: Mode, destination: String): Boolean

    @Query("SELECT `key` FROM Archive WHERE mode=:mode AND destination=:destination")
    abstract fun archivedKeys(mode: Mode, destination: String): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun record(archive: Archive)

    @Query("DELETE FROM Archive WHERE mode=:mode") abstract suspend fun clear(mode: Mode)

    @Delete abstract suspend fun forget(archive: Archive)

    @Insert abstract suspend fun insert(tasks: List<Task>)

    @Update abstract suspend fun update(task: Task)

    @Delete abstract suspend fun remove(task: Task)

    @Query(
        "UPDATE Task SET stage='Queued', detail='', percent=-1 WHERE stage IN ('Extracting','Waiting','Downloading','Processing','Publishing')"
    )
    abstract suspend fun recover()

    @Transaction
    open suspend fun complete(task: Task, uri: String) {
        record(task.archive())
        update(task.copy(stage = Stage.Completed, uri = uri, detail = "", percent = 100))
    }
}

@Database(entities = [Task::class, Archive::class], version = 2, exportSchema = false)
abstract class AsterDatabase : RoomDatabase() {
    abstract fun queue(): Queue
}

val upgradeQueue =
    object : androidx.room.migration.Migration(1, 2) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            for (column in
                listOf(
                    "originalAudio INTEGER",
                    "artwork TEXT",
                    "format TEXT",
                    "quality INTEGER",
                    "embed INTEGER",
                    "subfolder TEXT",
                )) {
                db.execSQL("ALTER TABLE Task ADD COLUMN $column")
            }
        }
    }
val Task.extension
    get() = format ?: mode.extension
val Task.mime
    get() =
        when (extension) {
            "m4a" -> "audio/mp4"
            "opus" -> "audio/ogg"
            "mkv" -> "video/x-matroska"
            "webm" -> if (mode == Mode.Music) "audio/webm" else "video/webm"
            else -> mode.mime
        }
