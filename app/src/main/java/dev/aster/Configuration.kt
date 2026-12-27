package dev.aster

import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
private fun MediaHeading(media: Preview) {
    Surface(shape = round, color = palette.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Artwork(media.thumbnail, Modifier.size(74.dp, if (media.playlist) 74.dp else 56.dp))
            Column {
                Text(
                    media.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                            media.creator.takeIf { it.isNotBlank() },
                            if (media.playlist) "${media.entries.size} items"
                            else if (media.duration > 0) duration(media.duration) else null,
                        )
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun CheckRow(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { change(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, change)
        Text(title, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Configuration(
    model: AsterModel,
    media: Preview,
    video: Boolean,
    count: Int,
    dismiss: () -> Unit,
    submit: (DownloadConfig) -> Unit,
) {
    val prefs by model.prefs.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(if (video) Mode.Video else Mode.Music) }
    var format by rememberSaveable(mode) { mutableStateOf(mode.extension) }
    var quality by rememberSaveable(mode) { mutableIntStateOf(0) }
    var folder by rememberSaveable(mode) { mutableStateOf(prefs[mode.folderKey()].orEmpty()) }
    var rememberFolder by rememberSaveable { mutableStateOf(true) }
    var filename by rememberSaveable { mutableStateOf(media.title) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var embed by rememberSaveable { mutableStateOf(prefs[embedTags] != false) }
    val picker = folderPicker(model) { folder = it }
    val music = mode == Mode.Music
    fun qualityLabel(q: Int) = if (q == 0) "Best available" else if (music) "$q kbps" else "${q}p"
    var pending by rememberSaveable { mutableStateOf<Boolean?>(null) }
    fun save(queue: Boolean) {
        if (rememberFolder) model.set(mode.folderKey(), folder)
        submit(DownloadConfig(mode, format, quality, folder, filename.trim(), embed, queue))
    }
    fun confirm(queue: Boolean) {
        if (prefs[askLocation] == true) pending = queue else save(queue)
    }
    pending?.let { queue ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Save to this folder?") },
            text = { Text(folderLabel(folder, mode)) },
            confirmButton = {
                TextButton({
                    pending = null
                    save(queue)
                }) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton({
                    pending = null
                    picker.launch(null)
                }) {
                    Text("Change folder")
                }
            },
        )
    }
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.surfaceContainerLow,
        shape =
            androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Column(
                Modifier.weight(1f, false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MediaHeading(media)
                ModeSelector(mode) { mode = it }
                Text("Format", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (if (music) listOf("mp3", "m4a", "opus", "original") else listOf("mp4", "mkv"))
                        .forEach { f ->
                            Pill(
                                when (f) {
                                    "opus" -> "Opus"
                                    "original" -> "Original audio"
                                    else -> f.uppercase()
                                },
                                format == f,
                            ) {
                                format = f
                                if (f == "original") quality = 0
                            }
                        }
                }
                if (format != "original") {
                    Text("Quality", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (if (music) listOf(0, 320, 256, 192, 128)
                            else listOf(0, 2160, 1080, 720, 480))
                            .forEach { q -> Pill(qualityLabel(q), quality == q) { quality = q } }
                    }
                } else
                    Text(
                        "Keep the original audio stream without conversion.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                Setting(
                    Icons.Outlined.Folder,
                    "Save to",
                    folderLabel(folder, mode),
                    { picker.launch(null) },
                ) {
                    Icon(Icons.Outlined.ChevronRight, null)
                }
                if (folder.isNotEmpty()) TextButton({ folder = "" }) { Text("Use default folder") }
                CheckRow("Remember this location", rememberFolder) { rememberFolder = it }
                if (!media.playlist) {
                    Text("Filename", style = MaterialTheme.typography.labelLarge)
                    TextField(
                        filename,
                        { filename = it },
                        Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = round,
                        colors = fieldColors(),
                        suffix = { if (format != "original") Text(".$format") },
                        trailingIcon = {
                            IconButton({ filename = media.title }) {
                                Icon(Icons.Outlined.Refresh, "Reset filename")
                            }
                        },
                    )
                }
                Surface(
                    onClick = { expanded = !expanded },
                    shape = round,
                    color = palette.surfaceContainer,
                ) {
                    Row(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(
                            "Advanced options",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Icon(
                            if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            null,
                        )
                    }
                }
                if (expanded) CheckRow("Embed thumbnails and metadata", embed) { embed = it }
                Spacer(Modifier.height(4.dp))
            }
            HorizontalDivider()
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    format.uppercase() +
                        " • " +
                        qualityLabel(quality) +
                        if (media.playlist) " • $count items" else "",
                    color = palette.onSurfaceVariant,
                    fontFamily = mono,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        { confirm(true) },
                        Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                    ) {
                        Text("Add to queue")
                    }
                    Button({ confirm(false) }, Modifier.weight(1f).heightIn(min = 48.dp)) {
                        ActionLabel(Icons.Outlined.Download, "Download")
                    }
                }
            }
        }
    }
}

@Composable
fun ColumnScope.Playlist(
    model: AsterModel,
    media: Preview,
    selected: Set<Int>,
    select: (Set<Int>) -> Unit,
    skip: Boolean,
    onSkip: (Boolean) -> Unit,
    back: () -> Unit,
    next: () -> Unit,
) {
    BackHandler { back() }
    val prefs by model.prefs.collectAsStateWithLifecycle()
    val mode = if (prefs[defaultVideo] == true) Mode.Video else Mode.Music
    val destination = prefs[mode.folderKey()].orEmpty()
    val keys by
        remember(mode, destination) { model.app.queue.archivedKeys(mode, destination) }
            .collectAsStateWithLifecycle(emptyList())
    val archived = remember(keys) { keys.toSet() }
    var search by rememberSaveable { mutableStateOf("") }
    var options by rememberSaveable { mutableStateOf(false) }
    val entries = media.entries
    val shown =
        remember(media, search) {
            entries.indices.filter { entries[it].title.contains(search, true) }
        }
    Row(Modifier.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
        Text("Playlist", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
        TextButton({
            select(entries.indices.toSet())
            next()
        }) {
            Text("Download all")
        }
    }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { MediaHeading(media) }
        item {
            TextField(
                search,
                { search = it },
                Modifier.fillMaxWidth(),
                shape = CircleShape,
                colors = fieldColors(),
                placeholder = { Text("Search within playlist") },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                singleLine = true,
            )
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("Select all") { select(selected + shown) }
                Pill("Deselect all") { select(selected - shown.toSet()) }
                Pill("Invert") {
                    select((selected - shown.toSet()) + shown.filterNot { it in selected })
                }
                Pill("Skip downloaded", skip) { onSkip(!skip) }
            }
        }
        item {
            Surface(
                onClick = { options = !options },
                shape = round,
                color = palette.surfaceContainerLow,
            ) {
                Row(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(
                        "Playlist options",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Icon(Icons.Outlined.Tune, null)
                }
            }
            if (options) {
                Text(
                    "Downloaded status uses the default $mode folder. Final checks use your chosen mode and folder.",
                    style = MaterialTheme.typography.bodySmall,
                )
                CheckRow(
                    "Create playlist subfolders in default folders",
                    prefs[playlistFolders] == true,
                ) {
                    model.set(playlistFolders, it)
                }
            }
        }
        if (shown.isEmpty()) item { Text("No matching items") }
        items(shown, key = { it }) { i ->
            val entry = entries[i]
            val downloaded = entry.key in archived
            val checked = i in selected
            fun toggle() {
                select(if (checked) selected - i else selected + i)
            }
            Row(
                Modifier.fillMaxWidth().clickable { toggle() }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked, { toggle() })
                Artwork(entry.thumbnail, Modifier.size(64.dp, 44.dp))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(
                        "%02d  %s".format(i + 1, entry.title),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(
                                if (entry.duration > 0) duration(entry.duration) else null,
                                if (downloaded) "Downloaded"
                                else if (!validUrl(entry.url)) "Unavailable" else null,
                            )
                            .joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (downloaded)
                    Icon(Icons.Outlined.CheckCircle, "Downloaded", tint = palette.primary)
            }
        }
    }
    HorizontalDivider()
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${selected.size} of ${entries.size} selected",
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
        )
        Button(next, enabled = selected.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Download selected")
        }
    }
}
