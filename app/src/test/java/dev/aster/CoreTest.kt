package dev.aster

import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    @Test
    fun playlistProgressHandlesUnknownAndStaleTotals() {
        assertEquals("Loading playlist…", playlistLoadingLabel(0, null))
        assertEquals("1 of 50 loaded", playlistLoadingLabel(1, 50))
        assertEquals("49 loaded…", playlistLoadingLabel(49, null))
        assertEquals("51 loaded…", playlistLoadingLabel(51, 50))
    }

    @Test
    fun onlyDebounceSmallLinkEdits() {
        val link = "https://youtu.be/Abc_123-456"
        assertFalse(isTypingEdit("", link))
        assertFalse(isTypingEdit(link, "https://youtu.be/xyz_987-654"))
        assertTrue(isTypingEdit(link, link + "a"))
        assertTrue(isTypingEdit(link, link.dropLast(1)))
        assertTrue(isTypingEdit(link, link.replace("123", "124")))
    }

    @Test
    fun transferErrorsUseTheFinalCauseWithoutLeakingUrls() {
        val message =
            "WARNING: ffmpeg version\nERROR: unable to download video data: HTTP Error 403: Forbidden https://example.org/private"
        assertEquals(
            "The site denied the download (403). Retry later.",
            classifyFailure(message).summary,
        )
        assertTrue(classifyFailure("HTTP Error 429").summary.contains("429"))
        assertTrue(classifyFailure("Requested format is not available").summary.contains("quality"))
        assertFalse(classifyFailure("https://example.org/private").summary.contains("private"))
    }

    @Test
    fun playlistBatchesKeepChoicesAndSkipUnavailableEntries() {
        val entry = Entry("Video", "https://example.org/watch", "a")
        val first =
            PlaylistSelection()
                .append(listOf(PickerRow("s", 0, entry), PickerRow("s", 1, entry.copy(url = ""))))
        assertEquals(listOf(0), first.positions().toList())
        val next = listOf(PickerRow("s", 2, entry))
        assertEquals(listOf(0, 2), first.append(next).positions().toList())
        val cleared = first.change(PickAction.Clear, intArrayOf(0))
        assertEquals(3, cleared.append(next).loaded)
        assertEquals(0, cleared.append(next).count)
    }

    @Test
    fun adaptiveLimitsAndRecovery() {
        assertEquals(TransferPolicy(3, 4), transferPolicy(25000, 0, false))
        assertEquals(TransferPolicy(2, 2), transferPolicy(5000, 0, false))
        assertEquals(TransferPolicy(1, 1), transferPolicy(25000, 3, false))
        assertEquals(TransferPolicy(1, 1), transferPolicy(900, 0, false))
        assertEquals(TransferPolicy(2, 1), transferPolicy(0, 0, true))
        assertTrue(classifyFailure("Connection reset by peer").temporary)
        assertTrue(classifyFailure("The read operation timed out").temporary)
        assertFalse(classifyFailure("HTTP Error 403").temporary)
        assertFalse(classifyFailure("HTTP Error 429").temporary)
    }

    @Test
    fun showsOnlyActiveSpeedAndLabelsProcessing() {
        val row =
            Task(
                url = "https://example.org",
                title = "A",
                key = "a",
                mode = Mode.Video,
                destination = "",
                batch = "batch",
                stage = Stage.Downloading,
                detail = "1.50MiB/s · ETA 00:12",
            )
        val saving = row.copy(stage = Stage.Publishing, detail = "")
        assertEquals(
            "2.0 MiB/s",
            combinedSpeed(
                listOf(row, row.copy(detail = "512KiB/s"), row.copy(stage = Stage.Waiting))
            ),
        )
        assertNull(combinedSpeed(listOf(saving)))
        assertEquals("Saving", saving.statusText)
        val conversion = requireNotNull(parseProgress("[ExtractAudio] Destination: example.mp3"))
        assertEquals(
            "Converting audio",
            row.copy(stage = conversion.stage, detail = conversion.detail).statusText,
        )
    }

    @Test
    fun musicDefaultsToOriginalWithoutChangingExistingTasks() {
        val args = DownloadOptions.arguments(Mode.Music, 0)
        assertFalse("-x" in args || "--audio-format" in args)
        assertTrue(args[args.indexOf("-f") + 1].startsWith("bestaudio[ext=m4a]"))
        val old =
            Task(
                url = "https://example.org/a",
                title = "A",
                key = "a",
                mode = Mode.Music,
                destination = "",
                batch = "test",
            )
        assertEquals("mp3", old.extension)
        assertEquals("audio/mp4", old.copy(format = "m4a").mime)
    }

    @Test
    fun explicitMp3() {
        assertEquals(
            listOf(
                "-f",
                "bestaudio/best",
                "-x",
                "--audio-format",
                "mp3",
                "--audio-quality",
                "0",
                "--concurrent-fragments",
                "4",
            ),
            DownloadOptions.arguments(Mode.Music, 0, "mp3").drop(DownloadOptions.shared.size),
        )
    }

    @Test
    fun video() {
        assertEquals(
            listOf(
                "-f",
                "bestvideo*+bestaudio/best",
                "--merge-output-format",
                "mp4",
                "--remux-video",
                "mp4",
                "--limit-rate",
                "512K",
                "--concurrent-fragments",
                "1",
            ),
            DownloadOptions.arguments(Mode.Video, 512).drop(DownloadOptions.shared.size),
        )
    }

    @Test
    fun optionalMetadata() {
        val prefs = androidx.datastore.preferences.core.emptyPreferences()
        assertEquals(0, prefs.downloadMetadata())
        assertEquals(
            MetadataOption.legacy,
            androidx.datastore.preferences.core.preferencesOf(embedTags to true).downloadMetadata(),
        )
        assertEquals(
            0,
            androidx.datastore.preferences.core
                .preferencesOf(embedTags to true, metadataDefaults to 0)
                .downloadMetadata(),
        )
        assertEquals(emptyList<String>(), metadataArguments(0))
        assertEquals(listOf("--embed-chapters"), metadataArguments(MetadataOption.Chapters.bit))
        val title = metadataArguments(MetadataOption.Title.bit)
        assertTrue("--no-embed-chapters" in title && "--no-embed-info-json" in title)
        assertTrue("aster:fields=title" in title)
        assertFalse("--embed-thumbnail" in title)
        val all = metadataArguments(MetadataOption.all)
        assertTrue(
            all.containsAll(
                listOf(
                    "--embed-chapters",
                    "--embed-thumbnail",
                    "--write-thumbnail",
                    "--write-subs",
                    "aster:fields=title,album,description,json",
                )
            )
        )
        assertEquals("text/vtt", sidecarMime("media.en-US.vtt", MetadataOption.Subtitles.bit))
        assertEquals("application/json", sidecarMime("media.info.json", MetadataOption.Json.bit))
        assertEquals("image/jpeg", sidecarMime("media.jpg", MetadataOption.Thumbnail.bit))
        assertNull(sidecarMime("media.jpg", MetadataOption.Cover.bit))
        assertNull(sidecarMime("media.en.vtt.part", MetadataOption.all))
        assertNull(sidecarMime("media.info.json", 0))
    }

    @Test
    fun shared() {
        for (mode in Mode.entries) {
            val args = DownloadOptions.arguments(mode, 0)
            assertFalse(
                args.any {
                    it.startsWith("--embed") ||
                        it.startsWith("--write-") ||
                        it == "--convert-thumbnails"
                }
            )
            assertTrue(
                args.containsAll(
                    listOf(
                        "--continue",
                        "--part",
                        "--no-overwrites",
                        "--yes-playlist",
                        "--abort-on-unavailable-fragments",
                    )
                )
            )
            assertEquals(
                listOf("http:exp=5:60", "fragment:exp=2:30"),
                args.windowed(2).filter { it.first() == "--retry-sleep" }.map { it.last() },
            )
        }
    }

    @Test
    fun urls() {
        assertTrue(validUrl("https://example.org/watch?v=1&list=2"))
        listOf(
                "file:///tmp/a",
                "--exec",
                "https://a b",
                "https://user:pass@host",
                "javascript:alert(1)",
                "http://",
                "https://host\n--exec",
            )
            .forEach { assertFalse(validUrl(it)) }
    }

    @Test
    fun extractorIdentity() {
        assertEquals(archiveKey("YouTube", "1", "a"), archiveKey("youtube", "1", "b"))
        assertNotEquals(
            archiveKey("Generic", "track", "https://a/track"),
            archiveKey("Generic", "track", "https://b/track"),
        )
    }

    @Test
    fun names() {
        assertEquals("Aster", safeName("..."))
        assertFalse(safeName("../test\\a\u0000").contains(Regex("""[/\\\p{C}]""")))
        assertEquals(60, safeName("a".repeat(200)).length)
    }

    @Test
    fun cleanupFailurePreservesPublicationError() {
        val write = IOException("disk full")
        val cleanup = IOException("provider unavailable")
        val failure =
            assertThrows(IOException::class.java) {
                publishNew({ Unit }, { throw cleanup }) { throw write }
            }
        assertSame(write, failure)
        assertSame(cleanup, failure.suppressed.single())
    }

    @Test
    fun failedPublicationProtectsExistingFile() {
        val dir = Files.createTempDirectory("aster").toFile()
        try {
            val old = dir.resolve("track.mp3").apply { writeText("original") }
            val fresh = dir.resolve("track (1).mp3")
            assertThrows(IOException::class.java) {
                publishNew<java.io.File>({ fresh.apply { createNewFile() } }, { it.delete() }) {
                    it.writeText("partial")
                    throw IOException("disk full")
                }
            }
            assertFalse(fresh.exists())
            assertEquals("original", old.readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun progress() {
        assertEquals(
            Progress(Stage.Downloading, 46, "2.32MiB/s · ETA 00:05"),
            parseProgress("[download]  46.1% of 12MiB at  2.32MiB/s ETA 00:05"),
        )
        assertEquals(Stage.Processing, parseProgress("[Merger] Merging")?.stage)
        assertEquals(Stage.Waiting, parseProgress("[AsterPipeline] Aster: rate limited")?.stage)
        assertEquals(Stage.Processing, parseProgress("[_Process] Aster: processing")?.stage)
        assertNull(parseProgress("https://example.org/private"))
    }

    @Test
    fun configuredOutput() {
        assertFalse("-x" in DownloadOptions.arguments(Mode.Music, 0, "original"))
        val audio = DownloadOptions.arguments(Mode.Music, 0, "m4a", 192, 0)
        assertFalse("--embed-thumbnail" in audio)
        assertEquals(
            listOf("--audio-format", "m4a", "--audio-quality", "192K"),
            audio.dropLast(2).takeLast(4),
        )
        val video = DownloadOptions.arguments(Mode.Video, 0, "mkv", 720)
        assertTrue(video.contains("bestvideo*[height<=720]+bestaudio/best[height<=720]"))
        assertEquals(
            listOf("--merge-output-format", "mkv", "--remux-video", "mkv"),
            video.dropLast(2).takeLast(4),
        )
    }
}
