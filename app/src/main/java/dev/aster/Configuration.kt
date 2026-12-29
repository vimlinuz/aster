package dev.aster

import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
private fun MediaHeading(media: Preview) {
    Surface(
        color = androidx.compose.ui.graphics.Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(vertical = 8.dp),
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
                            if (media.playlist) media.itemLabel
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

@Composable
internal fun AdvancedOptions(
    scroll: ScrollableState,
    summary: String,
    expanded: Boolean,
    toggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val instant = LocalReducedMotion.current
    val previewHeight = with(LocalDensity.current) { 220.dp.roundToPx() }
    var opening by remember { mutableStateOf(false) }
    Surface(
        Modifier.fillMaxWidth().onGloballyPositioned { card ->
            // Scroll only the hidden part of the first few rows, once per tap.
            if (opening && expanded && card.size.height >= previewHeight) {
                opening = false
                val hidden = previewHeight - card.boundsInWindow().height
                if (hidden > 0)
                    scope.launch {
                        if (instant) scroll.scrollBy(hidden) else scroll.animateScrollBy(hidden)
                    }
            }
        },
        shape = round,
        color = glass,
        border = glassEdge,
    ) {
        Column(Modifier.padding(horizontal = 14.dp)) {
            Setting(
                Icons.Outlined.Tune,
                "Advanced options",
                summary,
                {
                    opening = !expanded
                    toggle()
                },
                expanded = expanded,
            ) {
                ExpandArrow(expanded)
            }
            Reveal(expanded, alignment = Alignment.Top) {
                HorizontalDivider(color = palette.outlineVariant)
                Column(
                    Modifier.padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun MetadataRow(
    label: String,
    state: ToggleableState,
    note: String? = null,
    toggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .triStateToggleable(state, role = Role.Checkbox, onClick = toggle)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = asterType.bodyMedium)
            if (note != null)
                Text(note, style = asterType.bodySmall, color = palette.onSurfaceVariant)
        }
        TriStateCheckbox(state, onClick = null)
    }
}

@Composable
private fun MetadataGroup(
    title: String,
    description: String,
    choices: List<MetadataOption>,
    mask: Int,
    update: (Int) -> Unit,
) {
    val count = choices.count { it.enabled(mask) }
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.onSurface.copy(alpha = .045f))
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    title,
                    Modifier.weight(1f).semantics { heading() },
                    style = asterType.titleSmall,
                )
                Text(
                    "$count of ${choices.size}",
                    style = asterType.labelMedium,
                    color = if (count == 0) palette.onSurfaceVariant else palette.primary,
                )
            }
            Text(description, style = asterType.bodySmall, color = palette.onSurfaceVariant)
        }
        HorizontalDivider(
            Modifier.padding(horizontal = 12.dp),
            color = palette.onSurface.copy(alpha = .10f),
        )
        choices.forEach { extra ->
            val note =
                when (extra) {
                    MetadataOption.Subtitles -> "One available track in VTT format"
                    MetadataOption.Json -> "Descriptive fields only"
                    else -> null
                }
            MetadataRow(extra.label, ToggleableState(extra.enabled(mask)), note) {
                update(mask xor extra.bit)
            }
        }
    }
}

