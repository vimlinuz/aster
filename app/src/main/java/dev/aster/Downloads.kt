package dev.aster

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.flowWithLifecycle
import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.compose.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach

private val downloadBar = Modifier.fillMaxWidth().height(3.dp)

@Composable
internal fun Transfer(
    live: State<Map<Long, Task>>?,
    task: Task,
    batchLabel: String? = null,
    small: Boolean = false,
    scrolling: LazyListState? = null,
    actions: @Composable () -> Unit = {},
) {
    val stage = task.stage
    // Keep the card independent of progress ticks, including ticks from sibling downloads.
    val current =
        if (stage.active && live != null) {
            remember(live, task) {
                derivedStateOf { live.value[task.id]?.takeIf { it.stage == stage } ?: task }
            }
        } else null
    val percent = current?.let { remember(it) { derivedStateOf { it.value.percent } } }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box {
            Artwork(
                task.artwork,
                if (small) Modifier.size(42.dp) else Modifier.size(62.dp, 50.dp),
                10,
                task.mode,
                scrolling,
            )
            if (stage == Stage.Failed) {
                Icon(
                    Icons.Filled.Error,
                    "Download failed",
                    Modifier.align(Alignment.BottomEnd)
                        .offset(x = 3.dp, y = 3.dp)
                        .size(20.dp)
                        .background(palette.onError, CircleShape),
                    tint = palette.error,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                task.title,
                maxLines = if (small) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
            TransferDetails(task, small, current)
        }
        if (small) CompactPercent(task.percent, percent)
        if (!stage.active || small) actions()
    }
    if (stage.active) {
        Spacer(Modifier.height(8.dp))
        TransferBar(task.percent, percent)
        if (!small) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TransferLabel(task, current, batchLabel)
                actions()
            }
        }
    }
}

@Composable
private fun TransferDetails(saved: Task, small: Boolean, current: State<Task>?) {
    val stage = saved.stage
    val task = if (small || stage == Stage.Processing) current?.value ?: saved else saved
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

@Composable
private fun CompactPercent(saved: Int, current: State<Int>?) {
    val percent = current?.value ?: saved
    if (percent >= 0)
        Text(
            "${percent}%",
            color = palette.primary,
            style = MaterialTheme.typography.labelMedium,
        )
}

@Composable
private fun TransferBar(saved: Int, current: State<Int>?) {
    val percent = current?.value ?: saved
    if (percent < 0) {
        val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        if (state.isAtLeast(Lifecycle.State.STARTED)) LinearProgressIndicator(downloadBar)
        else Spacer(downloadBar)
    } else SmoothProgress(percent / 100f, downloadBar)
}

@Composable
private fun RowScope.TransferLabel(saved: Task, current: State<Task>?, batchLabel: String?) {
    val task = current?.value ?: saved
    val stage = task.stage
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
}

@Composable
private fun QueueSpeed(live: State<Map<Long, Task>>) {
    val total by remember(live) { derivedStateOf { combinedSpeed(live.value.values) } }
    val instant = LocalReducedMotion.current
    AnimatedContent(
        targetState = total,
        contentKey = { it != null },
        contentAlignment = Alignment.CenterEnd,
        transitionSpec = {
            (fadeIn(tween(if (instant) 0 else 140)) togetherWith
                    fadeOut(tween(if (instant) 0 else 140)))
                .using(null)
        },
        label = "Queue speed",
    ) { speed ->
        if (speed != null) {
            Text(
                "↓ $speed",
                style = MaterialTheme.typography.labelMedium,
                color = palette.primary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier.semantics { contentDescription = "Total download speed $speed" },
            )
        }
    }
}

// Hold the next Room generation until this tab is visible. Keep the current
// presenter and scroll anchor instead of rebuilding the pager on each visit.
@Composable
private fun Flow<PagingData<Task>>.visiblePages(): LazyPagingItems<Task> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return remember(this, lifecycle) {
            onEach { lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) } }
        }
        .collectAsLazyPagingItems()
}

