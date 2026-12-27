package dev.aster

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

@Composable
fun Transfer(
    task: Task,
    rows: List<Task>,
    small: Boolean = false,
    actions: @Composable () -> Unit = {},
) {
    val stage = task.stage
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
                    small -> stage.name + "  " + task.detail
                    else ->
                        listOfNotNull(
                                task.mode.name,
                                task.extension.uppercase(),
                                task.quality
                                    ?.takeIf { it > 0 }
                                    ?.let { if (task.mode == Mode.Music) "$it kbps" else "${it}p" },
                                stage.name,
                            )
                            .joinToString(" · ")
                }
            Text(
                details,
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (stage == Stage.Failed) palette.onErrorContainer
                    else palette.onSurfaceVariant,
            )
        }
        if (small && task.percent >= 0)
            Text(
                "${task.percent}%",
                color = palette.primary,
                style = MaterialTheme.typography.labelMedium,
            )
        actions()
    }
    if (stage.active) {
        Spacer(Modifier.height(12.dp))
        val bar = Modifier.fillMaxWidth().height(6.dp)
        if (task.percent < 0) LinearProgressIndicator(bar)
        else LinearProgressIndicator({ task.percent / 100f }, bar)
        if (!small) {
            val batch = rows.filter { it.batch == task.batch }
            Text(
                listOfNotNull(
                        if (batch.size > 1) "Item ${batch.indexOf(task)+1} of ${batch.size}"
                        else null,
                        if (task.percent >= 0) "${task.percent}%" else null,
                        task.detail.takeIf { it.isNotBlank() },
                    )
                    .joinToString(" · "),
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
fun Downloads(model: AsterModel, rows: List<Task>) {
    var deleting by remember { mutableStateOf<Task?>(null) }
    var filter by rememberSaveable { mutableStateOf("All") }
    val context = LocalContext.current
    val active = rows.any { it.stage.active || it.stage == Stage.Queued }
    Header("Downloads") {
        if (active)
            IconButton(model::pauseAll) { Icon(Icons.Outlined.PauseCircleOutline, "Pause all") }
        else if (rows.any { it.stage == Stage.Paused })
            IconButton(model::resumeAll) { Icon(Icons.Outlined.PlayCircleOutline, "Resume all") }
    }
    val shown =
        rows
            .filter {
                when (filter) {
                    "Active" -> it.stage.active || it.stage in listOf(Stage.Queued, Stage.Paused)
                    "Completed" -> it.stage == Stage.Completed
                    "Failed" -> it.stage == Stage.Failed
                    else -> true
                }
            }
            .sortedBy { if (it.stage.active) 0 else if (it.stage == Stage.Queued) 1 else 2 }
    key(filter) {
        LazyColumn(
            contentPadding = PaddingValues(bottom = 108.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    listOf("All", "Active", "Completed", "Failed").forEach { label ->
                        Pill(if (label == filter) "✓  $label" else label, label == filter) {
                            filter = label
                        }
                    }
                }
            }
            if (rows.any { it.stage == Stage.Queued } && rows.none { it.stage.active })
                item { TextButton(model::start) { Text("Resume queue") } }
            if (shown.isEmpty())
                item {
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
                            if (filter == "All") "Downloads will appear here"
                            else "No ${filter.lowercase()} downloads",
                            Modifier.padding(top = 12.dp),
                            color = palette.onSurfaceVariant,
                        )
                    }
                }
            items(shown, key = { it.id }) { task ->
                val stage = task.stage
                var menu by remember { mutableStateOf(false) }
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
                Surface(
                    shape = round,
                    color =
                        when (stage) {
                            Stage.Failed -> palette.errorContainer
                            Stage.Queued,
                            Stage.Processing -> palette.surfaceContainerLow
                            else -> palette.surfaceContainer
                        },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Transfer(task, rows) {
                            if (stage != Stage.Publishing) {
                                if (stage.active)
                                    IconButton({ model.change(task, Stage.Paused) }) {
                                        Icon(Icons.Outlined.Pause, "Pause", tint = palette.primary)
                                    }
                                if (stage == Stage.Failed || stage == Stage.Paused)
                                    TextButton(
                                        { model.change(task, Stage.Queued) },
                                        contentPadding = PaddingValues(4.dp),
                                    ) {
                                        Text(if (stage == Stage.Failed) "Retry" else "Resume")
                                    }
                                Box {
                                    IconButton({ menu = true }, Modifier.width(32.dp)) {
                                        Icon(Icons.Outlined.MoreVert, "Options")
                                    }
                                    DropdownMenu(menu, { menu = false }) {
                                        @Composable
                                        fun option(label: String, action: () -> Unit) {
                                            DropdownMenuItem(
                                                text = { Text(label) },
                                                onClick = {
                                                    menu = false
                                                    action()
                                                },
                                            )
                                        }
                                        if (stage == Stage.Queued)
                                            option("Pause") { model.change(task, Stage.Paused) }
                                        if (
                                            stage.active ||
                                                stage == Stage.Queued ||
                                                stage == Stage.Paused
                                        )
                                            option("Cancel") { model.change(task, Stage.Cancelled) }
                                        if (!stage.active && stage != Stage.Queued) {
                                            if (stage != Stage.Paused && stage != Stage.Failed)
                                                option(
                                                    if (stage == Stage.Cancelled) "Retry"
                                                    else "Download again"
                                                ) {
                                                    model.change(task, Stage.Queued)
                                                }
                                            if (task.uri != null)
                                                option("Delete file") { deleting = task }
                                            option("Remove history") { model.remove(task, false) }
                                        }
                                    }
                                }
                            }
                        }
                        task.uri?.let { address ->
                            val uri = Uri.parse(address)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilledTonalButton(
                                    {
                                        launch(
                                            Intent(Intent.ACTION_VIEW)
                                                .setDataAndType(uri, task.mime)
                                        )
                                    },
                                    contentPadding = PaddingValues(10.dp),
                                ) {
                                    ActionLabel(Icons.Outlined.PlayArrow, "Open file")
                                }
                                TextButton(
                                    {
                                        val folder =
                                            if (task.destination.isEmpty())
                                                DocumentsContract.buildDocumentUri(
                                                    "com.android.externalstorage.documents",
                                                    "primary:" +
                                                        (task.mode.folder +
                                                                task.subfolder.orEmpty())
                                                            .trimEnd('/'),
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
                                    },
                                    contentPadding = PaddingValues(8.dp),
                                ) {
                                    ActionLabel(Icons.Outlined.Folder, "Folder")
                                }
                                TextButton(
                                    {
                                        launch(
                                            Intent(Intent.ACTION_SEND)
                                                .setType(task.mime)
                                                .putExtra(Intent.EXTRA_STREAM, uri)
                                        )
                                    },
                                    contentPadding = PaddingValues(8.dp),
                                ) {
                                    ActionLabel(Icons.Outlined.Share, "Share")
                                }
                            }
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
