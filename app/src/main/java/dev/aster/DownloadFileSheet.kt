package dev.aster

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class FileDetails(val name: String?, val size: String?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileSheetWindow(
    instant: Boolean,
    dismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (!instant) {
        ModalBottomSheet(
            onDismissRequest = dismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color.Transparent,
            contentColor = palette.onSurface,
            shape = RectangleShape,
            dragHandle = null,
            scrimColor = Color.Black.copy(alpha = .44f),
        ) {
            content()
        }
        return
    }
    // Material's modal sheet always animates in. Present the same panel directly for reduced
    // motion.
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        val threshold = with(LocalDensity.current) { 64.dp.toPx() }
        var distance by remember { mutableFloatStateOf(0f) }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Spacer(
                Modifier.matchParentSize()
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        onClickLabel = "Dismiss",
                        onClick = dismiss,
                    )
            )
            Box(
                Modifier.widthIn(max = 640.dp)
                    .draggable(
                        state =
                            rememberDraggableState { distance = (distance + it).coerceAtLeast(0f) },
                        orientation = Orientation.Vertical,
                        onDragStarted = { distance = 0f },
                        onDragStopped = { if (distance > threshold) dismiss() },
                    )
            ) {
                content()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadFileSheet(
    model: AsterModel,
    task: Task,
    uri: Uri,
    delete: () -> Unit,
    dismiss: () -> Unit,
) {
    val context = LocalContext.current
    val prefs by model.prefs.collectAsStateWithLifecycle()
    val instant = prefs[reduceMotion] == true
    val details by
        produceState<FileDetails?>(null, uri) {
            value =
                withContext(Dispatchers.IO) {
                    runCatching {
                            context.contentResolver
                                .query(
                                    uri,
                                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                                    null,
                                    null,
                                    null,
                                )
                                ?.use {
                                    if (!it.moveToFirst()) return@use null
                                    val bytes = if (it.isNull(1)) null else it.getLong(1)
                                    FileDetails(
                                        it.getString(0),
                                        bytes
                                            ?.takeIf { n -> n >= 0 }
                                            ?.let { n ->
                                                Formatter.formatShortFileSize(context, n)
                                            },
                                    )
                                }
                        }
                        .getOrNull()
                }
        }
    var info by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf(false) }
    fun launch(intent: Intent) {
        dismiss()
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
    fun convert() {
        if (model.readingFiles.value || model.app.conversions.status.value?.running == true) {
            dismiss()
            model.message("Wait for the current conversion or file selection to finish")
            return
        }
        if (!replace && model.localFiles.value.any { it.uri != uri }) {
            replace = true
            return
        }
        model.localFiles.value = emptyList()
        model.addLocalFiles(listOf(uri))
        model.requestedConversionMode.value = task.mode
        dismiss()
        model.page.value = 2
    }
    val quality =
        task.quality
            ?.takeIf { it > 0 }
            ?.let { if (task.mode == Mode.Music) "$it kbps" else "${it}p" }
    val metadata =
        listOfNotNull(task.extension.uppercase(), quality, details?.size).joinToString(" · ")
    FileSheetWindow(instant, dismiss) {
        Surface(
            Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
            shape = RoundedCornerShape(30.dp),
            color = palette.surfaceContainerLow.copy(alpha = .97f),
            border = glassEdge,
        ) {
            val background =
                if (prefs[dynamicColors] == true || (darkSurface && prefs[black] == true)) Modifier
                else Modifier.ambient(darkSurface)
            Column(
                background
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BottomSheetDefaults.DragHandle()
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Artwork(task.artwork, Modifier.size(60.dp, 54.dp), 12, task.mode)
                    Column(Modifier.weight(1f)) {
                        Text(
                            task.title,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = asterType.titleMedium,
                        )
                        Text(
                            metadata,
                            style = asterType.bodySmall,
                            color = palette.onSurfaceVariant,
                        )
                    }
                }
                val columns =
                    if (
                        LocalDensity.current.fontScale > 1.3f ||
                            LocalWindowInfo.current.containerSize.width <
                                with(LocalDensity.current) { 340.dp.roundToPx() }
                    )
                        2
                    else 4
                FlowRow(
                    Modifier.fillMaxWidth().padding(vertical = 18.dp),
                    maxItemsInEachRow = columns,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    QuickAction("Play", Icons.Outlined.PlayArrow, instant, primary = true) {
                        launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, task.mime))
                    }
                    QuickAction("Share", Icons.Outlined.Share, instant) {
                        launch(
                            Intent(Intent.ACTION_SEND)
                                .setType(task.mime)
                                .putExtra(Intent.EXTRA_STREAM, uri)
                        )
                    }
                    QuickAction("Folder", Icons.Outlined.FolderOpen, instant) {
                        val folder =
                            if (task.destination.isEmpty())
                                DocumentsContract.buildDocumentUri(
                                    "com.android.externalstorage.documents",
                                    "primary:" +
                                        (task.mode.folder + task.subfolder.orEmpty()).trimEnd('/'),
                                )
                            else
                                task.destination.toUri().let {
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
                    QuickAction(
                        "Convert",
                        Icons.Outlined.Autorenew,
                        instant,
                        action = ::convert,
                    )
                }
                Surface(shape = round, color = glass, border = glassEdge) {
                    Column {
                        FileRow("Download again", Icons.Outlined.Refresh) {
                            dismiss()
                            model.change(task, Stage.Queued)
                        }
                        FileRow("File information", Icons.Outlined.Info) { info = true }
                        FileRow("Copy source link", Icons.Outlined.Link) {
                            context
                                .getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("Source", task.url))
                            dismiss()
                            if (android.os.Build.VERSION.SDK_INT < 33) model.message("Link copied")
                        }
                        FileRow(
                            "Remove from history",
                            Icons.Outlined.HistoryToggleOff,
                            last = true,
                        ) {
                            dismiss()
                            model.remove(task, false)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = round,
                    color = palette.error.copy(alpha = .09f),
                    contentColor = palette.error,
                ) {
                    FileRow("Delete file", Icons.Outlined.DeleteOutline, last = true) {
                        dismiss()
                        delete()
                    }
                }
            }
        }
    }
    if (info)
        AlertDialog(
            onDismissRequest = { info = false },
            title = { Text("File information") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(details?.name ?: task.title, style = asterType.titleSmall)
                    Text(metadata)
                    Text(folderLabel(task.destination, task.mode) + task.subfolder.orEmpty())
                    Text(task.url, color = palette.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton({ info = false }) { Text("Close") } },
        )
    if (replace)
        AlertDialog(
            onDismissRequest = { replace = false },
            title = { Text("Replace selected files?") },
            text = {
                Text(
                    "Use this file instead of the current selection in Convert. Your original files will stay on your device."
                )
            },
            confirmButton = { TextButton(::convert) { Text("Replace") } },
            dismissButton = { TextButton({ replace = false }) { Text("Cancel") } },
        )
}

@Composable
private fun RowScope.QuickAction(
    label: String,
    icon: ImageVector,
    instant: Boolean,
    primary: Boolean = false,
    action: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by
        animateFloatAsState(
            if (pressed && !instant) .92f else 1f,
            if (instant) snap() else spring(.75f, 650f),
            label = "File action",
        )
    Column(
        Modifier.weight(1f)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = action,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            modifier =
                Modifier.size(50.dp).graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
            shape = CircleShape,
            color =
                if (primary) palette.primary
                else if (pressed) palette.surfaceContainerHighest else glass,
            contentColor = if (primary) palette.onPrimary else palette.onSurface,
            border = if (primary) null else glassEdge,
        ) {
            Icon(icon, null, Modifier.padding(13.dp))
        }
        Text(label, style = asterType.labelMedium)
    }
}

@Composable
private fun FileRow(label: String, icon: ImageVector, last: Boolean = false, action: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClick = action)
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(icon, null, Modifier.size(21.dp))
            Text(label, style = asterType.bodyLarge)
        }
        if (!last)
            HorizontalDivider(
                Modifier.padding(start = 51.dp),
                color = palette.onSurface.copy(alpha = .09f),
            )
    }
}
