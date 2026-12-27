package dev.aster

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.security.MessageDigest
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
)

data class Progress(val stage: Stage, val percent: Int = -1, val detail: String = "")

interface Engine {
    fun inspect(url: String): Preview

    fun download(task: Task, directory: File, rate: Int, progress: (Progress) -> Unit): File

    fun stop(id: Long)
}

class YtDlpEngine(private val context: Context) : Engine {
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
        val builder =
            ProcessBuilder(context.applicationInfo.nativeLibraryDir + "/libffmpeg.so", "-version")
        builder.environment()["LD_LIBRARY_PATH"] =
            context.noBackupFilesDir.path + "/youtubedl-android/packages/ffmpeg/usr/lib"
        val ff =
            builder.redirectErrorStream(true).start().inputStream.bufferedReader().use {
                it.readText()
            }
        return "yt-dlp $yt\nFFmpeg " +
            (Regex("ffmpeg version (\\S+)").find(ff)?.groupValues?.get(1) ?: "unknown")
    }

    override fun inspect(url: String): Preview {
        require(validUrl(url))
        youtubePreview(url)?.let {
            return it
        }
        initialized
        val request =
            YoutubeDLRequest(url)
                .addCommands(
                    listOf(
                        "--flat-playlist",
                        "--yes-playlist",
                        "--dump-single-json",
                        "--ignore-errors",
                    )
                )
        val root = JSONObject(YoutubeDL.execute(request, null, false).out)
        val items = root.optJSONArray("entries")
        val entries =
            List(items?.length() ?: 1) { index ->
                val item = if (items == null) root else items.optJSONObject(index) ?: JSONObject()
                val link =
                    if (items == null) url
                    else
                        listOf(item.optString("webpage_url"), item.optString("url"))
                            .firstOrNull(::validUrl)
                            .orEmpty()
                val extractor = item.optString("ie_key").ifBlank { item.optString("extractor_key") }
                val id = item.optString("id")
                Entry(
                    item.optString("title").ifBlank { "Item ${index + 1}" },
                    link,
                    archiveKey(extractor, id, link),
                    item.cover(),
                    item.optLong("duration"),
                )
            }
        require(entries.isNotEmpty())
        return Preview(
            root.optString("title"),
            root.optString("uploader"),
            root.optLong("duration"),
            root.cover() ?: entries.first().thumbnail,
            entries,
            items != null,
        )
    }

    override fun stop(id: Long) {
        YoutubeDL.destroyProcessById("aster-$id")
    }

    override fun download(
        task: Task,
        directory: File,
        rate: Int,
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
        val request =
            YoutubeDLRequest(task.url)
                .addCommands(
                    DownloadOptions.arguments(
                        task.mode,
                        rate,
                        task.extension,
                        task.quality ?: 0,
                        task.embed != false,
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
                )
        val response =
            YoutubeDL.execute(request, "aster-${task.id}", false) { _, _, line ->
                parseProgress(line)?.let(progress)
            }
        check(response.exitCode == 0)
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
        line.contains("Sleeping") -> Progress(Stage.Waiting)
        line.startsWith("[download]") -> Progress(Stage.Downloading)
        line.startsWith("[Merger]") -> Progress(Stage.Processing, detail = "Merging")
        Regex("""^\[(ExtractAudio|Metadata|EmbedThumbnail|VideoRemuxer|ThumbnailsConvertor)]""")
            .containsMatchIn(line) -> Progress(Stage.Processing)
        else -> null
    }
}

private fun JSONObject.cover(): String? {
    val images = optJSONArray("thumbnails")
    return optString("thumbnail")
        .ifBlank { images?.optJSONObject(images.length() - 1)?.optString("url").orEmpty() }
        .takeIf { validUrl(it) && it.startsWith("https://") }
}
