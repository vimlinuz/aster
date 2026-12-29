package dev.aster

import androidx.core.net.toUri
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

private val videoId = Regex("[A-Za-z0-9_-]{11}")

// Only send a canonical video ID to YouTube. Keep playlist context and ambiguous links in yt-dlp.
internal fun youtubeVideoId(url: String): String? {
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
    return id.takeIf(videoId::matches)
}

internal fun youtubePreview(url: String, fetch: (String) -> String = ::fetchEmbed): Preview? {
    val id = youtubeVideoId(url) ?: return null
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
    metadata: (String) -> String = {
        fetchText(URL("https://music.youtube.com/playlist?list=$it&hl=en"))
    },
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
    // oEmbed may return the first video's image even for a custom playlist cover.
    // The compact Music share page includes the signed cover URL without listing videos.
    runCatching { playlistMetadata(id, metadata(id)) }
        .getOrNull()
        ?.let {
            return it
        }
    return runCatching {
            val data = JSONObject(fetch(id))
            val title = data.getString("title").takeIf { it.isNotBlank() } ?: return null
            val cover =
                data.optString("thumbnail_url").takeIf { validUrl(it) && it.startsWith("https://") }
            Preview(title, data.optString("author_name"), 0, cover, emptyList(), true)
        }
        .getOrNull()
}

private val ogTag =
    Regex("""<meta\s+property="og:([a-z]+)"\s+content="([^"]*)"""", RegexOption.IGNORE_CASE)

private fun playlistMetadata(id: String, html: String): Preview? {
    val fields =
        ogTag.findAll(html.substringBefore("</head>")).associate { tag ->
            tag.groupValues[1] to
                android.text.Html.fromHtml(
                        tag.groupValues[2],
                        android.text.Html.FROM_HTML_MODE_COMPACT,
                    )
                    .toString()
                    .trim()
        }
    if (
        fields["type"] != "music.playlist" ||
            fields["url"]?.toUri()?.getQueryParameter("list") != id
    )
        return null
    val title = fields["title"]?.takeIf { it.isNotBlank() } ?: return null
    val creator =
        fields["description"]?.substringAfter(" • ", "")?.trim()?.takeIf { it.isNotBlank() }
            ?: return null
    val image = fields["image"]?.takeIf { validUrl(it) && it.startsWith("https://") } ?: return null
    return Preview(title, creator, 0, image, emptyList(), true)
}

internal fun isPlaylistCover(url: String?) = url?.startsWith("https://i.ytimg.com/pl_c/") == true

private fun fetchEmbed(id: String) = fetchEmbed(id, false)

private fun fetchEmbed(id: String, playlist: Boolean): String {
    val target = if (playlist) "playlist%3Flist" else "watch%3Fv"
    val endpoint =
        URL(
            "https://www.youtube.com/oembed?url=https%3A%2F%2Fwww.youtube.com%2F$target%3D$id&format=json"
        )
    return fetchText(endpoint)
}

private fun fetchText(endpoint: URL): String {
    val connection = endpoint.openConnection() as HttpURLConnection
    return try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 2500
        connection.readTimeout = 2500
        if (connection.responseCode != 200) throw java.io.IOException("Preview unavailable")
        connection.inputStream.bufferedReader().use { reader ->
            val text = StringBuilder()
            val buffer = CharArray(4096)
            while (text.length < 65536) {
                val n = reader.read(buffer)
                if (n < 0) break
                text.append(buffer, 0, n)
                if (text.indexOf("</head>") >= 0) break
            }
            text.toString()
        }
    } finally {
        connection.disconnect()
    }
}
