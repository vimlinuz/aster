package dev.aster

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetWindow(
    instant: Boolean,
    dismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (!instant) {
        ModalBottomSheet(
            onDismissRequest = dismiss,
            sheetState =
                rememberBottomSheetState(
                    initialValue = SheetValue.Hidden,
                    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
                ),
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
internal fun GlassSheet(
    model: AsterModel,
    dismiss: () -> Unit,
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val prefs by model.prefs.collectAsStateWithLifecycle()
    SheetWindow(prefs[reduceMotion] == true, dismiss) {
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
                background.then(
                    if (scroll)
                        Modifier.verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 16.dp)
                    else Modifier
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BottomSheetDefaults.DragHandle()
                content()
            }
        }
    }
}

internal fun Task.sheetMetadata(extra: String?): String {
    val qualityLabel =
        quality?.takeIf { it > 0 }?.let { if (mode == Mode.Music) "$it kbps" else "${it}p" }
    return listOfNotNull(extension.uppercase(), qualityLabel, extra).joinToString(" · ")
}

@Composable
internal fun SheetHeading(task: Task, metadata: String) {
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
}

@Composable
internal fun SheetGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = round, color = glass, border = glassEdge) {
        Column(content = content)
    }
}

@Composable
internal fun DestructiveRow(label: String, icon: ImageVector, action: () -> Unit) {
    Surface(shape = round, color = palette.error.copy(alpha = .09f), contentColor = palette.error) {
        SheetRow(label, icon, last = true, action = action)
    }
}

@Composable
internal fun SheetRow(label: String, icon: ImageVector, last: Boolean = false, action: () -> Unit) {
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
