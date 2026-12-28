package dev.aster

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.*

@Composable
fun Transfer(
    model: AsterModel,
    saved: Task,
    batchLabel: String? = null,
    small: Boolean = false,
    actions: @Composable () -> Unit = {},
) {
    val stage = saved.stage
    val task =
        if (stage.active) {
            val live by model.app.liveTransfers.collectAsStateWithLifecycle()
            live[saved.id]?.takeIf { it.stage == stage } ?: saved
        } else saved
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (stage == Stage.Failed) Icon(Icons.Outlined.ErrorOutline, null, tint = palette.error)
        else
            Artwork(
                task.artwork,
                if (small) Modifier.size(42.dp) else Modifier.size(62.dp, 50.dp),
                10,
                task.mode,
            )
        Column(Modifier.weight(1f)) {
            Text(
                task.title,
                maxLines = if (small) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
            val details =
                when {
                    stage == Stage.Failed -> task.detail.ifBlank { "Failed" }
                    small -> task.statusText
                    else ->
                        listOfNotNull(
                                task.mode.name,
                                task.extension.uppercase(),
                                task.quality
                                    ?.takeIf { it > 0 }
                                    ?.let { if (task.mode == Mode.Music) "$it kbps" else "${it}p" },
                                task.stageLabel,
                            )
                            .joinToString(" · ")
                }
            Text(
                details,
                style = MaterialTheme.typography.bodySmall,
                color = if (stage == Stage.Failed) palette.error else palette.onSurfaceVariant,
            )
        }
        if (small && task.percent >= 0)
            Text(
                "${task.percent}%",
                color = palette.primary,
                style = MaterialTheme.typography.labelMedium,
            )
        if (!stage.active || small) actions()
    }
    if (stage.active) {
        Spacer(Modifier.height(12.dp))
        val bar = Modifier.fillMaxWidth().height(6.dp)
        if (task.percent < 0) LinearProgressIndicator(bar)
        else LinearProgressIndicator({ task.percent / 100f }, bar)
        if (!small) {
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    listOfNotNull(
                            batchLabel,
                            if (task.percent >= 0) "${task.percent}%" else null,
                            task.detail.takeIf { stage != Stage.Processing && it.isNotBlank() },
                        )
                        .joinToString(" · "),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                )
                actions()
            }
        }
    }
}

@Composable
private fun QueueSpeed(model: AsterModel) {
    val live by model.app.liveTransfers.collectAsStateWithLifecycle()
    val speed = combinedSpeed(live.values) ?: return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(bottom = 10.dp),
    ) {
        Icon(Icons.Outlined.Download, null, Modifier.size(16.dp), tint = palette.primary)
        Text("$speed total", style = MaterialTheme.typography.labelMedium, color = palette.primary)
    }
}

