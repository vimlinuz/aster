package dev.aster

import android.content.Context
import androidx.paging.PagingSource
import androidx.room.*
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    indices =
        [Index("stage"), Index("batch"), Index("parentId"), Index(value = ["parentId", "stage"])]
)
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
    val embed: Boolean? = null, // Legacy queue rows
    val metadata: Int? = null,
    val subfolder: String? = null,
    // A non-null cursor identifies a playlist header, never a downloadable file.
    val cursor: Int? = null,
    val parentId: Long? = null,
)

@Entity(primaryKeys = ["key", "mode", "destination"])
data class Archive(val key: String, val mode: Mode, val destination: String)

fun Task.archive() = Archive(key, mode, destination)

enum class DownloadFilter {
    All,
    Active,
    Completed,
    Failed,
}

data class QueueStatus(
    val running: Boolean = false,
    val queued: Boolean = false,
    val paused: Boolean = false,
    val currentId: Long? = null,
    val position: Int = 0,
    val total: Int = 0,
) {
    val batchLabel
        get() = if (total > 1) "Item $position of $total" else null
}

private const val RUNNING = "('Extracting','Waiting','Downloading','Processing','Publishing')"

data class PlaylistStats(
    val batch: String,
    val total: Int,
    val done: Int,
    val failed: Int,
    val queued: Int,
    val downloading: Int,
    val paused: Int,
    val skipped: Int,
    val cancelled: Int,
) {
    val pending
        get() = queued + downloading
}

enum class PlaylistSection(val stages: List<Stage>, val count: (PlaylistStats) -> Int) {
    Downloading(Stage.entries.filter { it.active }, PlaylistStats::downloading),
    Queued(listOf(Stage.Queued), PlaylistStats::queued),
    Downloaded(listOf(Stage.Completed), PlaylistStats::done),
    Failed(listOf(Stage.Failed), PlaylistStats::failed),
    Paused(listOf(Stage.Paused), PlaylistStats::paused),
    Skipped(listOf(Stage.Skipped), PlaylistStats::skipped),
    Cancelled(listOf(Stage.Cancelled), PlaylistStats::cancelled),
}

private const val GROUPS =
    """
WITH visible AS (
 SELECT t.id,t.parentId,t.stage, CASE
 WHEN stage IN ('Extracting','Waiting','Downloading','Processing','Publishing','Discovering') THEN 0
 WHEN stage='Queued' THEN 1 WHEN stage='Paused' THEN 2 ELSE 3 END AS priority
 FROM Task t
), ranked AS (
 SELECT COALESCE(parentId,id) AS root, MIN(priority) AS urgency, MAX(stage='Failed') AS failed
 FROM visible GROUP BY COALESCE(parentId,id)
)
SELECT t.* FROM ranked r JOIN Task t ON t.id=r.root AND t.stage != 'Archived'
"""

@Dao
abstract class Queue {
    @Query("SELECT * FROM Task WHERE stage IN " + RUNNING + " ORDER BY id LIMIT 1")
    abstract fun observeActive(): Flow<Task?>

    @Query(
        "WITH current AS (SELECT id,batch FROM Task WHERE stage IN " +
            RUNNING +
            """ ORDER BY id LIMIT 1)
        SELECT EXISTS(SELECT 1 FROM current) OR EXISTS(SELECT 1 FROM Task WHERE stage='Discovering') AS running,
          EXISTS(SELECT 1 FROM Task WHERE stage='Queued') AS queued,
          EXISTS(SELECT 1 FROM Task WHERE stage='Paused') AS paused,
          (SELECT id FROM current) AS currentId,
          (SELECT COUNT(*) FROM Task t JOIN current c ON t.batch=c.batch AND t.cursor IS NULL WHERE t.id<=c.id) AS position,
          (SELECT COUNT(*) FROM Task t JOIN current c ON t.batch=c.batch AND t.cursor IS NULL) AS total"""
    )
    abstract fun observeStatus(): Flow<QueueStatus>

