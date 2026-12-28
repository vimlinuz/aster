package dev.aster

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Deferred
import org.json.JSONObject

data class Entry(
    val title: String,
    val url: String,
    val key: String,
    val thumbnail: String? = null,
    val duration: Long = 0,
)

data class Preview(
    val title: String,
    val creator: String,
    val duration: Long,
    val thumbnail: String?,
    val entries: List<Entry>,
    val playlist: Boolean,
    val total: Int? = null,
) {
    val summary
        get() = playlist && entries.isEmpty()

    val itemLabel
        get() = if (!summary) "${entries.size} items" else total?.let { "$it items" } ?: "Playlist"
}

data class Progress(val stage: Stage, val percent: Int = -1, val detail: String = "")

interface Engine {
    fun inspect(url: String): Preview

    fun download(
        task: Task,
        directory: File,
        rate: Int,
        fragments: Int,
        target: Storage.Direct,
        progress: (Progress) -> Unit,
    ): File

    fun stop(id: Long)
}

internal fun mediaLibraries(base: File) =
    "$base/packages/python/usr/lib:$base/packages/ffmpeg/usr/lib"

class YtDlpEngine(private val context: Context) : Engine {
    private val workers = PythonWorkers(context)

    suspend fun prepare(
        link: String,
        inspection: Deferred<Preview?>,
        allowed: suspend () -> Boolean,
    ) {
        mediaTools
        workers.prepare(link, pipeline[1], inspection, allowed)
    }

    fun releaseWorkers() = workers.release()

