package dev.aster

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** One private pipe per process. Only idle interpreters can be checked out again. */
internal class PythonWorkers(private val context: Context) {
    private class Worker(val process: Process) {
        val output = process.inputStream.bufferedReader()
        val input = process.outputStream.bufferedWriter()
        var jobs = 0
    }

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
                "$home/lib:$base/packages/ffmpeg/usr/lib:$base/packages/aria2c/usr/lib",
            )
            put("SSL_CERT_FILE", "$home/etc/tls/cert.pem")
            put("PYTHONHOME", home.path)
            put("HOME", home.path)
            put("TMPDIR", context.cacheDir.path)
            put("PATH", get("PATH").orEmpty() + ":" + bin)
        }
        return Worker(builder.redirectErrorStream(true).start())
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
                while (idle.isNotEmpty() && !idle.last().process.isAlive) idle.removeLast()
                val available =
                    idle.removeLastOrNull()
                        ?: try {
                            start(plugins)
                        } catch (_: IOException) {
                            return null
                        }
                running[task.id] = available
                available
            }
        var reusable = false
        try {
            if (worker.jobs++ == 0 && worker.output.readLine() != "ASTER_READY") {
                if (synchronized(this) { running[task.id] !== worker }) throw IOException("Stopped")
                return null
            }
            val token = UUID.randomUUID().toString()
            val options =
                args +
                    listOf(
                        "--js-runtimes",
                        "quickjs:$bin/libqjs.so",
                        "--ffmpeg-location",
                        "$bin/libffmpeg.so",
                    )
            val job =
                JSONObject()
                    .put("url", task.url)
                    .put("target", task.extension)
                    .put("automatic", (task.quality ?: 0) == 0)
                    .put("args", JSONArray(options))
                    .put("token", token)
            worker.input.apply {
                write(job.toString())
                newLine()
                flush()
            }
            var error = "Download failed"
            while (true) {
                val message = worker.output.readLine() ?: throw IOException(error)
                when (message) {
                    "$token direct",
                    "$token saved" -> {
                        reusable = worker.jobs < 32
                        return message == "$token direct"
                    }
                    "$token error" -> throw IOException(error)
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
                        if ("ERROR:" in message) error = message.takeLast(2048)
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