    @Query(
        GROUPS +
            " WHERE (:active=0 OR r.urgency<3) AND (:failed=0 OR r.failed=1) ORDER BY MIN(r.urgency,2),t.id"
    )
    abstract fun groups(active: Boolean, failed: Boolean): PagingSource<Int, Task>

    // Read the indexed Task rows, but subscribe only to changes touching completed rows.
    @RawQuery(observedEntities = [HistoryRevision::class])
    protected abstract fun historyPages(query: RoomRawQuery): PagingSource<Int, Task>

    fun historyPages() =
        historyPages(RoomRawQuery("SELECT * FROM Task WHERE stage='Completed' ORDER BY id"))

    @Query("SELECT * FROM Task WHERE id=:id") abstract fun observeTask(id: Long): Flow<Task?>

    @Query("SELECT * FROM Task WHERE parentId=:id AND stage IN (:stages) ORDER BY id")
    abstract fun children(id: Long, stages: List<Stage>): PagingSource<Int, Task>

    @Query(
        """SELECT p.batch, COUNT(*) AS total, SUM(c.stage='Completed') AS done,
        SUM(c.stage='Failed') AS failed, SUM(c.stage='Queued') AS queued,
        SUM(c.stage IN $RUNNING) AS downloading,
        SUM(c.stage='Paused') AS paused, SUM(c.stage='Skipped') AS skipped, SUM(c.stage='Cancelled') AS cancelled
        FROM Task p JOIN Task c ON c.parentId=p.id
        WHERE p.cursor IS NOT NULL AND p.stage != 'Archived' AND (:parent IS NULL OR p.id=:parent)
        GROUP BY p.id"""
    )
    abstract fun stats(parent: Long? = null): Flow<List<PlaylistStats>>

    fun pages(filter: DownloadFilter) =
        if (filter == DownloadFilter.Completed) historyPages()
        else groups(filter == DownloadFilter.Active, filter == DownloadFilter.Failed)

    @Query("SELECT * FROM Task WHERE cursor IS NOT NULL AND stage='Queued' ORDER BY id LIMIT 1")
    abstract suspend fun nextPlaylist(): Task?

    @Query(
        "UPDATE Task SET stage=:stage,detail=:detail WHERE id=:id AND cursor IS NOT NULL AND stage=:expected"
    )
    abstract suspend fun mark(id: Long, expected: Stage, stage: Stage, detail: String = ""): Int

    @Query(
        "UPDATE Task SET cursor=cursor+:size WHERE id=:id AND cursor=:offset AND stage='Discovering'"
    )
    protected abstract suspend fun advance(id: Long, offset: Int, size: Int): Int

    @Transaction
    open suspend fun append(parent: Task, offset: Int, entries: List<Entry>): Boolean {
        if (advance(parent.id, offset, entries.size) != 1) return false
        insert(entries.mapIndexed { index, entry -> parent.child(entry, offset + index) })
        return true
    }

    @Query(
        "UPDATE Task SET stage=:stage,detail='' WHERE batch=:batch AND stage IN ('Queued','Discovering','Extracting','Waiting','Downloading','Processing')"
    )
    abstract suspend fun pauseBatch(batch: String, stage: Stage = Stage.Paused)

    @Query("UPDATE Task SET stage='Queued',detail='',percent=-1 WHERE batch=:batch AND stage=:from")
    abstract suspend fun restartBatch(batch: String, from: Stage)

    @Query(
        "UPDATE Task SET stage='Cancelled',detail='' WHERE batch=:batch AND stage IN ('Queued','Paused','Discovering','Extracting','Waiting','Downloading','Processing','Failed')"
    )
    abstract suspend fun cancelBatch(batch: String)

    @Query("UPDATE Task SET stage='Queued',detail='',percent=-1 WHERE parentId=:id AND stage=:from")
    abstract suspend fun restartChildren(id: Long, from: Stage)

    @Insert protected abstract suspend fun insertParent(task: Task): Long

