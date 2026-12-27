package dev.aster

import java.net.URI

enum class Mode(val extension: String, val folder: String, val mime: String) {
    Music("mp3", "Music/Aster/", "audio/mpeg"),
    Video("mp4", "Movies/Aster/", "video/mp4"),
}

enum class Stage {
    Queued,
    Skipped,
    Extracting,
    Waiting,
    Downloading,
    Processing,
    Publishing,
    Paused,
    Completed,
    Failed,
    Cancelled;

    val active
        get() = this in Extracting..Publishing
}

fun validUrl(value: String) =
    runCatching {
            val uri = URI(value)
            uri.scheme in listOf("http", "https") &&
                !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null &&
                uri.port in -1..65535 &&
                value.length <= 8192
        }
        .getOrDefault(false)

fun safeName(title: String) =
    title.replace(Regex("""[\\/:*?"<>|\p{C}]"""), "_").take(60).trim(' ', '.').ifBlank { "Aster" }

object DownloadOptions {
    val shared =
        listOf(
            "--sleep-requests",
            "1",
            "--sleep-interval",
            "5",
            "--max-sleep-interval",
            "15",
            "--retries",
            "10",
            "--fragment-retries",
            "10",
            "--retry-sleep",
            "http:exp=5:60",
            "--retry-sleep",
            "fragment:exp=2:30",
            "--yes-playlist",
            "--continue",
            "--part",
            "--no-overwrites",
            "--no-abort-on-error",
            "--abort-on-unavailable-fragments",
            "--embed-thumbnail",
            "--embed-metadata",
            "--convert-thumbnails",
            "jpg",
        )

    fun arguments(mode: Mode, rate: Int) =
        shared +
            when (mode) {
                Mode.Music ->
                    listOf(
                        "-f",
                        "bestaudio/best",
                        "-x",
                        "--audio-format",
                        "mp3",
                        "--audio-quality",
                        "0",
                    )
                Mode.Video ->
                    listOf(
                        "-f",
                        "bestvideo*+bestaudio/best",
                        "--merge-output-format",
                        "mp4",
                        "--remux-video",
                        "mp4",
                    )
            } +
            if (rate > 0) listOf("--limit-rate", rate.toString() + "K") else emptyList()
}

// The generic extractor often uses the filename as ID across unrelated sites.
fun archiveKey(extractor: String, id: String, url: String): String {
    val site = extractor.lowercase()
    return if (site.isBlank() || id.isBlank() || site == "generic") {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        "$site:$id:" + digest.joinToString("") { "%02x".format(it) }
    } else "$site:$id"
}
