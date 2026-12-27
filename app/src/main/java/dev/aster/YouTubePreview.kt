package dev.aster

import androidx.core.net.toUri
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

private val videoId = Regex("[A-Za-z0-9_-]{11}")

// Only send a canonical video ID to YouTube. Keep playlist context and ambiguous links in yt-dlp.
internal fun youtubePreview(url: String, fetch: (String) -> String = ::fetchEmbed): Preview? {
    if (!validUrl(url)) return null
    val uri = url.toUri()
    if (uri.port != -1 || "list" in uri.queryParameterNames) return null
    val path = uri.pathSegments
    val id =
        when (uri.host?.lowercase()) {
            "youtu.be" -> path.singleOrNull()
            "youtube.com",
            "www.youtube.com",
            "m.youtube.com",
            "music.youtube.com" ->
                when {
                    path == listOf("watch") -> uri.getQueryParameters("v").singleOrNull()
                    path.size == 2 && path.first() in listOf("shorts", "live", "embed") ->
                        path.last()
                    else -> null
                }
            else -> null
        } ?: return null
    if (!videoId.matches(id)) return null
    return try {
        val data = JSONObject(fetch(id))
        if (data.optString("type") != "video") return null
        val title = data.getString("title").takeIf { it.isNotBlank() } ?: return null
        val creator = data.getString("author_name")
        val image =
            data.getString("thumbnail_url").takeIf { it.startsWith("https://") && validUrl(it) }
                ?: return null
        val entry = Entry(title, url, archiveKey("Youtube", id, url), image)
        Preview(title, creator, 0, image, listOf(entry), playlist = false)
    } catch (_: java.io.IOException) {
        null
    } catch (_: org.json.JSONException) {
        null
    }
}

internal fun youtubePlaylist(
    url: String,
    fetch: (String) -> String = { fetchEmbed(it, true) },
): Preview? {
    if (!validUrl(url)) return null
    val uri = url.toUri()
    if (
        uri.port != -1 ||
            uri.host?.lowercase() !in
                setOf(
                    "youtube.com",
                    "www.youtube.com",
                    "m.youtube.com",
                    "music.youtube.com",
                    "youtu.be",
                )
    )
        return null
    val id = uri.getQueryParameters("list").singleOrNull() ?: return null
    if (!id.matches(Regex("[a-zA-Z0-9_-]{2,128}"))) return null
    return runCatching {
            val data = JSONObject(fetch(id))
            val title = data.getString("title").takeIf { it.isNotBlank() } ?: return null
            val cover =
                data.optString("thumbnail_url").takeIf { validUrl(it) && it.startsWith("https://") }
            Preview(title, data.optString("author_name"), 0, cover, emptyList(), true)
        }
        .getOrNull()
}

private fun fetchEmbed(id: String) = fetchEmbed(id, false)

private fun fetchEmbed(id: String, playlist: Boolean): String {
    val target = if (playlist) "playlist%3Flist" else "watch%3Fv"
    val endpoint =
        URL(
            "https://www.youtube.com/oembed?url=https%3A%2F%2Fwww.youtube.com%2F$target%3D$id&format=json"
        )
    val connection = endpoint.openConnection() as HttpURLConnection
    return try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 2500
        connection.readTimeout = 2500
        if (connection.responseCode != 200) throw java.io.IOException("Preview unavailable")
        connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}
