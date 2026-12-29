package dev.aster

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, manifest = Config.NONE)
class YouTubePreviewTest {
    private val id = "Abc_123-456"
    private val response =
        """{"type":"video","title":"Clip","author_name":"Creator","thumbnail_url":"https://i.ytimg.com/cover.jpg"}"""

    @Test
    fun equivalentVideoLinksReuseMetadataButKeepCurrentUrlAndPlaylistContext() {
        val cache = PreviewCache()
        val original = "https://youtu.be/$id"
        val link = "https://www.youtube.com/watch?v=$id&t=31"
        val first = cache.get(original) { youtubePreview(original) { response }!! }
        val second = cache.get(link) { error("Duplicate network lookup") }
        assertEquals(first.title, second.title)
        assertEquals(link, second.entries.single().url)
        val playlist =
            cache.get("$link&list=PL123") { first.copy(playlist = true, entries = emptyList()) }
        assertTrue(playlist.summary)
    }

    @Test
    fun directFileNeedsMatchingContentTypeAndKeepsGenericIdentity() {
        val link = "https://example.org/Evening%20rain.mp4"
        val result = directPreview(link) { "video/mp4" }!!
        assertEquals("Evening rain", result.title)
        assertEquals(archiveKey("Generic", result.title, link), result.entries.single().key)
        assertNull(directPreview(link) { "text/html" })
        assertNull(directPreview(link) { throw IOException() })
        assertNull(directPreview("$link?token=secret") { error("Unexpected probe") })
        assertNull(directPreview("https://example.org/playlist") { error("Unexpected probe") })
    }

    @Test
    fun directInspectionUsesOnlyHeadersAndDoesNotFollowRedirects() {
        val server =
            com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val requests = java.util.concurrent.ConcurrentLinkedQueue<String>()
        server.createContext("/") { exchange ->
            requests.add(exchange.requestMethod)
            exchange.responseHeaders.add("Content-Type", "video/mp4")
            exchange.responseHeaders.add("Location", "/clip.mp4")
            exchange.sendResponseHeaders(
                if (exchange.requestURI.path == "/clip.mp4") 200 else 302,
                -1,
            )
            exchange.close()
        }
        server.start()
        try {
            val root = "http://127.0.0.1:${server.address.port}"
            assertEquals("clip", directPreview("$root/clip.mp4")?.title)
            assertNull(directPreview("$root/redirect.mp4"))
            assertEquals(listOf("HEAD", "HEAD"), requests.toList())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun preservesOriginalLinkAndArchiveIdentity() {
        for (url in
            listOf(
                "https://youtu.be/$id?t=25",
                "https://www.youtube.com/watch?v=$id&si=private",
                "https://m.youtube.com/shorts/$id",
                "https://music.youtube.com/watch?v=$id",
            )) {
            val preview =
                requireNotNull(
                    youtubePreview(url) {
                        assertEquals(id, it)
                        response
                    }
                )
            assertFalse(preview.playlist)
            assertEquals("Creator", preview.creator)
            assertEquals(
                Entry("Clip", url, "youtube:$id", "https://i.ytimg.com/cover.jpg"),
                preview.entries.single(),
            )
        }
    }

    @Test
    fun skipsPlaylistsAndUnrecognizedLinks() {
        for (url in
            listOf(
                "https://youtube.com/playlist?list=PL1",
                "https://youtu.be/$id?list=PL1",
                "https://youtube.com/watch?v=$id&list=PL1",
                "https://youtube.com.example/watch?v=$id",
                "https://youtube.com/watch?v=short",
                "https://youtube.com/watch?v=$id&v=$id",
            )) {
            assertNull(youtubePreview(url) { error("Unexpected lookup") })
        }
    }

    @Test
    fun fallsBackOnMissingDataOrNetworkFailure() {
        val url = "https://youtu.be/$id"
        assertNull(youtubePreview(url) { throw IOException() })
        assertNull(youtubePreview(url) { "invalid" })
        assertNull(youtubePreview(url) { """{"type":"video"}""" })
    }

    @Test
    fun playlistsRequestOnlyTheListIdAndDeferSelection() {
        val url = "https://youtu.be/$id?list=PL123&si=secret"
        val preview =
            requireNotNull(
                youtubePlaylist(url, metadata = { throw IOException() }) {
                    assertEquals("PL123", it)
                    response
                }
            )
        assertTrue(preview.summary)
        assertEquals("Playlist", preview.itemLabel)
        assertNull(
            youtubePlaylist("https://other.example/play?list=PL123") { error("Unexpected request") }
        )
        val json =
            org.json.JSONObject(
                """{"title":"Mix","playlist_count":320,"entries":[{"url":"https://example.org/a","title":"A","id":"1","ie_key":"Site"}]}"""
            )
        assertEquals("320 items", parsePreview(url, json, false).itemLabel)
        assertTrue(parsePreview(url, json, false).entries.isEmpty())
        assertEquals("site:1", parsePreview(url, json, true).entries.single().key)
    }

    @Test
    fun playlistCoverWinsOverFirstVideoWithoutListingVideos() {
        val html =
            """<head>
        <meta property="og:url" content="https://music.youtube.com/playlist?list=PL123">
        <meta property="og:title" content="Rock &amp; Roll">
        <meta property="og:description" content="Playlist • Creator">
        <meta property="og:image" content="https://i.ytimg.com/pl_c/PL123/studio_square_thumbnail.jpg?sqp=abc&amp;rs=xyz">
        <meta property="og:type" content="music.playlist">
        </head>"""
        val link = "https://youtube.com/playlist?list=PL123&drli=1"
        val preview =
            requireNotNull(
                youtubePlaylist(link, metadata = { html }) { error("Unexpected oEmbed request") }
            )
        assertTrue(preview.summary)
        assertEquals("Rock & Roll", preview.title)
        assertEquals("Creator", preview.creator)
        assertEquals(
            "https://i.ytimg.com/pl_c/PL123/studio_square_thumbnail.jpg?sqp=abc&rs=xyz",
            preview.thumbnail,
        )
        assertTrue(isPlaylistCover(preview.thumbnail))
        assertEquals(
            "Clip",
            youtubePlaylist(link, metadata = { html.replace("PL123", "PL456") }) { response }
                ?.title,
        )
    }
}
