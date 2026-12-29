package dev.aster

import android.content.Context
import androidx.paging.PagingSource
import androidx.room.*
import java.io.File
import java.util.BitSet
import java.util.UUID
import kotlinx.coroutines.*

// Keep the picker out of the persistent queue. Appending rows must not refresh Downloads.
@Entity(primaryKeys = ["session", "position"])
internal data class PickerRow(
    val session: String,
    val position: Int,
    @Embedded val entry: Entry,
    val searchable: String = entry.title.lowercase(),
    val available: Boolean = validUrl(entry.url),
)

@Dao
internal interface PickerDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(rows: List<PickerRow>)

    @Query("SELECT * FROM PickerRow WHERE session=:session ORDER BY position")
    fun pages(session: String): PagingSource<Int, PickerRow>

    @Query(
        "SELECT * FROM PickerRow WHERE session=:session AND instr(searchable, :query)>0 ORDER BY position"
    )
    fun search(session: String, query: String): PagingSource<Int, PickerRow>

    @Query(
        "SELECT position FROM PickerRow WHERE session=:session AND position<:limit AND available AND instr(searchable,:query)>0"
    )
    suspend fun matches(session: String, query: String, limit: Int): IntArray

    @Query(
        "SELECT * FROM PickerRow WHERE session=:session AND position IN (:positions) ORDER BY position"
    )
    suspend fun read(session: String, positions: List<Int>): List<PickerRow>

    @Query("DELETE FROM PickerRow WHERE session=:session") suspend fun discard(session: String)
}

@Database(entities = [PickerRow::class], version = 1, exportSchema = false)
internal abstract class PickerDatabase : RoomDatabase() {
    abstract fun picker(): PickerDao

    companion object {
        // Called once per app process, on IO. Never restore stale links after a restart.
        fun open(context: Context): PickerDatabase {
            val file = File(context.cacheDir, "playlist-picker.db")
            android.database.sqlite.SQLiteDatabase.deleteDatabase(file)
            return Room.databaseBuilder(context, PickerDatabase::class.java, file.absolutePath)
                .build()
        }
    }
}

internal enum class PickAction {
    All,
    Clear,
    Invert,
}

internal data class PlaylistSelection(
    val session: String = UUID.randomUUID().toString(),
    val loaded: Int = 0,
    private val selected: BitSet = BitSet(),
    val edited: Boolean = false,
    val complete: Boolean = false,
) {
    val count = selected.cardinality()

    operator fun contains(position: Int) = selected[position]

    fun append(rows: List<PickerRow>): PlaylistSelection {
        if (edited) return copy(loaded = loaded + rows.size)
        val next = selected.clone() as BitSet
        for (row in rows) if (row.available) next.set(row.position)
        return copy(loaded = loaded + rows.size, selected = next)
    }

    fun change(action: PickAction, positions: IntArray): PlaylistSelection {
        val next = selected.clone() as BitSet
        for (i in positions) when (action) {
            PickAction.All -> next.set(i)
            PickAction.Clear -> next.clear(i)
            PickAction.Invert -> next.flip(i)
        }
        return copy(selected = next, edited = true)
    }

    fun positions() = sequence {
        var i = selected.nextSetBit(0)
        while (i >= 0) {
            yield(i)
            i = selected.nextSetBit(i + 1)
        }
    }
}

// Room binds a transaction connection to its coroutine context. Read each page in
// the outer scope so the cache never executes SQL on the queue's connection.
internal suspend fun PickerDao.enqueueSelection(
    queue: Queue,
    parent: Task,
    selection: PlaylistSelection,
) = coroutineScope {
    val reader = this
    queue.addPicked(
        parent.copy(cursor = selection.count, stage = Stage.Listed),
        selection.positions(),
    ) { positions ->
        reader.async(Dispatchers.IO) { read(selection.session, positions).map { it.entry } }.await()
    }
}

internal fun playlistLoadingLabel(loaded: Int, total: Int?): String =
    when {
        loaded == 0 -> "Loading playlist…"
        total != null && loaded < total -> "$loaded of $total loaded"
        else -> "$loaded loaded…"
    }
