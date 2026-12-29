package dev.aster

// Only these fixed summaries enter Room and notifications. Never display extractor output.
internal enum class DownloadFailure(
    val summary: String,
    val details: String,
    val temporary: Boolean = false,
) {
    Removed(
        "Video has been removed",
        "The source reports that this video was deleted or removed. Try another link.",
    ),
    Private(
        "Video is private",
        "The uploader has restricted access. Check whether you can open the video while signed out.",
    ),
    Copyright(
        "Blocked due to copyright",
        "The source reports a copyright restriction. Retrying the same link is unlikely to help.",
    ),
    Region(
        "Unavailable in your region",
        "The source restricts playback in your current country or region.",
    ),
    Age(
        "Age verification required",
        "The source requires age verification before it will provide a stream.",
    ),
    Verification(
        "Site verification required",
        "The site requested a bot check. Open the link in a browser to check access and try again later.",
    ),
    Members(
        "Members-only content",
        "The source requires a membership or subscription to access this media.",
    ),
    Upcoming(
        "Video hasn’t premiered yet",
        "The stream is scheduled for a future time. Retry after it starts.",
    ),
    Missing(
        "Media not found (404)",
        "HTTP 404 · The server could not find the requested file. Check the link.",
    ),
    Gone(
        "Media no longer available (410)",
        "HTTP 410 · The server says the requested resource is gone. Try a fresh link.",
    ),
    Denied(
        "The site denied the download (403). Retry later.",
        "HTTP 403 · The server refused access. Check that the link is public and still works.",
    ),
    Limited(
        "Too many requests (429). Wait before retrying.",
        "HTTP 429 · The site is limiting requests. Let the queue cool down before retrying.",
    ),
    Format(
        "Format unavailable. Try another format or quality.",
        "yt-dlp could not match the selected stream. Try automatic quality or the original format.",
    ),
    Login("Sign-in required", "The source requires an authenticated account to access this media."),
    Space(
        "Insufficient storage",
        "The device ran out of space. Free up room for both the output and temporary files.",
    ),
    Codec(
        "Incompatible codec",
        "The selected container cannot store this codec. Choose a different output format.",
    ),
    Processing(
        "Media processing failed",
        "FFmpeg could not process the file. Try another format or the original audio.",
    ),
    Timeout(
        "Connection timed out",
        "The server did not respond in time. Check your connection and retry.",
        true,
    ),
    Connection(
        "Connection interrupted",
        "The network connection failed or the host could not be reached. Retry on a stable connection.",
        true,
    ),
    Server(
        "Server temporarily unavailable",
        "The server returned a temporary HTTP server error. Try again later.",
        true,
    ),
    Extraction(
        "Unable to extract media information",
        "yt-dlp could not read the media information. Check the link and try the latest version of Aster.",
    ),
    Unavailable(
        "Media unavailable",
        "The site reported this media as unavailable without giving a more specific reason.",
    ),
    Entry(
        "Unavailable playlist entry",
        "This playlist entry has no usable media link. Check the original playlist.",
    ),
    Save(
        "Cannot save. Check folder access and free space.",
        "Android could not save the output. Check the destination folder permissions and available storage.",
    ),
    Unknown(
        "Download failed",
        "No specific cause was recorded. Check the link and retry to get a fresh result.",
    );

    fun shouldRetry(offline: Boolean, attempts: Int) =
        (temporary && (offline || attempts < 3)) || (offline && this == Unknown)

    companion object {
        fun saved(summary: String) = entries.firstOrNull { it.summary == summary } ?: Unknown
    }
}

private val urlPattern = Regex("""https?://\S+""")
private val serverError = Regex("""http error (500|502|503|504)\b""")

internal fun classifyFailure(message: String?): DownloadFailure {
    val error =
        message
            .orEmpty()
            .substringAfterLast("ERROR:")
            .lowercase()
            .replace(urlPattern, "")
            .replace('’', '\'')
    fun has(vararg phrases: String) = phrases.any { it in error }
    return when {
        has("http error 429", "too many requests") -> DownloadFailure.Limited
        has("not a bot", "not a robot", "captcha", "verify you are human") ->
            DownloadFailure.Verification
        has("confirm your age", "age-restricted", "age verification", "age restricted") ->
            DownloadFailure.Age
        has(
            "members-only",
            "members only",
            "join this channel",
            "premium-only",
            "subscriber-only",
        ) -> DownloadFailure.Members
        has("copyright") -> DownloadFailure.Copyright
        has(
            "not available in your country",
            "not available in your region",
            "geo-restricted",
            "geo restricted",
            "not made this video available in your country",
        ) -> DownloadFailure.Region
        has("private video", "video is private", "private playlist", "playlist is private") ->
            DownloadFailure.Private
        has(
            "video has been removed",
            "video was removed",
            "deleted video",
            "video has been deleted",
            "video was deleted",
            "removed by the uploader",
        ) -> DownloadFailure.Removed
        has(
            "premieres in",
            "premieres at",
            "premiere will begin",
            "live event will begin",
            "scheduled to start",
        ) -> DownloadFailure.Upcoming
        has("http error 403") -> DownloadFailure.Denied
        has("http error 404") -> DownloadFailure.Missing
        has("http error 410") -> DownloadFailure.Gone
        has("requested format is not available", "no video formats found") -> DownloadFailure.Format
        has("sign in", "login required", "log in") -> DownloadFailure.Login
        has("no space", "enospc") -> DownloadFailure.Space
        has("timed out", "timeout", "http error 408") -> DownloadFailure.Timeout
        serverError.containsMatchIn(error) -> DownloadFailure.Server
        has(
            "temporary failure in name resolution",
            "connection reset",
            "network is unreachable",
            "connection aborted",
            "remote end closed",
            "unable to resolve host",
            "no route to host",
            "incomplete read",
            "incompleteread",
            "name or service not known",
            "connection refused",
        ) -> DownloadFailure.Connection
        has("video unavailable", "video is unavailable", "video is not available") ->
            DownloadFailure.Unavailable
        has(
            "unable to extract",
            "failed to extract",
            "could not extract",
            "unable to download webpage",
            "unsupported url",
        ) -> DownloadFailure.Extraction
        has("codec") -> DownloadFailure.Codec
        has("ffmpeg", "postprocessing:") -> DownloadFailure.Processing
        else -> DownloadFailure.Unknown
    }
}

internal class DownloadException(val failure: DownloadFailure) :
    java.io.IOException(failure.summary)

internal fun Exception.downloadFailure() =
    if (this is DownloadException) failure else classifyFailure(message)

// yt-dlp can print a specific error followed by a generic exit status.
internal fun DownloadFailure.withWorkerError(line: String): DownloadFailure =
    classifyFailure(line).takeUnless { it == DownloadFailure.Unknown } ?: this

internal fun Exception.previewMessage(): String {
    val reason =
        when (this) {
            is java.net.SocketTimeoutException -> DownloadFailure.Timeout
            is java.net.UnknownHostException,
            is java.net.ConnectException -> DownloadFailure.Connection
            else -> downloadFailure()
        }
    return when (reason) {
        DownloadFailure.Denied -> "Site denied access (403). Check that the link is public."
        DownloadFailure.Unknown -> "Could not read media. Check the link and connection."
        else -> reason.summary
    }
}