    private val previews = android.util.LruCache<String, Pair<Long, Preview>>(24)
    private val initialized by lazy {
        // The wrapper only extracts yt-dlp on first install. Refresh old copies on upgrade.
        val engine = File(context.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp")
        if (engine.exists()) {
            val hash =
                MessageDigest.getInstance("SHA-256").digest(engine.readBytes()).joinToString("") {
                    "%02x".format(it)
                }
            if (hash != BuildConfig.ENGINE_SHA256) check(engine.delete())
        }
        YoutubeDL.init(context)
    }

    private val mediaTools by lazy {
        initialized
        FFmpeg.init(context)
    }

    private val pipeline by lazy {
        val plugins = File(context.noBackupFilesDir, "pipeline-plugins")
        val module = File(plugins, "aster/yt_dlp_plugins/postprocessor/aster_pipeline.py")
        module.parentFile!!.mkdirs()
        context.assets.open("aster_pipeline.py").use { source ->
            module.outputStream().use { source.copyTo(it) }
        }
        listOf(
            "--plugin-dirs",
            plugins.absolutePath,
            "--use-postprocessor",
            "AsterPipeline:when=before_dl",
        )
    }

    internal fun tool(binary: String, args: List<String>): ProcessBuilder {
        mediaTools
        val builder =
            ProcessBuilder(
                listOf(context.applicationInfo.nativeLibraryDir + "/lib$binary.so") + args
            )
        builder.environment()["LD_LIBRARY_PATH"] =
            mediaLibraries(File(context.noBackupFilesDir, "youtubedl-android"))
        // The packaged Media NDK stub cannot create encoders. Load Android’s implementation
        // and its matching liblzma before the bundled libraries for hardware encoding only.
        if ("h264_mediacodec" in args) {
            val system = if (android.os.Process.is64Bit()) "/system/lib64" else "/system/lib"
            val ndk = File(system, "libmediandk.so")
            val lzma = File(system, "liblzma.so")
            if (ndk.isFile)
                builder.environment()["LD_PRELOAD"] =
                    listOf(lzma, ndk).filter { it.isFile }.joinToString(":")
        }
        return builder.redirectErrorStream(true)
    }

    fun versions(): String {
        mediaTools
        val yt =
            YoutubeDL.execute(
                    YoutubeDLRequest(emptyList()).addOption("--version"),
                    "version",
                    false,
                )
                .out
                .trim()
        val builder = tool("ffmpeg", listOf("-version"))
        val ff =
            builder.redirectErrorStream(true).start().inputStream.bufferedReader().use {
                it.readText()
            }
        return "yt-dlp $yt\nFFmpeg " +
            (Regex("ffmpeg version (\\S+)").find(ff)?.groupValues?.get(1) ?: "unknown")
    }

    override fun inspect(url: String): Preview {
        val cached = previews.get(url)
        if (cached != null && android.os.SystemClock.elapsedRealtime() < cached.first)
            return cached.second
        return preview(url, false).also {
            previews.put(url, (android.os.SystemClock.elapsedRealtime() + 120_000) to it)
        }
    }

    fun preview(url: String, enumerate: Boolean, processId: String? = null): Preview {
        require(validUrl(url))
        if (!enumerate) {
            youtubePlaylist(url)?.let {
                return it
            }
            youtubePreview(url)?.let {
                return it
            }
        }
        initialized
        val request =
            YoutubeDLRequest(url)
                .addCommands(listOf("--flat-playlist", "--yes-playlist", "--dump-single-json"))
        // An empty slice asks the extractor for playlist metadata without iterating its entries.
        if (!enumerate) request.addOption("--playlist-items", "1:0")
        return parsePreview(
            url,
            JSONObject(YoutubeDL.execute(request, processId, false).out),
            enumerate,
        )
    }

    fun discover(parent: Task, emit: (List<Entry>) -> Boolean) =
        streamEntries(parent.url, requireNotNull(parent.cursor), "aster-${parent.id}", emit)

    fun streamEntries(url: String, offset: Int, tag: String, emit: (List<Entry>) -> Boolean) {
        require(validUrl(url))
        initialized
        val request =
            YoutubeDLRequest(url)
                .addCommands(
                    pipeline +
                        listOf(
                            "--flat-playlist",
                            "--yes-playlist",
                            "--lazy-playlist",
                            "--playlist-start",
                            (offset + 1).toString(),
                            "--print",
                            "%(.{id,title,url,webpage_url,ie_key,extractor_key,thumbnail,thumbnails,duration,playlist_index})j",
                        )
                )
        // The wrapper delivers each stdout line on a reader thread. Never throw out of that
        // callback: the process could block on a full pipe before execute() joins the reader.
        var failure: Exception? = null
        val buffer = mutableListOf<Entry>()
        var count = 0
        fun flush() {
            if (buffer.isNotEmpty()) {
                check(emit(buffer.toList()))
                buffer.clear()
            }
        }
        val result =
            YoutubeDL.execute(request, tag, false) { _, _, line ->
                if (failure == null && line.isNotBlank())
                    try {
                        val item = JSONObject(line)
                        check(item.optInt("playlist_index") > 0)
                        buffer += item.asEntry(offset + count)
                        count++
                        if (count == 1 || buffer.size >= 20) flush()
                    } catch (e: Exception) {
                        failure = e
                    }
            }
        failure?.let { throw it }
        flush()
        check(result.exitCode == 0 && offset + count > 0)
    }

    override fun stop(id: Long) {
        workers.stop(id)
        YoutubeDL.destroyProcessById("aster-$id")
    }

    override fun download(
        task: Task,
        directory: File,
        rate: Int,
        fragments: Int,
        target: Storage.Direct,
        progress: (Progress) -> Unit,
    ): File {
        require(validUrl(task.url))
        mediaTools
        check(directory.isDirectory || directory.mkdirs())
        val original = task.extension == "original"
        fun outputs() =
            if (original) listOf("m4a", "webm", "mp3", "opus").map { File(directory, "media.$it") }
            else listOf(File(directory, "media." + task.extension))
        val ready = File(directory, "ready")
        if (ready.exists())
            outputs()
                .singleOrNull { it.length() > 0 }
                ?.let {
                    return it
                }
        // A previous interrupted postprocessor may have left a final-looking file.
        outputs().filter { it.exists() }.forEach { check(it.delete()) }
        val args =
            DownloadOptions.arguments(
                task.mode,
                rate,
                task.extension,
                task.quality ?: 0,
                task.embed != false,
                fragments,
            ) +
                listOf(
                    "--no-playlist",
                    "--playlist-items",
                    "1",
                    "--newline",
                    "--no-colors",
                    "-o",
                    File(directory, "media.%(ext)s").path,
                )
        fun onLine(line: String) {
            parseProgress(line)?.let(progress)
        }
        val direct = workers.execute(task, pipeline[1], args, target, ::onLine)
        if (direct == true) return requireNotNull(target.file).also { check(it.length() > 0) }
        if (direct == null) {
            val request = YoutubeDLRequest(task.url).addCommands(pipeline + args)
            val response =
                YoutubeDL.execute(request, "aster-${task.id}", false) { _, _, line -> onLine(line) }
            check(response.exitCode == 0)
        }
        val result = outputs().single { it.length() > 0 }
        ready.createNewFile()
        return result
    }
}

private val transfer = Regex("""\[download] +([\d.]+)%.*? at +([\d.]+\w+/s) ETA ([\d:]+)""")

fun parseProgress(line: String): Progress? {
    val values = transfer.find(line)?.groupValues
    return when {
        values != null ->
            Progress(
                Stage.Downloading,
                values[1].toDouble().toInt(),
                "${values[2]} · ETA ${values[3]}",
            )
        line == "[AsterPipeline] Aster: prepared" ->
            Progress(Stage.Waiting, detail = "Ready to download")
        line == "[AsterPipeline] Aster: transferring" -> Progress(Stage.Downloading)
        line == "[AsterPipeline] Aster: rate limited" ->
            Progress(Stage.Waiting, detail = "Site rate limit · waiting to retry")
        line == "[_Process] Aster: processing" -> Progress(Stage.Processing)
        line.contains("Sleeping") -> Progress(Stage.Waiting)
        line.startsWith("[download]") -> Progress(Stage.Downloading)
        line.startsWith("[Merger]") -> Progress(Stage.Processing, detail = "Merging")
        line.startsWith("[ExtractAudio]") -> Progress(Stage.Processing, detail = "Converting audio")
        line.startsWith("[VideoRemuxer]") -> Progress(Stage.Processing, detail = "Remuxing video")
        line.startsWith("[Metadata]") -> Progress(Stage.Processing, detail = "Writing tags")
        line.startsWith("[EmbedThumbnail]") ->
            Progress(Stage.Processing, detail = "Adding cover art")
        else -> null
    }
}

private fun JSONObject.cover(): String? {
    val images = optJSONArray("thumbnails")
    return optString("thumbnail")
        .ifBlank { images?.optJSONObject(images.length() - 1)?.optString("url").orEmpty() }
        .takeIf { validUrl(it) && it.startsWith("https://") }
}

internal fun parsePreview(url: String, root: JSONObject, enumerate: Boolean): Preview {
    val items = root.optJSONArray("entries")
    val entries =
        when {
            items == null -> listOf(root.asEntry(0, url))
            !enumerate -> emptyList()
            else ->
                List(items.length()) { i -> (items.optJSONObject(i) ?: JSONObject()).asEntry(i) }
        }
    if (enumerate) require(items != null && entries.any { validUrl(it.url) })
    return Preview(
        root.optString("title").ifBlank { "Playlist" },
        root.optString("uploader").ifBlank { root.optString("channel") },
        root.optLong("duration"),
        root.cover() ?: entries.firstOrNull()?.thumbnail,
        entries,
        items != null,
        root.optInt("playlist_count").takeIf { it > 0 },
    )
}

private fun JSONObject.asEntry(index: Int, source: String? = null): Entry {
    val link =
        source
            ?: listOf(optString("webpage_url"), optString("url")).firstOrNull(::validUrl).orEmpty()
    val extractor = optString("ie_key").ifBlank { optString("extractor_key") }
    return Entry(
        optString("title").ifBlank { "Item ${index+1}" },
        link,
        archiveKey(extractor, optString("id"), link),
        cover(),
        optLong("duration"),
    )
}
