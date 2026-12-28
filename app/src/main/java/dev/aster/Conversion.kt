package dev.aster

internal val audioFormats = listOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")
internal val videoFormats = listOf("mp4", "mkv", "webm", "mov", "avi")

// Only accept self-contained media. Never follow playlists or network references.
internal val localInput =
    listOf(
        "-protocol_whitelist",
        "file",
        "-format_whitelist",
        "mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,avi,flv,mpeg,mpegts,mp3,aac,flac,wav,ogg,asf,aiff,amr,ac3,opus",
    )

internal data class MediaStreams(
    val video: String = "",
    val audio: String = "",
    val cover: Int = -1,
    val seconds: Double = 0.0,
)

internal fun videoCodecs(format: String) =
    when (format) {
        "webm" -> listOf("VP9")
        "avi" -> listOf("MPEG-4")
        "mkv" -> listOf("H.264", "H.265", "VP9")
        else -> listOf("H.264", "H.265")
    }

internal fun audioCodecs(format: String) =
    when (format) {
        "webm" -> listOf("Opus", "Vorbis")
        "avi" -> listOf("MP3")
        "mkv" -> listOf("AAC", "Opus", "MP3")
        else -> listOf("AAC")
    }

internal data class Conversion(
    val format: String,
    val bitrate: Int = 0,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val quality: String = "Auto",
    val mute: Boolean = false,
    val tags: Boolean = true,
    val videoCodec: String = "Auto",
    val audioCodec: String = "Auto",
) {
    val audio
        get() = format in audioFormats

    val mode
        get() = if (audio) Mode.Music else Mode.Video

    fun arguments(source: MediaStreams, hardware: Boolean = false): List<String> = buildList {
        require(audio || format in videoFormats)
        fun options(vararg args: String) {
            addAll(args)
        }
        if (!audio) {
            require(source.video.isNotEmpty()) { "No video track found" }
            options("-map", "0:V:0")
            val codecs = videoCodecs(format)
            val codec = if (videoCodec == "Auto") codecs.first() else videoCodec
            require(codec in codecs)
            val compatible =
                when (source.video) {
                    "h264" -> "H.264"
                    "hevc" -> "H.265"
                    "vp9" -> "VP9"
                    "mpeg4" -> "MPEG-4"
                    else -> ""
                } in codecs
            if (
                quality == "Auto" && videoCodec == "Auto" && height == 0 && fps == 0 && compatible
            ) {
                options("-c:v", "copy")
            } else {
                val crf =
                    when (quality) {
                        "High" -> 19
                        "Small" -> 29
                        else -> 23
                    }
                val accelerated = hardware && codec == "H.264"
                when (codec) {
                    "H.264" if accelerated -> {
                        val base =
                            when (height) {
                                480 -> 1500
                                720 -> 3000
                                else -> 6000
                            }
                        val kbps =
                            when (quality) {
                                "High" -> base * 2
                                "Small" -> base / 2
                                else -> base
                            }
                        options("-c:v", "h264_mediacodec", "-ndk_codec", "1", "-b:v", "${kbps}k")
                    }
                    "VP9" ->
                        options(
                            "-c:v",
                            "libvpx-vp9",
                            "-deadline",
                            "realtime",
                            "-cpu-used",
                            "6",
                            "-crf",
                            "${crf+9}",
                            "-b:v",
                            "0",
                        )
                    "MPEG-4" -> options("-c:v", "mpeg4", "-q:v", "${(crf-15)/2}")
                    else -> {
                        val hevc = codec == "H.265"
                        options(
                            "-c:v",
                            if (hevc) "libx265" else "libx264",
                            "-preset",
                            "veryfast",
                            "-crf",
                            crf.toString(),
                        )
                        if (hevc)
                            options("-x265-params", "pools=2:log-level=error", "-tag:v", "hvc1")
                    }
                }
                options(
                    "-threads:v",
                    "2",
                    "-pix_fmt",
                    if (accelerated) "nv12" else "yuv420p",
                    "-vf",
                    if (height > 0) "scale=-2:'min(2*trunc(ih/2),$height)'"
                    else "pad=ceil(iw/2)*2:ceil(ih/2)*2",
                )
                if (fps > 0) options("-r", fps.toString())
            }
        }
        if (audio) require(source.audio.isNotEmpty()) { "No audio track found" }
        if (audio || (!mute && source.audio.isNotEmpty())) {
            options("-map", "0:a:0")
            val target =
                if (audio) format
                else {
                    val codecs = audioCodecs(format)
                    val preferred =
                        if (audioCodec == "Auto")
                            codecs.firstOrNull { it.equals(source.audio, true) } ?: codecs.first()
                        else audioCodec
                    require(preferred in codecs)
                    preferred.lowercase()
                }
            val codec =
                when (target) {
                    "m4a" -> "aac"
                    "ogg" -> "vorbis"
                    "wav" -> "pcm_s16le"
                    else -> target
                }
            val copy =
                source.audio == codec &&
                    bitrate == 0 &&
                    sampleRate == 0 &&
                    channels == 0 &&
                    audioCodec == "Auto"
            val encoder =
                when (codec) {
                    "opus" -> "libopus"
                    "vorbis" -> "libvorbis"
                    "mp3" -> "libmp3lame"
                    else -> codec
                }
            options("-c:a", if (copy) "copy" else encoder)
            if (!copy) {
                if (target !in listOf("wav", "flac"))
                    options("-b:a", "${bitrate.takeIf{it>0} ?: 192}k")
                if (sampleRate > 0) options("-ar", sampleRate.toString())
                if (channels > 0 || codec == "mp3") options("-ac", if (channels == 1) "1" else "2")
            }
            if (audio && tags && source.cover >= 0 && format in listOf("mp3", "m4a", "flac"))
                options(
                    "-map",
                    "0:${source.cover}",
                    "-c:v",
                    "mjpeg",
                    "-disposition:v",
                    "attached_pic",
                )
        } else options("-an")
        options("-map_metadata", if (tags) "0" else "-1", "-map_chapters", if (tags) "0" else "-1")
        if (format in listOf("mp4", "m4a", "mov")) options("-movflags", "+faststart")
    }
}