@Composable
fun Downloads(
    model: AsterModel,
    history: Boolean = false,
    mini: Boolean = false,
    detail: Long? = null,
    openDetail: (Long?) -> Unit = {},
) {
    val list =
        if (history) QueueStatus()
        else model.queueStatus.collectAsStateWithLifecycle(QueueStatus()).value
    val live = if (history) null else model.app.liveTransfers.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<Task?>(null) }
    var filter by
        rememberSaveable(history) {
            mutableStateOf(if (history) DownloadFilter.Completed else DownloadFilter.All)
        }
    var selections by rememberSaveable { mutableStateOf(emptyMap<Long, Set<PlaylistSection>>()) }
    val currentDetail by rememberUpdatedState(detail)
    val overview = remember(model, filter) { model.downloads(filter) }.visiblePages()
    val overviewScroll = key(filter) { rememberLazyListState() }
    var opened by remember { mutableStateOf<Task?>(null) }
    BackHandler(detail != null) { openDetail(null) }
    PlaylistNavigation(detail, { it != null }) { parentId ->
        var header by remember(parentId) { mutableStateOf(opened?.takeIf { it.id == parentId }) }
        val stats: State<Map<String, PlaylistStats>>? =
            if (history) null
            else
                remember(model, parentId) { model.playlistStats(parentId) }
                    .collectAsStateWithLifecycle(emptyMap())
        val active = list.running || list.queued
        if (parentId != null) {
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            LaunchedEffect(parentId, lifecycle) {
                model.app.queue.observeTask(parentId).flowWithLifecycle(lifecycle).collect { parent
                    ->
                    if (parent == null || parent.stage == Stage.Archived) {
                        if (currentDetail == parentId) openDetail(null)
                    } else header = parent
                }
            }

            Row(Modifier.heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ openDetail(null) }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to downloads")
                }
                Text("Playlist", style = asterType.titleLarge)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (live != null) QueueSpeed(live)
                }
                header?.let { PlaylistMenu(model, it, stats?.value?.get(it.batch)) }
            }
        } else if (history) Header("History")
        else
            Row(
                Modifier.fillMaxWidth().heightIn(min = 68.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Downloads", style = MaterialTheme.typography.headlineMedium)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (live != null) QueueSpeed(live)
                }
                if (list.queued && !list.running)
                    IconButton(model::start) {
                        Icon(Icons.Outlined.PlayCircleOutline, "Resume queue")
                    }
                if (active)
                    IconButton(model::pauseAll) {
                        Icon(Icons.Outlined.PauseCircleOutline, "Pause all")
                    }
                else if (list.paused)
                    IconButton(model::resumeAll) {
                        Icon(Icons.Outlined.PlayCircleOutline, "Resume all")
                    }
            }
        if (parentId != null) {
            val expanded = selections[parentId] ?: setOf(PlaylistSection.Downloading)
            PlaylistDetails(
                model,
                parentId,
                header,
                stats?.value?.get(header?.batch),
                list,
                live,
                mini,
                expanded,
                toggle = { section ->
                    val next = if (section in expanded) expanded - section else expanded + section
                    selections = selections + (parentId to next)
                },
                delete = { deleting = it },
            )
            return@PlaylistNavigation
        }
        val shown = overview
        val states = shown.loadState
        val instant = LocalReducedMotion.current
        val filterFade = remember { Animatable(1f) }
        var previousFilter by remember { mutableStateOf(filter) }
        LaunchedEffect(filter, instant) {
            val changed = previousFilter != filter
            previousFilter = filter
            if (changed && !instant) {
                filterFade.snapTo(.5f)
                filterFade.animateTo(1f, tween(180))
            } else filterFade.snapTo(1f)
        }
        LazyColumn(
            state = overviewScroll,
            modifier = Modifier.graphicsLayer { alpha = filterFade.value },
            contentPadding = PaddingValues(bottom = if (mini) 200.dp else 108.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!history)
                item(key = "filters", contentType = "filters") {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        DownloadFilter.entries.forEach { label ->
                            Pill(
                                label.name,
                                label == filter,
                                strong = true,
                                expandSelection = true,
                            ) {
                                filter = label
                            }
                        }
                    }
                }
            if (states.refresh is LoadState.Error || states.prepend is LoadState.Error)
                item(key = "retry", contentType = "retry") {
                    TextButton(shown::retry) { Text("Retry loading downloads") }
                }
            else if (shown.itemCount == 0 && states.refresh is LoadState.Loading)
                item(key = "loading", contentType = "loading") {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            else if (shown.itemCount == 0)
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
                    Box(if (instant) Modifier else Modifier.animateItem(fadeInSpec = null)) {
                        val counts by
                            remember(stats, task.batch) {
                                derivedStateOf { stats?.value?.get(task.batch) }
                            }
                        PlaylistCard(model, task, counts) {
                            opened = task
                            openDetail(task.id)
                        }
                    }
                    return@items
                }
                TransferCard(
                    model,
                    task,
                    list.labelFor(task),
                    live,
                    overviewScroll,
                    if (instant || history) Modifier else Modifier.animateItem(fadeInSpec = null),
                ) {
                    deleting = task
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

private fun QueueStatus.labelFor(task: Task) = if (task.id == currentId) batchLabel else null

@Composable
private fun TransferCard(
    model: AsterModel,
    task: Task,
    batchLabel: String?,
    live: State<Map<Long, Task>>?,
    scroll: LazyListState,
    modifier: Modifier,
    delete: () -> Unit,
) {
    val stage = task.stage
    Surface(
        shape = round,
        color = if (stage == Stage.Failed) palette.error.copy(alpha = .07f) else glass,
        border =
            if (stage == Stage.Failed) BorderStroke(1.dp, palette.error.copy(alpha = .32f))
            else glassEdge,
        modifier = modifier.fillMaxWidth(),
    ) {
        TransferContent(model, task, batchLabel, live, scroll, 14.dp, delete)
    }
}

@Composable
private fun TransferContent(
    model: AsterModel,
    task: Task,
    batchLabel: String?,
    live: State<Map<Long, Task>>?,
    scroll: LazyListState,
    vertical: Dp,
    delete: () -> Unit,
) {
    val motion =
        if (!task.stage.active || LocalReducedMotion.current) Modifier
        else Modifier.animateContentSize(tween(210))
    Column(motion.padding(horizontal = 14.dp, vertical = vertical)) {
        Transfer(
            live,
            task,
            batchLabel,
            scrolling = scroll,
        ) {
            TransferActions(model, task, delete)
        }
    }
}

private val sectionTop = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)

