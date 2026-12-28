package dev.aster

import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
private fun <T> Choices(
    title: String,
    values: List<T>,
    selected: T,
    label: (T) -> String = { it.toString() },
    change: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = asterType.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            values.forEach { value ->
                Pill(label(value), selected == value, strong = true) { change(value) }
            }
        }
    }
}

@Composable
internal fun ConvertPage(model: AsterModel, mini: Boolean) {
    val app = model.app
    val converter = app.conversions
    val status by converter.status.collectAsStateWithLifecycle()
    val recent by converter.recent.collectAsStateWithLifecycle(emptyList())
    val files by model.localFiles.collectAsStateWithLifecycle()
    val reading by model.readingFiles.collectAsStateWithLifecycle()
    val busy = status?.running == true
    var mode by rememberSaveable { mutableStateOf(Mode.Music) }
    val audio = mode == Mode.Music
    var format by rememberSaveable(mode) { mutableStateOf(mode.extension) }
    var rate by rememberSaveable(format) { mutableIntStateOf(0) }
    var hz by rememberSaveable(format) { mutableIntStateOf(0) }
    var channels by rememberSaveable(format) { mutableIntStateOf(0) }
    var height by rememberSaveable(mode) { mutableIntStateOf(0) }
    var fps by rememberSaveable(mode) { mutableIntStateOf(0) }
    var quality by rememberSaveable(mode) { mutableStateOf("Auto") }
    var videoCodec by rememberSaveable(format) { mutableStateOf("Auto") }
    var audioCodec by rememberSaveable(format) { mutableStateOf("Auto") }
    var mute by rememberSaveable(mode) { mutableStateOf(false) }
    var tags by rememberSaveable { mutableStateOf(true) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var folder by rememberSaveable { mutableStateOf("") }
    val directory = folderPicker(model) { folder = it }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            model.addLocalFiles(uris)
        }
    fun add() {
        picker.launch(if (audio) arrayOf("audio/*", "video/*") else arrayOf("video/*"))
    }
    fun launch(intent: Intent) {
        runCatching {
                app.startActivity(
                    Intent.createChooser(
                            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            null,
                        )
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            .onFailure { model.message("Could not open file") }
    }
    val scroll = rememberLazyListState()
    val requestedMode by model.requestedConversionMode.collectAsStateWithLifecycle()
    LaunchedEffect(requestedMode) {
        requestedMode?.let {
            mode = it
            scroll.scrollToItem(0)
            model.requestedConversionMode.value = null
        }
    }
    LaunchedEffect(busy) { if (busy) scroll.scrollToItem(0) }
    val instant = LocalReducedMotion.current
    Header("Convert")
    LazyColumn(
        state = scroll,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = if (mini) 180.dp else 100.dp),
    ) {
        status?.let { state ->
            item {
                Surface(shape = round, color = glass, border = glassEdge) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(state.text, style = asterType.bodyMedium)
                        if (state.running) {
                            if (state.percent < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                            else SmoothProgress(state.percent / 100f)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (state.percent >= 0)
                                    Text("${state.percent}%", style = asterType.labelLarge)
                                Spacer(Modifier.weight(1f))
                                TextButton({ converter.cancel() }) { Text("Cancel conversion") }
                            }
                        } else TextButton({ converter.status.value = null }) { Text("Dismiss") }
                    }
                }
            }
        }
        if (!busy) {
            item { ModeSelector(mode, "Audio") { mode = it } }
            item {
                Surface(
                    onClick = ::add,
                    enabled = !reading,
                    modifier =
                        if (instant) Modifier.fillMaxWidth()
                        else Modifier.fillMaxWidth().animateContentSize(tween(210)),
                    shape = round,
                    color = glass,
                    border = glassEdge,
                ) {
                    Column(
                        Modifier.padding(
                            vertical = if (files.isEmpty()) 26.dp else 12.dp,
                            horizontal = 12.dp,
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.Outlined.AddCircleOutline,
                            null,
                            Modifier.size(32.dp),
                            tint = palette.primary,
                        )
                        Text(
                            if (reading) "Reading files…"
                            else if (files.isEmpty()) "Add files" else "Add more files",
                            style = asterType.titleMedium,
                        )
                        Text(
                            if (audio) "Choose audio or extract sound from video"
                            else "Choose videos from your device",
                            style = asterType.bodySmall,
                            color = palette.onSurfaceVariant,
                        )
                    }
                }
            }
            items(files, key = { it.uri.toString() }) { file ->
                Row(
                    if (instant) Modifier else Modifier.animateItem(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        file.name,
                        Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = asterType.bodyMedium,
                    )
                    IconButton({ model.localFiles.value = files - file }) {
                        Icon(Icons.Outlined.Close, "Remove ${file.name}")
                    }
                }
            }
            item(key = "format") {
                Crossfade(
                    audio,
                    animationSpec = if (instant) snap() else tween(190),
                    label = "Conversion options",
                ) { audioMode ->
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Choices(
                            "Output format",
                            if (audioMode) audioFormats else videoFormats,
                            format,
                            { it.uppercase() },
                        ) {
                            format = it
                        }
                        if (audioMode) {
                            if (format !in listOf("flac", "wav")) {
                                Choices(
                                    "Bitrate",
                                    listOf(0, 128, 192, 256, 320),
                                    rate,
                                    { if (it == 0) "Auto" else "$it kbps" },
                                ) {
                                    rate = it
                                }
                            }
                            if (rate > 0 && files.isNotEmpty() && files.all { it.durationMs > 0 }) {
                                val size = files.sumOf { it.durationMs } * rate / 8
                                Text(
                                    "Estimated audio size · " +
                                        Formatter.formatShortFileSize(app, size),
                                    style = asterType.bodySmall,
                                )
                            }
                        } else {
                            Choices(
                                "Quality",
                                listOf("Auto", "High", "Balanced", "Small"),
                                quality,
                            ) {
                                quality = it
                            }
                            Choices(
                                "Resolution",
                                listOf(0, 1080, 720, 480),
                                height,
                                { if (it == 0) "Original" else "Up to ${it}p" },
                            ) {
                                height = it
                            }
                        }
                    }
                }
            }
            item {
                Surface(shape = round, color = glass, border = glassEdge) {
                    Column(
                        Modifier.padding(horizontal = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Setting(
                            Icons.Outlined.Tune,
                            "Advanced options",
                            if (expanded) ""
                            else if (audio) "Sample rate, channels, metadata"
                            else "Codecs, frame rate, audio",
                            { expanded = !expanded },
                        ) {
                            ExpandArrow(expanded)
                        }
                        Reveal(expanded) {
                            if (audio) {
                                if (format != "opus")
                                    Choices(
                                        "Sample rate",
                                        listOf(0, 44100, 48000),
                                        hz,
                                        { if (it == 0) "Auto" else "$it Hz" },
                                    ) {
                                        hz = it
                                    }
                                Choices(
                                    "Channels",
                                    listOf(0, 1, 2),
                                    channels,
                                    { listOf("Auto", "Mono", "Stereo")[it] },
                                ) {
                                    channels = it
                                }
                            } else {
                                Choices(
                                    "Video codec",
                                    listOf("Auto") + videoCodecs(format),
                                    videoCodec,
                                ) {
                                    videoCodec = it
                                }
                                Choices(
                                    "Frame rate",
                                    listOf(0, 24, 30, 60),
                                    fps,
                                    { if (it == 0) "Original" else "$it fps" },
                                ) {
                                    fps = it
                                }
                                CheckRow("Remove audio", mute) { mute = it }
                                if (!mute)
                                    Choices(
                                        "Audio codec",
                                        listOf("Auto") + audioCodecs(format),
                                        audioCodec,
                                    ) {
                                        audioCodec = it
                                    }
                            }
                            CheckRow("Keep metadata and supported cover art", tags) { tags = it }
                        }
                        HorizontalDivider(color = palette.outlineVariant)
                        Setting(
                            Icons.Outlined.Folder,
                            "Save location",
                            folderLabel(folder, mode),
                            { directory.launch(null) },
                        ) {
                            if (folder.isNotEmpty())
                                IconButton({ folder = "" }) {
                                    Icon(Icons.Outlined.RestartAlt, "Use default folder")
                                }
                        }
                    }
                }
            }
            item {
                ActionButton(
                    {
                        val options =
                            Conversion(
                                format,
                                rate,
                                hz,
                                channels,
                                height,
                                fps,
                                quality,
                                mute,
                                tags,
                                videoCodec,
                                audioCodec,
                            )
                        converter.start(Batch(files, options, folder))
                    },
                    Modifier.fillMaxWidth().heightIn(min = 54.dp),
                    enabled = files.isNotEmpty() && !reading,
                ) {
                    ActionLabel(
                        Icons.Outlined.Autorenew,
                        if (files.size <= 1) "Convert" else "Convert ${files.size} files",
                    )
                }
            }
            item {
                Text(
                    "Auto reuses compatible streams. Originals stay unchanged.",
                    style = asterType.bodySmall,
                    color = palette.onSurfaceVariant,
                )
            }
        }
        if (recent.isNotEmpty()) item { Text("Recent conversions", style = asterType.titleMedium) }
        items(recent) { result ->
            Setting(
                Icons.AutoMirrored.Outlined.InsertDriveFile,
                result.name,
                "Open file",
                {
                    launch(Intent(Intent.ACTION_VIEW).setDataAndType(result.uri, result.mime))
                },
            ) {
                Row {
                    IconButton({
                        launch(
                            Intent(Intent.ACTION_SEND)
                                .setType(result.mime)
                                .putExtra(Intent.EXTRA_STREAM, result.uri)
                        )
                    }) {
                        Icon(Icons.Outlined.Share, "Share ${result.name}")
                    }
                    IconButton({ converter.forget(result.uri) }) {
                        Icon(Icons.Outlined.Close, "Remove ${result.name} from recents")
                    }
                }
            }
        }
    }
}