@Composable
fun Downloads(model: AsterModel, history: Boolean = false, mini: Boolean = false) {
    val list by model.queueStatus.collectAsStateWithLifecycle(QueueStatus())
    var deleting by remember { mutableStateOf<Task?>(null) }
    var filter by
        rememberSaveable(history) {
            mutableStateOf(if (history) DownloadFilter.Completed else DownloadFilter.All)
        }
    var detail by rememberSaveable(history) { mutableStateOf<Long?>(null) }
    val parentId = detail
    val stats by model.playlistStats.collectAsStateWithLifecycle(emptyMap())
    val active = list.running || list.queued
    if (parentId != null) {
        BackHandler { detail = null }
        Row(Modifier.heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ detail = null }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to downloads")
            }
            Text("Playlist", style = asterType.titleLarge)
        }
    } else
        Header(if (history) "History" else "Downloads") {
            if (!history) {
                if (active)
                    IconButton(model::pauseAll) {
                        Icon(Icons.Outlined.PauseCircleOutline, "Pause all")
                    }
                else if (list.paused)
                    IconButton(model::resumeAll) {
                        Icon(Icons.Outlined.PlayCircleOutline, "Resume all")
                    }
            }
        }
    if (!history && list.running) QueueSpeed(model)
    key(filter, parentId) {
        val shown =
            remember(model, filter, parentId) {
                    if (parentId == null) model.downloads(filter) else model.children(parentId)
                }
                .collectAsLazyPagingItems()
        val states = shown.loadState
        LazyColumn(
            contentPadding = PaddingValues(bottom = if (mini) 200.dp else 108.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (parentId != null)
                item(key = "parent", contentType = "playlist") {
                    val header by
                        remember(model, parentId) { model.app.queue.observeTask(parentId) }
                            .collectAsStateWithLifecycle(null)
                    header?.let { PlaylistCard(model, it, stats[it.batch], null) }
                }
            if (!history && parentId == null)
                item(key = "filters", contentType = "filters") {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        DownloadFilter.entries.forEach { label ->
                            Pill(label.name, label == filter, strong = true) {
                                filter = label
                            }
                        }
                    }
                }
            if (!history && parentId == null && list.queued && !list.running)
                item(key = "resume", contentType = "resume") {
                    TextButton(model::start) { Text("Resume queue") }
                }
            if (states.refresh is LoadState.Error || states.prepend is LoadState.Error)
                item(key = "retry", contentType = "retry") {
                    TextButton(shown::retry) { Text("Retry loading downloads") }
                }
            else if (shown.itemCount == 0 && states.refresh is LoadState.Loading)
                item(key = "loading", contentType = "loading") {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            else if (shown.itemCount == 0 && parentId == null)
                item(key = "empty", contentType = "empty") {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 72.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            Icons.Outlined.Download,
                            null,
                            Modifier.size(42.dp),
                            tint = palette.primary,
                        )
                        Text(
                            if (history) "Completed downloads will appear here"
                            else if (filter == DownloadFilter.All) "Downloads will appear here"
                            else "No ${filter.name.lowercase()} downloads",
                            Modifier.padding(top = 12.dp),
                            color = palette.onSurfaceVariant,
                        )
                    }
                }
            items(
                count = shown.itemCount,
                key = shown.itemKey { it.id },
                contentType =
                    shown.itemContentType {
                        if (it.cursor != null) "playlist"
                        else if (it.uri == null) "transfer" else "file"
                    },
            ) { index ->
                val task = shown[index]
                if (task == null) {
                    if (states.append is LoadState.Error || states.prepend is LoadState.Error) {
                        TextButton(shown::retry, Modifier.height(84.dp)) {
                            Text("Retry loading downloads")
                        }
                    } else {
                        Spacer(
                            Modifier.fillMaxWidth()
                                .height(84.dp)
                                .background(palette.surfaceContainer, round)
                        )
                    }
                    return@items
                }
                if (task.cursor != null) {
                    PlaylistCard(model, task, stats[task.batch]) { detail = task.id }
                    return@items
                }
                val stage = task.stage
                Surface(
                    shape = round,
                    color = if (stage == Stage.Failed) palette.error.copy(alpha = .07f) else glass,
                    border =
                        if (stage == Stage.Failed)
                            BorderStroke(1.dp, palette.error.copy(alpha = .32f))
                        else glassEdge,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Transfer(
                            model,
                            task,
                            if (task.id == list.currentId) list.batchLabel else null,
                        ) {
                            TransferActions(model, task) { deleting = task }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { task ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete downloaded file?") },
            text = { Text(task.title) },
            confirmButton = {
                TextButton({
                    model.remove(task, true)
                    deleting = null
                }) {
                    Text("Delete")
                }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun TransferActions(model: AsterModel, task: Task, delete: () -> Unit) {
    val stage = task.stage
    var menu by remember(task.id, stage) { mutableStateOf(false) }
    if (stage != Stage.Publishing) {
        if (stage.active)
            FilledTonalIconButton({ model.change(task, Stage.Paused) }) {
                Icon(Icons.Outlined.Pause, "Pause", tint = palette.primary)
            }
        if (stage.active)
            FilledTonalIconButton({ model.change(task, Stage.Cancelled) }) {
                Icon(Icons.Outlined.Close, "Cancel download")
            }
        if (stage == Stage.Failed || stage == Stage.Paused)
            TextButton(
                { model.change(task, Stage.Queued) },
                contentPadding = PaddingValues(4.dp),
            ) {
                Text(if (stage == Stage.Failed) "Retry" else "Resume")
            }
        if (!stage.active) {
            IconButton({ menu = true }) {
                Icon(Icons.Outlined.MoreVert, "Options")
            }
            if (menu)
                AsterSheet({ menu = false }) {
                    Column(
                        Modifier.fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Transfer(model, task)
                        Surface(shape = round, color = palette.surfaceContainer) {
                            Column(Modifier.padding(horizontal = 14.dp)) {
                                FileOptions(model, task, delete) { menu = false }
                            }
                        }
                    }
                }
        }
    }
}

@Composable
private fun FileOptions(model: AsterModel, task: Task, delete: () -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    val stage = task.stage
    fun launch(intent: Intent) {
        runCatching {
                context.startActivity(
                    Intent.createChooser(
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        null,
                    )
                )
            }
            .onFailure { model.message("Unable to open file") }
    }
    @Composable
    fun option(
        label: String,
        icon: ImageVector,
        destructive: Boolean = false,
        action: () -> Unit,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides if (destructive) palette.error else palette.onSurface
        ) {
            Setting(
                icon,
                label,
                "",
                click = {
                    dismiss()
                    action()
                },
            )
        }
    }
    if (stage == Stage.Queued)
        option("Pause", Icons.Outlined.Pause) {
            model.change(task, Stage.Paused)
        }
    if (stage == Stage.Queued || stage == Stage.Paused)
        option("Cancel", Icons.Outlined.Close) {
            model.change(task, Stage.Cancelled)
        }
    if (stage != Stage.Queued) {
        task.uri?.let { address ->
            val uri = Uri.parse(address)
            option(
                "Open file",
                if (task.mode == Mode.Music) Icons.Outlined.MusicNote
                else Icons.Outlined.PlayCircleOutline,
            ) {
                launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, task.mime))
            }
            option("Open folder", Icons.Outlined.FolderOpen) {
                val folder =
                    if (task.destination.isEmpty())
                        DocumentsContract.buildDocumentUri(
                            "com.android.externalstorage.documents",
                            "primary:" + (task.mode.folder + task.subfolder.orEmpty()).trimEnd('/'),
                        )
                    else
                        Uri.parse(task.destination).let {
                            DocumentsContract.buildDocumentUriUsingTree(
                                it,
                                DocumentsContract.getTreeDocumentId(it),
                            )
                        }
                launch(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(
                            folder,
                            DocumentsContract.Document.MIME_TYPE_DIR,
                        )
                )
            }
            option("Share", Icons.Outlined.Share) {
                launch(
                    Intent(Intent.ACTION_SEND).setType(task.mime).putExtra(Intent.EXTRA_STREAM, uri)
                )
            }
            HorizontalDivider(color = palette.outlineVariant)
        }
        if (stage != Stage.Paused && stage != Stage.Failed)
            option(
                if (stage == Stage.Cancelled) "Retry" else "Download again",
                Icons.Outlined.Refresh,
            ) {
                model.change(task, Stage.Queued)
            }
        option("Remove from history", Icons.Outlined.HistoryToggleOff) {
            model.remove(task, false)
        }
        if (task.uri != null)
            option(
                "Delete file",
                Icons.Outlined.DeleteOutline,
                destructive = true,
                action = delete,
            )
    }
}

@Composable
private fun PlaylistCard(
    model: AsterModel,
    parent: Task,
    stats: PlaylistStats?,
    open: (() -> Unit)?,
) {
    val discovering = parent.stage == Stage.Discovering
    val active = discovering || parent.stage == Stage.Queued || (stats?.pending ?: 0) > 0
    val paused = parent.stage == Stage.Paused || (stats?.paused ?: 0) > 0
    val failed = parent.stage == Stage.Failed || (stats?.failed ?: 0) > 0
    var confirming by rememberSaveable(parent.id) { mutableStateOf(false) }
    Surface(shape = round, color = glass, border = glassEdge, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.then(
                    if (open != null)
                        Modifier.clickable(onClickLabel = "View videos", onClick = open)
                    else Modifier
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Artwork(parent.artwork, Modifier.size(56.dp), 12, parent.mode)
                Column(Modifier.weight(1f)) {
                    Text(
                        parent.title,
                        style = asterType.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val label =
                        when (parent.stage) {
                            Stage.Discovering -> parent.detail.ifBlank { "Discovering videos…" }
                            Stage.Failed -> "Discovery failed"
                            Stage.Queued -> "Playlist queued"
                            Stage.Paused -> "Discovery paused"
                            Stage.Cancelled -> "Cancelled"
                            else -> "Playlist · ${stats?.total?:parent.cursor} videos"
                        }
                    Text(
                        label,
                        style = asterType.bodySmall,
                        color =
                            if (parent.stage == Stage.Failed) palette.error
                            else palette.onSurfaceVariant,
                    )
                }
                if (open != null) Icon(Icons.Outlined.ChevronRight, "View videos")
            }
            if (discovering) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (stats != null && stats.total > 0 && (active || paused))
                LinearProgressIndicator(
                    { (stats.done + stats.skipped).toFloat() / stats.total },
                    Modifier.fillMaxWidth(),
                )
            if (stats != null)
                Text(
                    buildList {
                            add("${stats.done} downloaded")
                            if (stats.pending > 0) add("${stats.pending} pending")
                            if (stats.paused > 0) add("${stats.paused} paused")
                            if (stats.failed > 0) add("${stats.failed} failed")
                            if (stats.skipped > 0) add("${stats.skipped} skipped")
                            if (stats.cancelled > 0) add("${stats.cancelled} cancelled")
                        }
                        .joinToString(" · "),
                    style = asterType.bodySmall,
                    color = palette.onSurfaceVariant,
                )
            if (active || paused || failed)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (failed)
                        TextButton({ model.controlPlaylist(parent, Stage.Failed) }) {
                            Text("Retry")
                        }
                    if (active)
                        TextButton({ model.controlPlaylist(parent, Stage.Paused) }) {
                            Text("Pause")
                        }
                    else if (paused)
                        TextButton({ model.controlPlaylist(parent, Stage.Queued) }) {
                            Text("Resume")
                        }
                    TextButton({ confirming = true }) { Text("Cancel") }
                }
        }
    }
    if (confirming)
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Cancel playlist?") },
            text = {
                Text("Stop discovering and downloading videos. Completed files will be kept.")
            },
            confirmButton = {
                TextButton({
                    confirming = false
                    model.controlPlaylist(parent, Stage.Cancelled)
                }) {
                    Text("Cancel playlist")
                }
            },
            dismissButton = { TextButton({ confirming = false }) { Text("Keep downloading") } },
        )
}