    // An explicit selection is atomic, but only one batch of full entries lives in memory.
    @Transaction
    open suspend fun addPicked(
        parent: Task,
        positions: Sequence<Int>,
        read: suspend (List<Int>) -> List<Entry>,
    ) {
        val header = parent.copy(id = insertParent(parent))
        var offset = 0
        for (ids in positions.chunked(96)) {
            val batch = read(ids)
            check(batch.size == ids.size)
            insert(batch.mapIndexed { i, entry -> header.child(entry, offset + i) })
            offset += batch.size
        }
        check(offset == parent.cursor)
    }

    @Transaction
    open suspend fun addPlaylist(parent: Task, entries: List<Entry>) {
        val id = insertParent(parent)
        if (entries.isNotEmpty())
            insert(entries.mapIndexed { i, e -> parent.copy(id = id).child(e, i) })
    }

    @Query(
        "UPDATE Task SET stage=:stage, detail=:detail, percent=:percent WHERE id=:id AND stage IN ('Queued','Extracting','Waiting','Downloading','Processing')"
    )
    abstract suspend fun transition(
        id: Long,
        stage: Stage,
        detail: String = "",
        percent: Int = -1,
    ): Int

    @Query("DELETE FROM Task WHERE cursor IS NULL AND stage IN ('Completed','Skipped','Cancelled')")
    protected abstract suspend fun clearFiles()

    @Query(
        "DELETE FROM Task WHERE (:parent IS NULL OR id=:parent) AND cursor IS NOT NULL AND stage IN ('Listed','Cancelled','Archived') AND NOT EXISTS(SELECT 1 FROM Task c WHERE c.parentId=Task.id)"
    )
    abstract suspend fun clearEmptyGroups(parent: Long? = null)

    // Keep a hidden parent only while History still needs its completed children.
    @Query(
        """
        UPDATE Task SET stage='Archived' WHERE id=:id AND cursor IS NOT NULL
        AND stage IN ('Listed','Cancelled','Failed')
        AND NOT EXISTS (SELECT 1 FROM Task WHERE parentId=:id
            AND stage NOT IN ('Completed','Cancelled','Skipped','Failed'))
    """
    )
    protected abstract suspend fun archivePlaylist(id: Long): Int

    @Query("SELECT id FROM Task WHERE parentId=:id AND stage!='Completed'")
    protected abstract suspend fun discardedIds(id: Long): List<Long>

    @Query("DELETE FROM Task WHERE parentId=:id AND stage!='Completed'")
    protected abstract suspend fun discardEntries(id: Long)

    @Transaction
    open suspend fun removePlaylist(id: Long): List<Long>? {
        if (archivePlaylist(id) != 1) return null
        val discarded = discardedIds(id)
        discardEntries(id)
        clearEmptyGroups(id)
        return discarded
    }

    @Transaction
    open suspend fun clearHistory() {
        clearFiles()
        clearEmptyGroups()
    }

    @Query(
        "UPDATE Task SET stage='Paused' WHERE stage IN ('Queued','Discovering','Extracting','Waiting','Downloading','Processing')"
    )
    abstract suspend fun pauseAll()

    @Query("UPDATE Task SET stage='Queued' WHERE stage='Paused'") abstract suspend fun resumeAll()

    @Query("UPDATE Task SET stage='Cancelled', detail='' WHERE id=:id AND stage='Paused'")
    abstract suspend fun cancelPaused(id: Long): Int

    @Query("SELECT * FROM Task WHERE id=:id") abstract suspend fun get(id: Long): Task?

    @Query("SELECT * FROM Task WHERE cursor IS NULL AND stage='Queued' ORDER BY id LIMIT 1")
    abstract suspend fun next(): Task?

