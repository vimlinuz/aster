package dev.aster

import java.net.URI

enum class Mode(val extension: String, val folder: String, val mime: String) {
    Music("mp3", "Music/Aster/", "audio/mpeg"),
    Video("mp4", "Movies/Aster/", "video/mp4");

    // Keep extension as the legacy fallback for tasks saved before format selection.
    val defaultFormat
        get() = if (this == Music) "original" else extension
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
    Cancelled,
    Discovering,
    Listed,
    Archived;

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

data class TransferPolicy(val workers: Int, val fragments: Int)

fun transferPolicy(kbps: Int, thermal: Int, capped: Boolean): TransferPolicy {
    // Android reports zero when it has no downstream estimate.
    val policy =
        when {
            thermal >= android.os.PowerManager.THERMAL_STATUS_SEVERE || kbps in 1..2000 ->
                TransferPolicy(1, 1)
            thermal >= android.os.PowerManager.THERMAL_STATUS_MODERATE || kbps in 2001..8000 ->
                TransferPolicy(2, 2)
            else -> TransferPolicy(3, 4)
        }
    return if (capped) TransferPolicy(minOf(policy.workers, 2), 1) else policy
}

fun transientNetworkFailure(message: String?): Boolean {
    val text = message.orEmpty().lowercase()
    return listOf(
            "timed out",
            "temporary failure in name resolution",
            "connection reset",
            "network is unreachable",
            "connection aborted",
            "remote end closed",
            "unable to resolve host",
            "no route to host",
            "incomplete read",
            "name or service not known",
        )
        .any { it in text }
}

object DownloadOptions {
    private val transferOptions =
        listOf(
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
        )
    val shared =
        transferOptions +
            listOf(
                "--embed-thumbnail",
                "--embed-metadata",
                "--convert-thumbnails",
                "jpg",
            )

    fun arguments(
        mode: Mode,
        rate: Int,
        format: String = mode.defaultFormat,
        quality: Int = 0,
        embed: Boolean = true,
        fragments: Int = 4,
    ) =
        (if (embed) shared else transferOptions) +
            when (mode) {
                Mode.Music ->
                    if (format == "original")
                        listOf(
                            "-f",
                            "bestaudio[ext=m4a]/bestaudio[ext=webm]/bestaudio[ext=mp3]/bestaudio[ext=opus]",
                        )
                    else
                        listOf(
                            "-f",
                            "bestaudio/best",
                            "-x",
                            "--audio-format",
                            format,
                            "--audio-quality",
                            if (quality == 0) "0" else "${quality}K",
                        )
                Mode.Video ->
                    listOf(
                        "-f",
                        if (quality == 0) "bestvideo*+bestaudio/best"
                        else "bestvideo*[height<=$quality]+bestaudio/best[height<=$quality]",
                        "--merge-output-format",
                        format,
                        "--remux-video",
                        format,
                    )
            } +
            if (rate > 0)
                listOf("--limit-rate", rate.toString() + "K", "--concurrent-fragments", "1")
            else listOf("--concurrent-fragments", fragments.toString())
}

// The generic extractor often uses the filename as ID across unrelated sites.
fun archiveKey(extractor: String, id: String, url: String): String {
    val site = extractor.lowercase()
    return if (site.isBlank() || id.isBlank() || site == "generic") {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        "$site:$id:" + digest.joinToString("") { "%02x".format(it) }
    } else "$site:$id"
}

data class DownloadConfig(
    val mode: Mode,
    val format: String,
    val quality: Int,
    val folder: String,
    val filename: String,
    val embed: Boolean,
    val queued: Boolean,
)

// Keep URLs and raw extractor output out of the queue and notifications.
fun downloadFailure(message: String?): String {
    val error = message.orEmpty().substringAfterLast("ERROR:").lowercase()
    return when {
        "http error 403" in error -> "The site denied the download (403). Retry later."
        "http error 429" in error -> "Too many requests (429). Wait before retrying."
        "requested format is not available" in error ->
            "Format unavailable. Try another format or quality."
        "sign in" in error -> "The site requires sign-in to download this media."
        "no space" in error -> "Insufficient storage"
        "codec" in error -> "Codec incompatible with output container"
        "ffmpeg" in error -> "FFmpeg processing failed. Check codec compatibility."
        else -> "Download failed. Check availability, connection and free space."
    }
}

val Task.stageLabel: String
    get() =
        when (stage) {
            Stage.Publishing -> "Saving"
            Stage.Extracting -> "Extracting media info"
            Stage.Processing -> detail.ifBlank { "Processing" }
            else -> stage.name
        }

val Task.statusText: String
    get() =
        if (stage == Stage.Processing || detail.isBlank()) stageLabel else "$stageLabel · $detail"

private val speedPattern = Regex("""^([0-9.]+)([KMGT]?i?B)/s""")

fun combinedSpeed(tasks: Collection<Task>): String? {
    var total = 0.0
    for (task in tasks) {
        if (task.stage != Stage.Downloading) continue
        val match = speedPattern.find(task.detail) ?: continue
        val value = match.groupValues[1].toDoubleOrNull() ?: continue
        val unit = match.groupValues[2]
        val exponent = "BKMGT".indexOf(unit.first())
        if (exponent >= 0)
            total += value * Math.pow(if ("i" in unit) 1024.0 else 1000.0, exponent.toDouble())
    }
    if (total <= 0) return null
    var index = 0
    while (total >= 1024 && index < 4) {
        total /= 1024
        index++
    }
    val unit = listOf("B", "KiB", "MiB", "GiB", "TiB")[index]
    return java.lang.String.format(java.util.Locale.ROOT, "%.1f %s/s", total, unit)
}