// Draw only the outer edges of each lazy item. The joined pieces share one outline
// without measuring or composing the entire section.
@Composable
private fun SectionPiece(
    modifier: Modifier,
    first: Boolean,
    last: Boolean,
    pinned: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape =
        when {
            first && last -> round
            first -> sectionTop
            last -> RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
            else -> RectangleShape
        }
    val edge = glassEdge
    Surface(
        modifier.fillMaxWidth().padding(bottom = if (last) 10.dp else 0.dp).drawWithContent {
            drawContent()
            val stroke = edge.width.toPx()
            val radius = 20.dp.toPx()
            val top = if (first) stroke / 2 else -radius
            val bottom = if (last) size.height - stroke / 2 else size.height + radius
            clipRect {
                drawRoundRect(
                    edge.brush,
                    Offset(stroke / 2, top),
                    Size(size.width - stroke, bottom - top),
                    CornerRadius(radius - stroke / 2),
                    style = Stroke(stroke),
                )
            }
        },
        shape = shape,
        color = if (pinned) palette.surfaceContainerHighest else glass,
    ) {
        Column {
            if (!first)
                HorizontalDivider(
                    Modifier.padding(horizontal = 14.dp),
                    color = palette.onSurface.copy(alpha = .09f),
                )
            content()
        }
    }
}