    // Keep a task reserved until its worker exits, including during a fast pause/resume.
    @Query(
        """SELECT t.* FROM Task t WHERE t.cursor IS NULL AND t.stage='Queued'
           AND NOT EXISTS (SELECT 1 FROM Task r WHERE r.id IN (:busy)
             AND (r.id=t.id OR (r.`key`=t.`key` AND r.mode=t.mode AND r.destination=t.destination)))
           ORDER BY t.id LIMIT 1"""
    )
    abstract suspend fun nextAvailable(busy: List<Long>): Task?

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
        "UPDATE Task SET stage='Queued', detail='', percent=-1 WHERE stage IN ('Discovering','Extracting','Waiting','Downloading','Processing','Publishing')"
    )
    abstract suspend fun recover()

    @Transaction
    open suspend fun complete(task: Task, uri: String) {
        record(task.archive())
        update(task.copy(stage = Stage.Completed, uri = uri, detail = "", percent = 100))
    }
}

@Entity data class HistoryRevision(@PrimaryKey val id: Int, val revision: Long)

// Triggers run in the writer's transaction, including bulk deletes and playlist updates.
private fun installHistoryTracking(db: SupportSQLiteDatabase) {
    db.execSQL("INSERT INTO HistoryRevision VALUES (1, 0)")
    fun track(event: String, condition: String) {
        db.execSQL(
            """CREATE TRIGGER history_$event AFTER $event ON Task WHEN $condition
            BEGIN UPDATE HistoryRevision SET revision = revision + 1 WHERE id = 1; END"""
        )
    }
    track("INSERT", "NEW.stage='Completed'")
    track("UPDATE", "OLD.stage='Completed' OR NEW.stage='Completed'")
    track("DELETE", "OLD.stage='Completed'")
}

private val historyTracking =
    object : androidx.room.migration.Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE HistoryRevision (id INTEGER NOT NULL PRIMARY KEY, revision INTEGER NOT NULL)"
            )
            installHistoryTracking(db)
        }
    }

@Database(
    entities = [Task::class, Archive::class, HistoryRevision::class],
    version = 7,
    exportSchema = false,
)
abstract class AsterDatabase : RoomDatabase() {
    abstract fun queue(): Queue

    companion object {
        fun builder(context: Context, name: String) =
            Room.databaseBuilder(context, AsterDatabase::class.java, name)
                .addMigrations(
                    upgradeQueue,
                    indexQueue,
                    playlistQueue,
                    metadataQueue,
                    playlistStatsIndex,
                    historyTracking,
                )
                .addCallback(
                    object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) =
                            installHistoryTracking(db)
                    }
                )
    }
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
val indexQueue =
    object : androidx.room.migration.Migration(2, 3) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("CREATE INDEX index_Task_stage ON Task(stage)")
            db.execSQL("CREATE INDEX index_Task_batch ON Task(batch)")
        }
    }

val Task.extension
    get() = format ?: mode.extension
val Task.mime
    get() =
        when (extension) {
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            "opus" -> "audio/ogg"
            "mkv" -> "video/x-matroska"
            "webm" -> if (mode == Mode.Music) "audio/webm" else "video/webm"
            else -> mode.mime
        }

val playlistQueue =
    object : androidx.room.migration.Migration(3, 4) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE Task ADD COLUMN cursor INTEGER")
            db.execSQL("ALTER TABLE Task ADD COLUMN parentId INTEGER")
            db.execSQL("CREATE INDEX index_Task_parentId ON Task(parentId)")
        }
    }

val metadataQueue =
    object : androidx.room.migration.Migration(4, 5) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE Task ADD COLUMN metadata INTEGER")
        }
    }

fun Task.child(entry: Entry, index: Int) =
    copy(
        id = 0,
        parentId = id,
        cursor = null,
        stage = Stage.Queued,
        url = entry.url,
        key = entry.key,
        artwork = entry.thumbnail,
        detail = "",
        title = if (subfolder == null) entry.title else "%03d %s".format(index + 1, entry.title),
    )

val playlistStatsIndex =
    object : androidx.room.migration.Migration(5, 6) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("CREATE INDEX index_Task_parentId_stage ON Task(parentId,stage)")
        }
    }
