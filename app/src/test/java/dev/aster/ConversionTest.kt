package dev.aster

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ConversionTest {
    private val source = MediaStreams("h264", "aac")

    @Test
    fun reuseOnlyUnchangedStreams() {
        val auto = Conversion("mp4").arguments(source)
        assertEquals(2, auto.count { it == "copy" })
        assertTrue("copy" in Conversion("m4a").arguments(source))
        assertFalse("copy" in Conversion("m4a", bitrate = 128).arguments(source))
        assertFalse("copy" in Conversion("webm").arguments(source))
        assertTrue("-an" in Conversion("mov", mute = true).arguments(source))
        assertTrue(
            "h264_mediacodec" in Conversion("mp4", height = 720).arguments(source, hardware = true)
        )
        assertFalse("h264_mediacodec" in Conversion("mp4").arguments(source, hardware = true))
        assertThrows(IllegalArgumentException::class.java) {
            Conversion("mp3").arguments(MediaStreams("h264"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Conversion("mp4").arguments(MediaStreams(audio = "aac", cover = 1))
        }
    }

    @Test
    fun convertSyntheticMedia() {
        val dir = Files.createTempDirectory("aster-formats").toFile()
        fun command(args: List<String>): String {
            val process = ProcessBuilder(args).directory(dir).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(args.joinToString(" ") + "\n" + output, 0, process.waitFor())
            return output
        }
        try {
            command(
                listOf(
                    "ffmpeg",
                    "-v",
                    "error",
                    "-f",
                    "lavfi",
                    "-i",
                    "testsrc2=size=160x120:rate=12",
                    "-f",
                    "lavfi",
                    "-i",
                    "sine=frequency=440",
                    "-t",
                    "0.5",
                    "-c:v",
                    "libx264",
                    "-c:a",
                    "aac",
                    "-f",
                    "mp4",
                    "input",
                )
            )
            val targets =
                (audioFormats + videoFormats).map { Conversion(it) } +
                    listOf(
                        Conversion("mp4", height = 96, quality = "Small", fps = 24, mute = true),
                        Conversion("mkv", videoCodec = "H.265", audioCodec = "Opus"),
                        Conversion("mp3", bitrate = 128, sampleRate = 48000, channels = 1),
                    )
            targets.forEachIndexed { index, target ->
                val output = "test$index.${target.format}"
                command(
                    listOf("ffmpeg", "-v", "error", "-nostdin") +
                        localInput +
                        listOf("-i", "input") +
                        target.arguments(source) +
                        output
                )
                val tracks =
                    command(
                        listOf(
                            "ffprobe",
                            "-v",
                            "error",
                            "-show_entries",
                            "stream=codec_type",
                            "-of",
                            "csv=p=0",
                        ) + localInput + output
                    )
                assertEquals(!target.audio, tracks.contains("video"))
                assertEquals(!target.mute, tracks.contains("audio"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
