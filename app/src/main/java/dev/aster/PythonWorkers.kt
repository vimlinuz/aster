package dev.aster

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

/** One private pipe per process. Only idle interpreters can be checked out again. */
internal class PythonWorkers(
    private val context: Context,
    private val launch: (ProcessBuilder) -> Process = { it.start() },
) {
    private class Worker(val process: Process) {
        val output = process.inputStream.bufferedReader()
        val input = process.outputStream.bufferedWriter()
        var jobs = 0
        private var ready = false

        fun ready(): Boolean {
            if (!ready) ready = output.readLine() == "ASTER_READY"
            return ready
        }

        fun send(job: JSONObject) {
            input.write(job.toString())
            input.newLine()
            input.flush()
        }
    }

    // A preview reserves at most one worker. A matching download takes ownership,
    // even while the interpreter is starting or extracting the format list.
    private class Preparation(val worker: Worker, var link: String?)

    private var standby: Preparation? = null
    private val idle = ArrayDeque<Worker>()
    private val running = mutableMapOf<Long, Worker>()
    private val bin = context.applicationInfo.nativeLibraryDir
    private val base = File(context.noBackupFilesDir, "youtubedl-android")
    private val script by lazy {
        File(context.noBackupFilesDir, "aster_worker.py").also { file ->
            context.assets.open(file.name).use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
        }
    }

    private fun start(plugins: String): Worker {
        val home = File(base, "packages/python/usr")
        val builder =
            ProcessBuilder("$bin/libpython.so", "-u", script.path, "$base/yt-dlp/yt-dlp", plugins)
        builder.environment().apply {
            put(
                "LD_LIBRARY_PATH",
                "${mediaLibraries(base)}:$base/packages/aria2c/usr/lib",
            )
            put("SSL_CERT_FILE", "$home/etc/tls/cert.pem")
            put("PYTHONHOME", home.path)
            put("HOME", home.path)
            put("TMPDIR", context.cacheDir.path)
            put("PATH", get("PATH").orEmpty() + ":" + bin)
        }
        return Worker(launch(builder.redirectErrorStream(true)))
    }

    private fun acquire(plugins: String): Worker {
        while (idle.isNotEmpty() && !idle.last().process.isAlive) idle.removeLast()
        return idle.removeLastOrNull() ?: start(plugins)
    }

    private val runtimeOptions =
        listOf(
            "--js-runtimes",
            "quickjs:$bin/libqjs.so",
            "--ffmpeg-location",
            "$bin/libffmpeg.so",
        )

    suspend fun prepare(
        link: String,
        plugins: String,
        inspection: Deferred<Preview?>,
        allowed: suspend () -> Boolean,
    ) = coroutineScope {
        ensureActive()
        val reservation =
            synchronized(this@PythonWorkers) {
                ensureActive()
                if (running.size >= 3) return@coroutineScope
                standby?.worker?.process?.destroy()
                Preparation(acquire(plugins), link).also { standby = it }
            }
        val worker = reservation.worker
        try {
            val preview = inspection.await() ?: return@coroutineScope
            if (preview.playlist) {
                // The first playlist child has a different URL from the pasted link.
                synchronized(this@PythonWorkers) { reservation.link = null }
            } else if (preview.entries.singleOrNull()?.url == link && allowed()) {
                // Cancellation must be able to destroy a blocked reader. Once claimed,
                // the download owns the pipe and waits for this one lookup to finish.
                val fetch = async {
                    synchronized(worker) {
                        if (synchronized(this@PythonWorkers) { standby === reservation }) {
                            try {
                                prefetch(worker, link)
                            } catch (error: IOException) {
                                // Closing a cancelled worker unblocks readLine with EOF.
                                ensureActive()
                                throw error
                            }
                        }
                    }
                }
                withTimeoutOrNull(30_000) { fetch.await() } ?: return@coroutineScope
            }
            delay(120_000)
        } finally {
            synchronized(this@PythonWorkers) {
                if (standby === reservation) {
                    standby = null
                    worker.process.destroy()
                }
            }
        }
    }

    private fun prefetch(worker: Worker, link: String) {
        if (!worker.ready()) throw IOException("Interpreter failed to start")
        val token = UUID.randomUUID().toString()
        worker.send(
            JSONObject()
                .put("url", link)
                .put("token", token)
                .put("prefetch", true)
                .put("args", JSONArray(runtimeOptions))
        )
        while (true) {
            val line = worker.output.readLine() ?: throw IOException("Interpreter stopped")
            if (line == "$token prepared" || line == "$token error") return
        }
    }

    @Synchronized
    fun stop(id: Long) {
        running.remove(id)?.process?.destroy()
    }

    @Synchronized
    fun release() {
        idle.forEach { it.process.destroy() }
        idle.clear()
    }

    // Null indicates that the runtime could not start. Never replay a submitted job
    // through the CLI on cancellation or a download error.
    fun execute(
        task: Task,
        plugins: String,
        args: List<String>,
        target: Storage.Direct,
        line: (String) -> Unit,
    ): Boolean? {
        val worker =
            synchronized(this) {
                val prepared = standby?.takeIf { it.link == null || it.link == task.url }?.worker
                if (prepared != null) standby = null
                val available =
                    try {
                        prepared?.takeIf { it.process.isAlive } ?: acquire(plugins)
                    } catch (_: IOException) {
                        return null
                    }
                running[task.id] = available
                available
            }
        var reusable = false
        try {
            if (!synchronized(worker) { worker.process.isAlive && worker.ready() }) {
                if (synchronized(this) { running[task.id] !== worker }) throw IOException("Stopped")
                return null
            }
            val token = UUID.randomUUID().toString()
            worker.jobs++
            val options = args + runtimeOptions
            val job =
                JSONObject()
                    .put("url", task.url)
                    .put("target", task.extension)
                    .put("automatic", (task.quality ?: 0) == 0)
                    .put("args", JSONArray(options))
                    .put("token", token)
            worker.send(job)
            var error = DownloadFailure.Unknown
            while (true) {
                val message = worker.output.readLine() ?: throw DownloadException(error)
                when (message) {
                    "$token direct",
                    "$token saved" -> {
                        reusable = worker.jobs < 32
                        return message == "$token direct"
                    }
                    "$token error" -> throw DownloadException(error)
                    else -> {
                        if (message.startsWith("$token destination ")) {
                            val path =
                                target
                                    .reserve(message.substringAfter("$token destination "))
                                    ?.path
                                    .orEmpty()
                            worker.input.apply {
                                write(JSONObject.quote(path))
                                newLine()
                                flush()
                            }
                            continue
                        }
                        if ("ERROR:" in message) error = error.withWorkerError(message)
                        line(message)
                    }
                }
            }
        } finally {
            synchronized(this) {
                val owned = running.remove(task.id) === worker
                if (owned && reusable && idle.size < 3 && worker.process.isAlive)
                    idle.addLast(worker)
                else worker.process.destroy()
            }
        }
    }
}