@Composable
internal fun MetadataChoices(mask: Int, customFolder: Boolean? = null, update: (Int) -> Unit) {
    val state =
        when (mask) {
            0 -> ToggleableState.Off
            MetadataOption.all -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MetadataRow("Select all", state) {
            update(if (state == ToggleableState.On) 0 else MetadataOption.all)
        }
        MetadataGroup(
            "Embed in media",
            "Added to the media file when supported.",
            MetadataOption.embedded,
            mask,
            update,
        )
        val location =
            when (customFolder) {
                true -> "Saved in the chosen folder."
                false -> "Saved in Downloads/Aster."
                null -> "Saved in the chosen folder or Downloads/Aster."
            }
        MetadataGroup("Save separate files", location, MetadataOption.separate, mask, update)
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
    selectVideos: () -> Unit,
    picking: Boolean,
) {
    val prefs by model.prefs.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(if (video) Mode.Video else Mode.Music) }
    var format by rememberSaveable(mode) { mutableStateOf(mode.defaultFormat) }
    var quality by rememberSaveable(mode) { mutableIntStateOf(0) }
    var folder by rememberSaveable(mode) { mutableStateOf(prefs[mode.folderKey()].orEmpty()) }
    var rememberFolder by rememberSaveable { mutableStateOf(true) }
    var filename by rememberSaveable { mutableStateOf(media.title) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var metadata by rememberSaveable { mutableIntStateOf(prefs.downloadMetadata()) }
    val picker = folderPicker(model) { folder = it }
    val music = mode == Mode.Music
    fun qualityLabel(q: Int) = if (q == 0) "Best quality" else if (music) "$q kbps" else "${q}p"
    var pending by rememberSaveable { mutableStateOf<Boolean?>(null) }
    fun save(queue: Boolean) {
        if (rememberFolder) model.set(mode.folderKey(), folder)
        submit(DownloadConfig(mode, format, quality, folder, filename.trim(), metadata, queue))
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
    val scroll = rememberScrollState()
    GlassSheet(model, dismiss, scroll = false) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Column(
                Modifier.weight(1f, false).verticalScroll(scroll).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MediaHeading(media)
                if (media.summary && !picking) TextButton(selectVideos) { Text("Select videos") }
                ModeSelector(mode) { mode = it }
                Text("Output format", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (if (music) listOf("original", "mp3", "m4a", "opus") else listOf("mp4", "mkv"))
                        .forEach { f ->
                            Pill(
                                when (f) {
                                    "opus" -> "Opus"
                                    "original" -> "Original"
                                    else -> f.uppercase()
                                },
                                format == f,
                                strong = true,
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
                            .forEach { q ->
                                Pill(qualityLabel(q), quality == q, strong = true) { quality = q }
                            }
                    }
                } else
                    Text(
                        "Keep the original audio stream without conversion.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                Surface(shape = round, color = glass, border = glassEdge) {
                    Column(Modifier.padding(horizontal = 14.dp)) {
                        Setting(
                            Icons.Outlined.Folder,
                            "Save location",
                            folderLabel(folder, mode),
                            { picker.launch(null) },
                        ) {
                            Icon(Icons.Outlined.ChevronRight, null)
                        }
                        HorizontalDivider(color = palette.outlineVariant)
                        val wifi = prefs[wifiOnly] == true
                        Setting(
                            Icons.Outlined.Wifi,
                            "Wi-Fi only",
                            "Wait for a Wi-Fi connection",
                            { model.set(wifiOnly, !wifi) },
                        ) {
                            Checkbox(wifi, null)
                        }
                    }
                }
                if (folder.isNotEmpty()) TextButton({ folder = "" }) { Text("Use default folder") }
                if (folder.isNotEmpty())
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
                val enabledCount = MetadataOption.entries.count { it.enabled(metadata) }
                AdvancedOptions(
                    scroll,
                    if (enabledCount == 0) "Metadata and extra files off"
                    else "$enabledCount of ${MetadataOption.entries.size} extras selected",
                    expanded,
                    { expanded = !expanded },
                ) {
                    MetadataChoices(metadata, folder.isNotEmpty()) { metadata = it }
                }
                Spacer(Modifier.height(4.dp))
            }
            Surface(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                shape = CircleShape,
                color = palette.surfaceContainerHigh.copy(alpha = .94f),
                border = glassEdge,
                shadowElevation = 4.dp,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(dismiss) { Icon(Icons.Outlined.Close, "Close") }
                    Text(
                        when {
                            media.summary && !picking -> media.itemLabel
                            media.playlist -> format.uppercase()
                            format == "original" -> "Original"
                            else -> qualityLabel(quality)
                        },
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton({ confirm(true) }) {
                        Icon(Icons.Outlined.AddToQueue, "Add to queue")
                    }
                    ActionButton(
                        { confirm(false) },
                        Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Text(
                            if (media.summary && !picking) "Download all"
                            else if (media.playlist) "Download $count"
                            else if (format == "original") "Download"
                            else "Download ${format.uppercase()}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.Playlist(
    model: AsterModel,
    media: Preview,
    mode: Mode,
    selection: PlaylistSelection,
    skip: Boolean,
    onSkip: (Boolean) -> Unit,
    back: () -> Unit,
    next: () -> Unit,
    loading: Boolean,
    failed: Boolean,
    retry: () -> Unit,
) {
    BackHandler { back() }
    val prefs by model.prefs.collectAsStateWithLifecycle()
    val destination = prefs[mode.folderKey()].orEmpty()
    val archived by
        remember(mode, destination) {
                model.app.queue
                    .archivedKeys(mode, destination)
                    .map { it.toSet() }
                    .flowOn(Dispatchers.Default)
            }
            .collectAsStateWithLifecycle(emptySet())
    var search by rememberSaveable { mutableStateOf("") }
    var options by rememberSaveable { mutableStateOf(false) }
    val filter = if (options) search else ""
    var query by remember { mutableStateOf(filter) }
    val scroll = rememberLazyListState()
    LaunchedEffect(filter) {
        if (filter != query) {
            if (filter.isNotEmpty()) delay(180)
            query = filter
            scroll.scrollToItem(0)
        }
    }
    val pages =
        remember(model, selection.session, query) { model.pickerPages(selection.session, query) }
            .collectAsLazyPagingItems()
    val scope = rememberCoroutineScope()
    var changing by remember { mutableStateOf(false) }
    fun change(action: PickAction) {
        if (changing) return
        changing = true
        scope.launch {
            try {
                model.chooseVideos(action, filter)
            } catch (e: android.database.sqlite.SQLiteException) {
                model.message("Could not update the selection. Try again.")
            } finally {
                changing = false
            }
        }
    }
    Row(Modifier.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
        Spacer(Modifier.weight(1f))
        Text(
            if (loading) playlistLoadingLabel(selection.loaded, media.total)
            else if (failed) "${selection.loaded} loaded" else "${selection.count} selected",
            style = asterType.labelSmall,
        )
        IconToggleButton(options, { options = it }) {
            Icon(Icons.Outlined.Tune, "Playlist options")
        }
    }
    if (loading) {
        val total = media.total
        if (selection.loaded > 0 && total != null && total > selection.loaded) {
            LinearProgressIndicator(
                progress = { selection.loaded.toFloat() / total },
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (!LocalReducedMotion.current) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (selection.loaded == 0) {
            var waiting by remember(selection.session) { mutableStateOf(false) }
            LaunchedEffect(selection.session) {
                delay(5000)
                waiting = true
            }
            if (waiting)
                Text(
                    "Still waiting for the first videos. You can go back and try again.",
                    style = asterType.bodySmall,
                    color = palette.onSurfaceVariant,
                )
        }
    } else if (failed) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (selection.loaded == 0) "Could not load the playlist."
                else "Could not load more videos. Your selections are still here.",
                Modifier.weight(1f),
            )
            TextButton(retry) { Text("Retry") }
        }
    }
    LazyColumn(
        Modifier.weight(1f),
        state = scroll,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "heading", contentType = "heading") { MediaHeading(media) }
        if (
            !loading &&
                (changing ||
                    query != filter ||
                    (!failed && pages.loadState.refresh is LoadState.Loading))
        )
            item(key = "loading", contentType = "loading") {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        item(key = "options", contentType = "options") {
            Reveal(options) {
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill(if (loading || failed) "Select loaded" else "Select all") {
                    change(PickAction.All)
                }
                Pill("Clear selection") { change(PickAction.Clear) }
                if (options) Pill("Invert") { change(PickAction.Invert) }
                if (options) Pill("Skip downloaded", skip) { onSkip(!skip) }
            }
            Reveal(options) {
                Text(
                    "Downloaded status uses the saved $mode folder. Final checks use your chosen mode and folder.",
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
        if (pages.loadState.hasError)
            item { TextButton(pages::retry) { Text("Retry loading videos") } }
        else if (
            pages.itemCount == 0 &&
                !loading &&
                !failed &&
                pages.loadState.refresh is LoadState.NotLoading &&
                query == filter
        )
            item { Text(if (query.isEmpty()) "This playlist is empty." else "No matching items") }
        items(
            count = pages.itemCount,
            key = pages.itemKey { it.position },
            contentType = { "video" },
        ) { index ->
            val row = pages[index]
            if (row == null) {
                Spacer(Modifier.height(64.dp))
                return@items
            }
            val i = row.position
            val entry = row.entry
            val downloaded = entry.key in archived
            val checked = i in selection
            fun toggle() {
                model.toggleVideo(selection.session, i)
            }
            Row(
                Modifier.fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                    .background(if (checked) palette.primary.copy(alpha = .105f) else glass)
                    .border(
                        1.dp,
                        palette.primary.copy(alpha = if (checked) .22f else .05f),
                        androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    )
                    .clickable(enabled = row.available && !changing) { toggle() }
                    .padding(start = 10.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(entry.thumbnail, Modifier.size(64.dp, 44.dp), scrolling = scroll)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(
                        remember(i, entry.title) {
                            (i + 1).toString().padStart(2, '0') + "  " + entry.title
                        },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(
                                if (entry.duration > 0) duration(entry.duration) else null,
                                if (downloaded) "Downloaded"
                                else if (!row.available) "Unavailable" else null,
                            )
                            .joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (downloaded)
                    Icon(Icons.Outlined.CheckCircle, "Downloaded", tint = palette.primary)
                Checkbox(checked, { toggle() }, enabled = row.available && !changing)
            }
        }
    }
    Surface(
        Modifier.padding(vertical = 12.dp),
        shape = CircleShape,
        color = palette.surfaceContainerHigh.copy(alpha = .94f),
        border = glassEdge,
        shadowElevation = 4.dp,
    ) {
        Row(Modifier.fillMaxWidth().padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.Outlined.Close, "Close selection") }
            Text(
                "${selection.count} selected",
                Modifier.weight(1f),
                style = asterType.labelMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            ActionButton(
                next,
                enabled = selection.count > 0 && !changing,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) {
                ActionLabel(Icons.Outlined.Download, "Download ${selection.count}")
            }
        }
    }
}
