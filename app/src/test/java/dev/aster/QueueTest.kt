package dev.aster

import androidx.paging.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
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
        AsterDatabase.builder(RuntimeEnvironment.getApplication(), "test.db")
            .allowMainThreadQueries()
            .build()

    private val row = Task(1, "https://example.org/a", "A", "site:a", Mode.Music, "", "playlist")

    @Test
    @Config(application = Aster::class)
    fun pickerFirstPageWaitsForCommittedRows() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as Aster
        val model = AsterModel(app)
        val session = model.selection.value.session
        val link = "https://example.org/playlist"
        model.url.value = link
        val entries = List(8) { Entry("Scene $it", "$link/$it", "clip$it") }
        val source = Preview("Field Notes", "Studio", 0, null, entries, true)
        val updates = Channel<List<String>>(Channel.UNLIMITED)
        val presenter =
            object : PagingDataPresenter<PickerRow>(coroutineContext.minusKey(Job)) {
                override suspend fun presentPagingDataEvent(event: PagingDataEvent<PickerRow>) {
                    updates.send(snapshot().items.map { it.entry.title })
                }
            }
        val collect =
            launch(start = CoroutineStart.UNDISPATCHED) {
                model.pickerPages(session, "").collectLatest { presenter.collectFrom(it) }
            }
        try {
            // The picker can be mounted well before the extractor delivers its first batch.
            app.picker.await()
            assertNull(withTimeoutOrNull(500) { updates.receive() })
            assertTrue(model.selectVideos(link, source))
            assertEquals(entries.map { it.title }, withTimeout(5000) { updates.receive() })
            assertEquals(8, model.selection.value.count)
        } finally {
            collect.cancelAndJoin()
        }
    }

    @Test
    fun historyInvalidationTracksCompletedRows() = runBlocking {
        val db = open()
        val queue = db.queue()
        try {
            queue.insert(List(1000) { row.copy(id = it + 1L, stage = Stage.Completed) })
            val active = row.copy(id = 1001, stage = Stage.Downloading)
            queue.insert(listOf(active, active.copy(id = 1002)))
            suspend fun loaded(filter: DownloadFilter): PagingSource<Int, Task> {
                val source = queue.pages(filter)
                val page =
                    source.load(PagingSource.LoadParams.Refresh(null, 48, true))
                        as PagingSource.LoadResult.Page
                assertEquals(48, page.data.size)
                return source
            }
            suspend fun expectChange(
                filter: DownloadFilter = DownloadFilter.Completed,
                change: suspend () -> Unit,
            ) {
                val source = loaded(filter)
                val invalidated = CompletableDeferred<Unit>()
                source.registerInvalidatedCallback { invalidated.complete(Unit) }
                change()
                withTimeout(5000) { invalidated.await() }
            }
            // Wait for Downloads to receive each Task invalidation before checking History.
            val history = loaded(DownloadFilter.Completed)
            suspend fun activeWrite(write: suspend () -> Unit) {
                expectChange(DownloadFilter.All, write)
                assertFalse(history.invalid)
            }
            activeWrite { queue.transition(active.id, Stage.Downloading, "1 MB/s", 41) }
            activeWrite { queue.transition(active.id, Stage.Downloading, "2 MB/s", 41) }
            activeWrite { queue.pauseAll() }
            activeWrite { queue.resumeAll() }
            activeWrite { queue.transition(active.id, Stage.Processing) }
            expectChange { queue.complete(active, "content://test/1") }
            val renamed = queue.get(active.id)!!.copy(title = "Renamed")
            expectChange { queue.update(renamed) }
            expectChange { queue.remove(renamed) }
            expectChange { queue.insert(listOf(renamed)) }
            expectChange { queue.update(active) }
            expectChange { queue.clearHistory() }
        } finally {
            db.close()
        }
    }

    @Test
    @Config(application = Aster::class)
    fun pickerStopsWaitingForEmptyOrReplacedPlaylists() = runBlocking {
        val model = AsterModel(RuntimeEnvironment.getApplication())
        val session = model.selection.value.session
        val old =
            async(start = CoroutineStart.UNDISPATCHED) {
                model.pickerPages(session, "").firstOrNull()
            }
        val next = PlaylistSelection()
        model.selection.value = next
        assertNull(withTimeout(5000) { old.await() })
        model.selection.value = next.copy(complete = true)
        withTimeout(5000) { model.pickerPages(next.session, "").first() }
        Unit
    }

    @Test
    fun pickerSearchAndQueueStayWindowedAndPreserveOrder() = runBlocking {
        val db = open()
        val temp = PickerDatabase.open(RuntimeEnvironment.getApplication())
        val picker = temp.picker()
        val queue = db.queue()
        try {
            var snapshot = PlaylistSelection()
            val session = snapshot.session
            for (block in (0 until 5000).chunked(96)) {
                val rows = block.map { index ->
                    val title = if (index % 20 == 0) "ÉCHO %_ $index" else "Song $index"
                    PickerRow(
                        session,
                        index,
                        Entry(title, if (index == 0) "" else row.url, "id$index"),
                    )
                }
                picker.insert(rows)
                snapshot = snapshot.append(rows)
            }
            assertEquals(4999, snapshot.count)
            val window =
                picker.pages(session).load(PagingSource.LoadParams.Refresh(4500, 48, true))
                    as PagingSource.LoadResult.Page
            assertEquals(48, window.data.size)
            assertEquals(4500, window.data.first().position)
            val query = "écho %_"
            val results =
                picker.search(session, query).load(PagingSource.LoadParams.Refresh(null, 24, true))
                    as PagingSource.LoadResult.Page
            assertEquals(250, results.data.size + results.itemsAfter)
            val matched = picker.matches(session, query, snapshot.loaded)
            assertEquals(249, matched.size)
            val cleared =
                snapshot.change(PickAction.Clear, picker.matches(session, "", snapshot.loaded))
            val chosen = cleared.change(PickAction.Invert, matched)
            assertEquals(249, chosen.count)
            assertEquals(4999, snapshot.count)
            val parent = row.copy(stage = Stage.Listed, cursor = chosen.count)
            picker.enqueueSelection(queue, parent, chosen)
            assertEquals("id20", queue.get(2)!!.key)
            assertEquals("id4980", queue.get(250)!!.key)
            assertEquals(249, queue.stats(1).first().single().queued)
            assertTrue(queue.stats(2).first().isEmpty())
            picker.discard(session)
            assertTrue(picker.matches(session, "", 5000).isEmpty())
            val failed = runCatching {
                picker.enqueueSelection(queue, parent.copy(id = 251), chosen)
            }
            assertTrue(failed.isFailure)
            assertNull(queue.get(251))
        } finally {
            temp.close()
            db.close()
        }
    }

    @Test
    fun playlistSectionsMatchCountsAndOnlyRestartTheirOwnChildren() = runBlocking {
        val db = open()
        val q = db.queue()
        val stages =
            listOf(
                Stage.Extracting,
                Stage.Waiting,
                Stage.Downloading,
                Stage.Processing,
                Stage.Publishing,
                Stage.Queued,
                Stage.Completed,
                Stage.Failed,
                Stage.Paused,
                Stage.Skipped,
                Stage.Cancelled,
            )
        q.insert(
            listOf(
                row.copy(cursor = 11, stage = Stage.Failed),
                row.copy(id = 20, stage = Stage.Failed, parentId = 19, batch = "other"),
            ) + stages.mapIndexed { i, stage -> row.copy(id = i + 2L, parentId = 1, stage = stage) }
        )
        val stats = q.stats().first().single()
        assertEquals(6, stats.pending)
        assertEquals(5, stats.downloading)
        val visible =
            PlaylistSection.entries.flatMap { section ->
                val result =
                    q.children(1, section.stages)
                        .load(PagingSource.LoadParams.Refresh(null, 24, true))
                val tasks = (result as PagingSource.LoadResult.Page).data
                assertEquals(section.count(stats), tasks.size)
                assertTrue(tasks.all { it.parentId == 1L })
                tasks.map { it.stage }
            }
        assertEquals(stages, visible)
        q.restartChildren(1, Stage.Failed)
        assertEquals(2, q.stats().first().single().queued)
        assertEquals(Stage.Failed, q.get(1)!!.stage)
        assertEquals(Stage.Failed, q.get(20)!!.stage)
        q.restartChildren(1, Stage.Paused)
        assertEquals(3, q.stats().first().single().queued)
        db.close()
    }

    @Test
    fun reservationsSerializeDuplicatesAndSurvivePauseResume() = runBlocking {
        val db = open()
        val queue = db.queue()
        queue.insert(listOf(row, row.copy(id = 2), row.copy(id = 3, key = "site:b")))
        assertEquals(row, queue.nextAvailable(emptyList()))
        queue.transition(1, Stage.Downloading)
        assertEquals(3L, queue.nextAvailable(listOf(1))!!.id)
        queue.transition(1, Stage.Paused)
        queue.resumeAll()
        assertNull(queue.nextAvailable(listOf(1, 3)))
        queue.complete(row, "content://saved")
        assertEquals(2L, queue.nextAvailable(listOf(3))!!.id)
        assertTrue(queue.archived(row.key, row.mode, row.destination))
        db.close()
    }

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

    @Test
    fun upgradesExistingQueueAndKeepsChoices() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        context.openOrCreateDatabase("legacy.db", 0, null).use { db ->
            db.execSQL(
                "CREATE TABLE Task (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, url TEXT NOT NULL, title TEXT NOT NULL, key TEXT NOT NULL, mode TEXT NOT NULL, destination TEXT NOT NULL, batch TEXT NOT NULL, stage TEXT NOT NULL, detail TEXT NOT NULL, percent INTEGER NOT NULL, uri TEXT, repeat INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE Archive (key TEXT NOT NULL, mode TEXT NOT NULL, destination TEXT NOT NULL, PRIMARY KEY(key,mode,destination))"
            )
            db.execSQL(
                "INSERT INTO Task VALUES (1,'https://example.org/a','A','site:a','Music','','playlist','Queued','',-1,NULL,0)"
            )
            db.execSQL(
                "INSERT INTO Task VALUES (3,'https://example.org/a','A','site:a','Music','','playlist','Completed','',100,NULL,0)"
            )
            db.version = 1
        }
        val db = AsterDatabase.builder(context, "legacy.db").allowMainThreadQueries().build()
        val queue = db.queue()
        assertEquals(row, queue.next())
        val configured =
            row.copy(
                id = 2,
                format = "m4a",
                quality = 192,
                metadata = MetadataOption.Album.bit,
                subfolder = "Test",
            )
        queue.insert(listOf(configured))
        queue.pauseAll()
        assertNull(queue.next())
        queue.resumeAll()
        val history = queue.historyPages()
        val page =
            history.load(PagingSource.LoadParams.Refresh(null, 48, true))
                as PagingSource.LoadResult.Page
        assertEquals(3L, page.data.single().id)
        val invalidated = CompletableDeferred<Unit>()
        history.registerInvalidatedCallback { invalidated.complete(Unit) }
        queue.complete(row, "content://media/test")
        withTimeout(5000) { invalidated.await() }
        queue.clearHistory()
        assertEquals(configured, queue.next())
        assertTrue(queue.archived(row.key, row.mode, ""))
        db.close()
    }

    @Test
    fun downloadTabsPreservePriorityAndBatchPosition() = runBlocking {
        val rows =
            listOf(
                row.copy(stage = Stage.Completed),
                row.copy(id = 2, stage = Stage.Paused),
                row.copy(id = 3, stage = Stage.Failed, batch = "other"),
                row.copy(id = 4),
                row.copy(id = 5, stage = Stage.Downloading),
            )
        val db = open()
        val queue = db.queue()
        queue.insert(rows)
        suspend fun ids(filter: DownloadFilter): List<Long> {
            val result = queue.pages(filter).load(PagingSource.LoadParams.Refresh(null, 48, true))
            return (result as PagingSource.LoadResult.Page).data.map { it.id }
        }
        assertEquals(listOf(5L, 4L, 1L, 2L, 3L), ids(DownloadFilter.All))
        assertEquals(listOf(5L, 4L, 2L), ids(DownloadFilter.Active))
        assertEquals(listOf(1L), ids(DownloadFilter.Completed))
        assertEquals(listOf(3L), ids(DownloadFilter.Failed))
        val status = queue.observeStatus().first()
        assertEquals("Item 4 of 4", status.batchLabel)
        assertTrue(status.running && status.queued && status.paused)
        db.close()
    }

    @Test
    fun homeObservesOnlyRunningTransfers() = runBlocking {
        val db = open()
        val queue = db.queue()
        queue.insert(listOf(row, row.copy(id = 2, stage = Stage.Downloading)))
        assertEquals(2L, queue.observeActive().first()?.id)
        queue.pauseAll()
        assertNull(queue.observeActive().first())
        db.close()
    }

    @Test
    fun scrollWindowEvictsAndRestoresPages() = runBlocking {
        val db = open()
        val queue = db.queue()
        queue.insert(List(5000) { row.copy(id = it + 1L, stage = Stage.Completed) })
        val updates = Channel<Unit>(Channel.CONFLATED)
        val presenter =
            object : PagingDataPresenter<Task>(coroutineContext.minusKey(Job)) {
                override suspend fun presentPagingDataEvent(event: PagingDataEvent<Task>) {
                    updates.trySend(Unit)
                }
            }
        val collect = launch {
            Pager(downloadWindow) { queue.pages(DownloadFilter.All) }
                .flow
                .collectLatest { presenter.collectFrom(it) }
        }
        try {
            withTimeout(15000) {
                updates.receive()
                assertEquals(5000, presenter.size)
                assertEquals(downloadWindow.initialLoadSize, presenter.snapshot().items.size)
                suspend fun visit(index: Int) {
                    while (presenter[index] == null) updates.receive()
                    assertEquals(index + 1L, presenter.peek(index)?.id)
                }
                for (i in 0..300 step 6) visit(i)
                assertNull(presenter.peek(0))
                assertTrue(presenter.snapshot().items.size <= downloadWindow.maxSize)
                for (i in 300 downTo 0 step 6) visit(i)
                assertNull(presenter.peek(300))
                visit(4500)
                assertNull(presenter.peek(0))
                visit(0)
                assertNull(presenter.peek(4500))
                assertTrue(presenter.snapshot().items.size <= downloadWindow.maxSize)
            }
        } finally {
            collect.cancelAndJoin()
            db.close()
        }
    }

    @Test
    fun discoverySurvivesRestartAndRejectsStaleWrites() = runBlocking {
        val db = open()
        val q = db.queue()
        q.addPlaylist(
            row.copy(cursor = 0, subfolder = "Mix", metadata = MetadataOption.Json.bit),
            emptyList(),
        )
        val parent = requireNotNull(q.nextPlaylist())
        assertNull(q.next())
        val first = Entry("Song", "https://example.org/song", "site:song")
        q.mark(parent.id, Stage.Queued, Stage.Discovering)
        assertTrue(q.append(parent, 0, listOf(first)))
        assertFalse(q.append(parent, 0, listOf(first)))
        val song = requireNotNull(q.next())
        assertEquals("001 Song", song.title)
        assertEquals(MetadataOption.Json.bit, song.downloadMetadata)
        assertEquals(parent.id, song.parentId)
        q.complete(song, "content://song")
        assertNull(q.next())
        assertTrue(q.observeStatus().first().running)
        q.recover()
        assertEquals(1, q.nextPlaylist()?.cursor)
        q.mark(parent.id, Stage.Queued, Stage.Discovering)
        q.pauseBatch(parent.batch)
        assertFalse(q.append(parent, 1, listOf(first)))
        q.restartBatch(parent.batch, Stage.Paused)
        q.mark(parent.id, Stage.Queued, Stage.Discovering)
        assertTrue(q.append(parent, 1, listOf(first.copy(title = "Two"))))
        val page = q.pages(DownloadFilter.All).load(PagingSource.LoadParams.Refresh(null, 48, true))
        assertEquals(parent.id, (page as PagingSource.LoadResult.Page).data.single().id)
        q.cancelBatch(parent.batch)
        assertNull(q.next())
        assertFalse(q.append(parent, 2, listOf(first)))
        assertEquals(1, q.stats().first().single().done)
        assertEquals(1, q.stats().first().single().cancelled)
        q.clearHistory()
        assertNull(q.get(parent.id))
        db.close()
    }

    @Test
    fun removePlaylistPreservesFilesHistoryAndOtherGroups() = runBlocking {
        val db = open()
        val q = db.queue()
        val parent = row.copy(cursor = 3, stage = Stage.Listed)
        val song = row.copy(id = 2, parentId = 1)
        val remaining = song.copy(id = 3, key = "other")
        val other = parent.copy(id = 5, batch = "another", cursor = 0, stage = Stage.Cancelled)
        q.insert(listOf(parent, song, remaining, song.copy(id = 4, stage = Stage.Skipped), other))
        q.complete(song, "content://saved")
        assertNull(q.removePlaylist(1))
        q.transition(3, Stage.Publishing)
        assertNull(q.removePlaylist(1))
        q.update(remaining.copy(stage = Stage.Paused))
        assertNull(q.removePlaylist(1))
        q.cancelBatch(parent.batch)
        assertEquals(setOf(3L, 4L), q.removePlaylist(1)?.toSet())
        assertNull(q.get(3))
        assertNull(q.get(4))
        assertEquals(other, q.get(5))
        assertTrue(q.archived(song.key, song.mode, song.destination))
        assertTrue(q.stats().first().isEmpty())
        suspend fun rows(filter: DownloadFilter): List<Task> {
            val loaded = q.pages(filter).load(PagingSource.LoadParams.Refresh(null, 48, true))
            return (loaded as PagingSource.LoadResult.Page).data
        }
        assertEquals(listOf(other), rows(DownloadFilter.All))
        assertEquals("content://saved", rows(DownloadFilter.Completed).single().uri)
        assertEquals(emptyList<Long>(), q.removePlaylist(5))
        assertNull(q.get(5))
        q.clearHistory()
        assertNull(q.get(1))
        db.close()
    }
}
