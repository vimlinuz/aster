package dev.aster

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, manifest = Config.NONE)
class QueueTest {
    private fun open() =
        Room.databaseBuilder(
                RuntimeEnvironment.getApplication(),
                AsterDatabase::class.java,
                "test.db",
            )
            .allowMainThreadQueries()
            .build()

    private val row = Task(1, "https://example.org/a", "A", "site:a", Mode.Music, "", "playlist")

    @Test
    fun persistsAndContinues() = runBlocking {
        val db = open()
        db.queue()
            .insert(
                listOf(
                    row.copy(stage = Stage.Downloading),
                    row.copy(id = 2, key = "site:b"),
                    row.copy(id = 3, stage = Stage.Paused),
                )
            )
        db.close()
        val reopened = open()
        val queue = reopened.queue()
        queue.recover()
        assertEquals(row, queue.next())
        queue.transition(1, Stage.Failed)
        assertEquals(2L, queue.next()!!.id)
        assertEquals(Stage.Paused, queue.get(3)!!.stage)
        assertFalse(queue.archived(row.key, row.mode, ""))
        queue.update(row)
        assertEquals(row, queue.next())
        reopened.close()
    }

    @Test
    fun archivesSurviveHistoryRemoval() = runBlocking {
        val db = open()
        val queue = db.queue()
        queue.insert(listOf(row))
        queue.complete(row, "content://media/test")
        queue.remove(row)
        assertTrue(queue.archived(row.key, Mode.Music, ""))
        assertFalse(queue.archived(row.key, Mode.Video, ""))
        assertFalse(queue.archived(row.key, Mode.Music, "content://other"))
        queue.clear(Mode.Music)
        assertFalse(queue.archived(row.key, Mode.Music, ""))
        db.close()
    }
}
