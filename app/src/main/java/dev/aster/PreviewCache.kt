package dev.aster

import android.os.SystemClock
import android.util.LruCache
import androidx.core.net.toUri
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal class PreviewCache {
    private val entries = LruCache<String, Pair<Long, Preview>>(24)

    fun get(link: String, fetch: () -> Preview): Preview {
        val video = youtubeVideoId(link)?.let { "youtube:$it" }
        val cached = video?.let(entries::get) ?: entries.get(link)
        if (cached != null && SystemClock.elapsedRealtime() < cached.first) {
            val preview = cached.second
            if (video == null || preview.playlist || preview.entries.singleOrNull()?.key != video)
                return preview
            // Only metadata is shared. Keep the exact pasted URL for prefetch and download.
            return preview.copy(entries = listOf(preview.entries.single().copy(url = link)))
        }
        return fetch().also {
            val key = video?.takeIf { id -> !it.playlist && it.entries.singleOrNull()?.key == id }
            entries.put(key ?: link, (SystemClock.elapsedRealtime() + 120_000) to it)
        }
    }
}

// Only probe unambiguous file paths. Redirects, HTML and unsupported HEAD requests
// go through the normal extractor, which also handles manifests and site-specific URLs.
internal fun directPreview(link: String, probe: (String) -> String? = ::mediaType): Preview? {
    if (!validUrl(link)) return null
    val uri = link.toUri()
    if (uri.query != null || uri.fragment != null || uri.path?.endsWith('/') != false) return null
    val name = uri.lastPathSegment ?: return null
    val type =
        when (name.substringAfterLast('.', "").lowercase()) {
            "mp4",
            "webm",
            "mkv",
            "mov" -> "video/"
            "mp3",
            "m4a",
            "flac",
            "wav",
            "opus" -> "audio/"
            else -> return null
        }
    val title = name.substringBeforeLast('.').takeIf { it.isNotBlank() } ?: return null
    try {
        if (probe(link)?.startsWith(type, ignoreCase = true) != true) return null
    } catch (_: IOException) {
        return null
    }
    val entry = Entry(title, link, archiveKey("Generic", title, link))
    return Preview(title, "", 0, null, listOf(entry), false)
}

private fun mediaType(link: String): String? {
    val connection = URL(link).openConnection() as HttpURLConnection
    return try {
        connection.instanceFollowRedirects = false
        connection.requestMethod = "HEAD"
        connection.connectTimeout = 1200
        connection.readTimeout = 1200
        if (connection.responseCode == 200) connection.getHeaderField("Content-Type") else null
    } finally {
        connection.disconnect()
    }
}
