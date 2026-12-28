package dev.aster

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PythonWorkersTest {
    private val link = "https://example.org/clip"
    private val preview = Preview("Clip", "", 0, null, listOf(Entry("Clip", link, "clip")), false)

    // Exercise the real pipe handshake with a deterministic interpreter, no network.
    private val script =
        """
        import json, sys, time
        from pathlib import Path
        root = Path(sys.argv[1])
        print("ASTER_READY")
        for line in sys.stdin:
            job = json.loads(line)
            if job.get("prefetch"):
                (root / "started").touch()
                while not (root / "finish").exists():
                    time.sleep(.01)
                print(job["token"], "prepared")
            else:
                print(job["token"], "saved")
        """
            .trimIndent()

    @Test
    fun handsOffInFlightPrefetchAndCancelsUnclaimedWork() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val root = File(app.cacheDir, "pipes").apply { mkdirs() }
        val started = File(root, "started")
        val finish = File(root, "finish")
        val processes = java.util.concurrent.CopyOnWriteArrayList<Process>()
        val pool =
            PythonWorkers(app) {
                ProcessBuilder("python3", "-u", "-c", script, root.path).start().also {
                    processes.add(it)
                }
            }
        fun prepare(result: Deferred<Preview?> = CompletableDeferred(preview)) =
            launch(Dispatchers.IO) {
                pool.prepare(link, "", result) { true }
            }
        suspend fun awaitPrefetch() =
            withTimeout(5000) {
                while (!started.exists()) delay(10)
            }
        try {
            val inspection = CompletableDeferred<Preview?>()
            val first = prepare(inspection)
            withTimeout(5000) {
                while (processes.isEmpty()) delay(10)
            }
            assertFalse(started.exists())
            inspection.complete(preview)
            awaitPrefetch()
            val task = Task(1, link, "Clip", "clip", Mode.Video, "", "test")
            val target = Storage(app.contentResolver).Direct(task, root)
            val download = async(Dispatchers.IO) { pool.execute(task, "", emptyList(), target) {} }
            // A second interpreter would return immediately, without the finish signal.
            assertNull(withTimeoutOrNull(200) { download.await() })
            finish.createNewFile()
            assertEquals(false, withTimeout(5000) { download.await() })
            first.cancelAndJoin()
            val process = processes.single()
            assertTrue(process.isAlive)
            finish.delete()
            started.delete()
            val second = prepare()
            awaitPrefetch()
            second.cancelAndJoin()
            assertTrue(process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(1, processes.size)
        } finally {
            processes.forEach { it.destroyForcibly() }
            root.deleteRecursively()
        }
    }

    @Test
    fun playlistAndRestrictedConnectionWarmWithoutPrefetch() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val root = File(app.cacheDir, "warm").apply { mkdirs() }
        val pool =
            PythonWorkers(app) {
                ProcessBuilder("python3", "-u", "-c", script, root.path).start()
            }
        val task = Task(1, link, "Clip", "clip", Mode.Video, "", "test")
        val target = Storage(app.contentResolver).Direct(task, root)
        File(root, "finish").createNewFile()
        try {
            for (playlist in listOf(true, false)) {
                val result =
                    if (playlist) preview.copy(playlist = true, entries = emptyList()) else preview
                val warm =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        pool.prepare(link, "", CompletableDeferred(result)) {
                            check(!playlist)
                            false
                        }
                    }
                assertEquals(false, pool.execute(task, "", emptyList(), target) {})
                warm.cancelAndJoin()
                assertFalse(File(root, "started").exists())
            }
        } finally {
            pool.release()
            root.deleteRecursively()
        }
    }
}
