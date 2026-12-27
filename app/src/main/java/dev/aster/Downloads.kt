package dev.aster

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun Summary(task: Task, rows: List<Task>) {
    val batch = rows.filter { it.batch == task.batch }
    Text(task.title, style = MaterialTheme.typography.titleMedium)
    if (batch.size > 1) {
        val done = batch.count {
            !it.stage.active && it.stage !in listOf(Stage.Paused, Stage.Queued)
        }
        Text("Item ${batch.indexOf(task) + 1} of ${batch.size} · $done finished")
    }
    Text(
        listOf(
                task.mode.name,
                task.stage.name,
                if (task.percent >= 0) "${task.percent}%" else "",
                task.detail,
            )
            .filter(String::isNotBlank)
            .joinToString(" · "),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (task.stage.active) {
        Spacer(Modifier.height(8.dp))
        if (task.percent < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator({ task.percent / 100f }, Modifier.fillMaxWidth())
    }
}

@Composable
fun Downloads(model: AsterModel, rows: List<Task>) {
    var deleting by remember { mutableStateOf<Task?>(null) }
    val context = LocalContext.current
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (rows.isEmpty()) item { Text("Downloads will appear here.") }
        if (rows.any { it.stage == Stage.Queued })
            item {
                TextButton(model::start) { Text("Resume queue") }
            }
        items(
            rows.sortedBy { if (it.stage.active) 0 else if (it.stage == Stage.Queued) 1 else 2 },
            { it.id },
        ) { task ->
            Card(Modifier.fillMaxWidth().animateItem()) {
                Column(Modifier.padding(16.dp)) {
                    Summary(task, rows)
                    val stage = task.stage
                    if (stage == Stage.Publishing) return@Column
                    FlowRow {
                        if (stage.active || stage == Stage.Queued) {
                            TextButton({ model.change(task, Stage.Paused) }) { Text("Pause") }
                            TextButton({ model.change(task, Stage.Cancelled) }) { Text("Cancel") }
                        } else {
                            TextButton({ model.change(task, Stage.Queued) }) {
                                Text(
                                    when (stage) {
                                        Stage.Paused -> "Resume"
                                        Stage.Completed,
                                        Stage.Skipped -> "Download again"
                                        else -> "Retry"
                                    }
                                )
                            }
                            if (stage == Stage.Paused)
                                TextButton({ model.change(task, Stage.Cancelled) }) {
                                    Text("Cancel")
                                }
                            task.uri?.let { address ->
                                val uri = Uri.parse(address)
                                fun open(share: Boolean) {
                                    val intent =
                                        if (share)
                                            Intent(Intent.ACTION_SEND).apply {
                                                type = task.mode.mime
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                            }
                                        else
                                            Intent(Intent.ACTION_VIEW)
                                                .setDataAndType(uri, task.mode.mime)
                                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    runCatching {
                                            context.startActivity(
                                                Intent.createChooser(intent, null)
                                            )
                                        }
                                        .onFailure { model.message("Unable to open file") }
                                }
                                TextButton({ open(false) }) { Text("Open") }
                                TextButton({ open(true) }) { Text("Share") }
                                TextButton({ deleting = task }) { Text("Delete file") }
                            }
                            TextButton({ model.remove(task, false) }) { Text("Remove history") }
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
