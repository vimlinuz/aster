package dev.aster

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey

// These bits are persisted in both DataStore and the download queue.
enum class MetadataOption(val bit: Int, val label: String) {
    Cover(1, "Cover artwork"),
    Title(2, "Title and artist"),
    Album(4, "Album and track information"),
    Description(8, "Description"),
    Chapters(16, "Chapters"),
    Subtitles(32, "Subtitles"),
    Thumbnail(64, "Thumbnail (JPG)"),
    Json(128, "Metadata (JSON)");

    fun enabled(mask: Int) = mask and bit != 0

    companion object {
        val embedded = listOf(Cover, Title, Album, Description, Chapters)
        val separate = listOf(Subtitles, Thumbnail, Json)
        val legacy = embedded.sumOf { it.bit }
        val all = entries.sumOf { it.bit }
    }
}

val metadataDefaults = intPreferencesKey("downloadMetadata")

fun Preferences.downloadMetadata() =
    this[metadataDefaults] ?: if (this[embedTags] == true) MetadataOption.legacy else 0

val Task.downloadMetadata: Int
    get() = metadata ?: if (embed == true) MetadataOption.legacy else 0

internal fun metadataArguments(mask: Int) = buildList {
    if (MetadataOption.Cover.enabled(mask)) add("--embed-thumbnail")
    if (MetadataOption.Thumbnail.enabled(mask)) add("--write-thumbnail")
    if (MetadataOption.Cover.enabled(mask) || MetadataOption.Thumbnail.enabled(mask)) {
        add("--convert-thumbnails")
        add("jpg")
    }
    val fields =
        listOf(MetadataOption.Title, MetadataOption.Album, MetadataOption.Description).filter {
            it.enabled(mask)
        }
    if (fields.isNotEmpty()) {
        add("--embed-metadata")
        // yt-dlp otherwise enables chapters and attaches existing JSON to MKV.
        add("--no-embed-info-json")
        if (!MetadataOption.Chapters.enabled(mask)) add("--no-embed-chapters")
    }
    if (MetadataOption.Chapters.enabled(mask)) add("--embed-chapters")
    if (MetadataOption.Subtitles.enabled(mask)) {
        add("--write-subs")
        add("--sub-format")
        add("vtt/best")
        add("--convert-subs")
        add("vtt")
    }
    val selected = fields + listOfNotNull(MetadataOption.Json.takeIf { it.enabled(mask) })
    if (selected.isNotEmpty()) {
        add("--extractor-args")
        add("aster:fields=" + selected.joinToString(",") { it.name.lowercase() })
    }
}