@Composable
private fun PlaylistDetails(
    model: AsterModel,
    id: Long,
    parent: Task?,
    stats: PlaylistStats?,
    list: QueueStatus,
    live: State<Map<Long, Task>>?,
    mini: Boolean,
    expanded: Set<PlaylistSection>,
    toggle: (PlaylistSection) -> Unit,
    delete: (Task) -> Unit,
) {
    val scroll = rememberLazyListState()
    val instant = LocalReducedMotion.current
    val sections =
        PlaylistSection.entries.mapNotNull { section ->
            val count = stats?.let(section.count) ?: 0
            if (count == 0) return@mapNotNull null
            val pages =
                if (section in expanded)
                    key(section) {
                        remember(model, id, section) { model.children(id, section) }.visiblePages()
                    }
                else null
            Triple(section, count, pages)
        }
    LazyColumn(
        // A sticky header clips only itself. Mask rows sliding behind its top corners
        // once the playlist summary has scrolled away.
        modifier =
            Modifier.graphicsLayer {
                shape = sectionTop
                clip = scroll.firstVisibleItemIndex > 0
            },
        state = scroll,
        contentPadding = PaddingValues(bottom = if (mini) 200.dp else 108.dp),
    ) {
        item(key = "parent", contentType = "playlist") {
            parent?.let { PlaylistCard(model, it, stats, null) }
            Spacer(Modifier.height(10.dp))
        }
        sections.forEach { (section, count, pages) ->
            stickyHeader(key = section.name, contentType = "section") { index ->
                val pinned by
                    remember(scroll, index) {
                        derivedStateOf { scroll.firstVisibleItemIndex >= index }
                    }
                SectionHeader(
                    section,
                    count,
                    pages != null,
                    pinned,
                    if (instant) Modifier else Modifier.animateItem(placementSpec = tween(200)),
                    toggle = {
                        if (pages != null && scroll.firstVisibleItemIndex > index)
                            scroll.requestScrollToItem(index)
                        toggle(section)
                    },
                    restart = { model.restartChildren(id, section) },
                )
            }
            if (pages == null) return@forEach
            val states = pages.loadState
            // Section pagers refresh independently. Scope keys for both moving rows and
            // placeholders.
            items(
                count = count,
                key = { index ->
                    val task = if (index < pages.itemCount) pages.peek(index) else null
                    task?.let { "$section-${it.id}" } ?: "$section-placeholder-$index"
                },
                contentType = { "transfer" },
            ) { index ->
                val task = if (index < pages.itemCount) pages[index] else null
                SectionPiece(
                    if (instant) Modifier
                    else
                        Modifier.animateItem(
                            fadeInSpec = null,
                            placementSpec = tween(200),
                            fadeOutSpec = null,
                        ),
                    first = false,
                    last = index == count - 1,
                ) {
                    if (task != null) {
                        TransferContent(model, task, list.labelFor(task), live, scroll, 10.dp) {
                            delete(task)
                        }
                    } else if (states.hasError) {
                        TextButton(
                            pages::retry,
                            Modifier.height(70.dp).align(Alignment.CenterHorizontally),
                        ) {
                            Text("Retry loading")
                        }
                    } else Spacer(Modifier.height(70.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    section: PlaylistSection,
    count: Int,
    expanded: Boolean,
    pinned: Boolean,
    modifier: Modifier,
    toggle: () -> Unit,
    restart: () -> Unit,
) {
    val accent =
        when (section) {
            PlaylistSection.Failed -> palette.error
            PlaylistSection.Downloading -> palette.primary
            else -> palette.onSurfaceVariant
        }
    SectionPiece(modifier, first = true, last = !expanded, pinned = pinned) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .clickable(onClick = toggle)
                    .semantics {
                        heading()
                        stateDescription = if (expanded) "Expanded" else "Collapsed"
                    }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ExpandArrow(expanded)
                Text(section.name, Modifier.weight(1f), style = asterType.titleSmall)
                Surface(shape = round, color = accent.copy(alpha = .1f)) {
                    Text(
                        count.toString(),
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = accent,
                        style = asterType.labelMedium,
                    )
                }
            }
            if (section == PlaylistSection.Failed || section == PlaylistSection.Paused) {
                val failed = section == PlaylistSection.Failed
                IconButton(restart) {
                    Icon(
                        if (failed) Icons.Outlined.Refresh else Icons.Outlined.PlayArrow,
                        if (failed) "Retry all failed downloads" else "Resume all paused downloads",
                        tint = accent,
                    )
                }
            }
        }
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
        if (stage == Stage.Failed)
            IconButton({ model.change(task, Stage.Queued) }) {
                Icon(Icons.Outlined.Refresh, "Retry ${task.title}", Modifier.size(22.dp))
            }
        else if (stage == Stage.Paused)
            TextButton(
                { model.change(task, Stage.Queued) },
                contentPadding = PaddingValues(4.dp),
            ) {
                Text("Resume")
            }
        if (!stage.active) {
            IconButton({ menu = true }) {
                Icon(Icons.Outlined.MoreVert, "Options")
            }
            if (menu && task.uri != null)
                DownloadFileSheet(model, task, task.uri.toUri(), delete) { menu = false }
            else if (menu) QueueOptions(model, task) { menu = false }
        }
    }
}

@Composable
private fun ErrorDetails(task: Task) {
    var expanded by rememberSaveable(task.id, task.detail) { mutableStateOf(false) }
    SheetRow(
        if (expanded) "Hide error details" else "View error details",
        Icons.Outlined.Info,
        last = expanded,
    ) {
        expanded = !expanded
    }
    if (expanded) {
        Text(
            DownloadFailure.saved(task.detail).details,
            Modifier.fillMaxWidth().padding(start = 51.dp, end = 16.dp, bottom = 16.dp),
            style = asterType.bodyMedium,
            color = palette.onSurfaceVariant,
        )
        HorizontalDivider(
            Modifier.padding(start = 51.dp),
            color = palette.onSurface.copy(alpha = .09f),
        )
    }
}

@Composable
private fun QueueOptions(model: AsterModel, task: Task, dismiss: () -> Unit) {
    val stage = task.stage
    fun change(target: Stage) {
        dismiss()
        model.change(task, target)
    }
    GlassSheet(model, dismiss) {
        val status =
            if (stage == Stage.Failed) task.detail.ifBlank { "Failed" } else task.stageLabel
        SheetHeading(task, task.sheetMetadata(status))
        Spacer(Modifier.height(18.dp))
        SheetGroup {
            when (stage) {
                Stage.Queued ->
                    SheetRow("Pause", Icons.Outlined.Pause, last = true) { change(Stage.Paused) }
                Stage.Paused ->
                    SheetRow("Resume", Icons.Outlined.PlayArrow) { change(Stage.Queued) }
                Stage.Cancelled,
                Stage.Skipped,
                Stage.Failed -> SheetRow("Retry", Icons.Outlined.Refresh) { change(Stage.Queued) }
                else -> SheetRow("Download again", Icons.Outlined.Refresh) { change(Stage.Queued) }
            }
            if (stage == Stage.Failed) ErrorDetails(task)
            if (stage != Stage.Queued) {
                SheetRow("Remove from history", Icons.Outlined.HistoryToggleOff, last = true) {
                    dismiss()
                    model.remove(task, false)
                }
            }
        }
        if (stage == Stage.Queued || stage == Stage.Paused) {
            Spacer(Modifier.height(12.dp))
            DestructiveRow("Cancel download", Icons.Outlined.Close) { change(Stage.Cancelled) }
        }
    }
}

@Composable
private fun PlaylistMenu(model: AsterModel, parent: Task, stats: PlaylistStats?) {
    var menu by rememberSaveable(parent.id) { mutableStateOf(false) }
    var confirm by rememberSaveable(parent.id) { mutableStateOf(false) }
    val busy =
        parent.stage in listOf(Stage.Queued, Stage.Discovering, Stage.Paused) ||
            (stats?.pending ?: 0) > 0 ||
            (stats?.paused ?: 0) > 0
    IconButton({ menu = true }) {
        Icon(Icons.Outlined.MoreVert, "Playlist options")
    }
    if (menu)
        GlassSheet(model, { menu = false }) {
            SheetHeading(parent, "Playlist · ${stats?.done ?: 0} downloaded")
            Spacer(Modifier.height(18.dp))
            SheetGroup {
                if (parent.stage == Stage.Failed) ErrorDetails(parent)
                SheetRow("Copy playlist link", Icons.Outlined.Link, last = true) {
                    model.copyLink(parent.url)
                    menu = false
                }
            }
            Spacer(Modifier.height(12.dp))
            if (busy)
                Text(
                    "Cancel or finish the remaining downloads before removing this playlist.",
                    style = asterType.bodyMedium,
                    color = palette.onSurfaceVariant,
                )
            else
                DestructiveRow("Remove playlist", Icons.Outlined.DeleteOutline) {
                    menu = false
                    confirm = true
                }
        }
    if (confirm)
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Remove playlist?") },
            text = {
                Text(
                    "Remove “${parent.title}” and its unfinished entries from Downloads? Saved files and their History entries will stay."
                )
            },
            confirmButton = {
                TextButton({
                    confirm = false
                    model.removePlaylist(parent.id)
                }) {
                    Text("Remove", color = palette.error)
                }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("Keep") } },
        )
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
            verticalArrangement = Arrangement.spacedBy(if (active || paused) 8.dp else 10.dp),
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
                            Stage.Failed -> parent.detail.ifBlank { "Discovery failed" }
                            Stage.Queued -> "Playlist queued"
                            Stage.Paused -> "Discovery paused"
                            Stage.Cancelled -> "Cancelled"
                            else ->
                                if (open == null && stats != null)
                                    "${stats.done} of ${stats.total} downloaded"
                                else "Playlist · ${stats?.total?:parent.cursor} videos"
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
            if (discovering) LinearProgressIndicator(downloadBar)
            else if (stats != null && stats.total > 0 && (active || paused))
                SmoothProgress(
                    (stats.done + stats.skipped).toFloat() / stats.total,
                    downloadBar,
                )
            if (stats != null && open != null)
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
            val retry = failed && (open != null || parent.stage == Stage.Failed)
            if (active || paused || retry)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (retry)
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
