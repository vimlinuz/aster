package dev.aster

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.rememberLifecycleOwner

class MainActivity : ComponentActivity() {
    private val model by viewModels<AsterModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent { Screens(model) }
    }

    override fun onStart() {
        super.onStart()
        model.resumePending()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        if (intent.action == "dev.aster.CONVERT") model.page.value = 2
        if (intent.action == Intent.ACTION_SEND)
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let(model::accept)
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun Screens(model: AsterModel) {
    val prefs by model.prefs.collectAsStateWithLifecycle()
    val page by model.page.collectAsStateWithLifecycle()
    val dark =
        when (prefs[theme]) {
            "Light" -> false
            "Dark" -> true
            else -> isSystemInDarkTheme()
        }
    val context = LocalContext.current
    val view = LocalView.current
    LaunchedEffect(context, view, dark) {
        (context as? ComponentActivity)?.let {
            val controller = WindowCompat.getInsetsController(it.window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val dynamic = prefs[dynamicColors] == true
    val amoled = dark && prefs[black] == true
    val colors =
        remember(dark, context, config, dynamic, amoled) {
            val base =
                if (Build.VERSION.SDK_INT >= 31 && dynamic) {
                    if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                } else asterColors(dark)
            if (amoled) base.copy(background = Color.Black, surface = Color.Black) else base
        }
    BackHandler(page != 0) { model.page.value = 0 }
    val instant = prefs[reduceMotion] == true
    CompositionLocalProvider(LocalReducedMotion provides instant) {
        MaterialTheme(
            colorScheme = animatedScheme(colors),
            typography = asterType,
        ) {
            // Combine the gradient and surface into one opaque draw in steady state.
            // During a theme transition keep the animated base separate.
            val backdrop = !amoled && !dynamic
            val base = colors.surface.takeIf { backdrop && palette.surface == it }
            Surface(
                Modifier.fillMaxSize(),
                color = if (base == null) palette.surface else Color.Transparent,
                contentColor = palette.onSurface,
            ) {
                Box(
                    remember(backdrop, dark, base) {
                            if (!backdrop) Modifier else Modifier.ambient(dark, base)
                        }
                        .safeDrawingPadding(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    var playlist by rememberSaveable(page) { mutableStateOf(false) }
                    val active = model.activeTask.collectAsStateWithLifecycle(null)
                    val hasActive by remember(active) { derivedStateOf { active.value != null } }
                    val showDock = !playlist && !WindowInsets.isImeVisible
                    var detail by rememberSaveable { mutableStateOf<Long?>(null) }
                    TabHost(
                        page,
                        instant,
                        showDock && (page != 1 || detail == null),
                        { model.page.value = it },
                    ) { destination ->
                        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                            when (destination) {
                                0 ->
                                    Home(
                                        model,
                                        prefs[defaultVideo] == true,
                                        playlist,
                                        hasActive,
                                    ) {
                                        playlist = it
                                    }
                                1 -> Downloads(model, detail = detail, openDetail = { detail = it })
                                2 -> ConvertPage(model, hasActive)
                                3 -> Downloads(model, history = true, mini = hasActive)
                                4 -> Settings(model, prefs, hasActive)
                            }
                        }
                    }
                    ActiveOverlay(
                        model,
                        active,
                        showDock && page != 1,
                        instant,
                        Modifier.align(Alignment.BottomCenter),
                    )
                    AnimatedVisibility(
                        showDock,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        enter =
                            if (instant) EnterTransition.None
                            else slideInVertically(tween(220)) { it } + fadeIn(tween(150)),
                        exit =
                            if (instant) ExitTransition.None
                            else slideOutVertically(tween(180)) { it } + fadeOut(tween(120)),
                    ) {
                        Dock(page, Modifier.padding(bottom = 14.dp), instant) {
                            model.page.value = it
                        }
                    }
                }
            }
        }
    }
}

// Keep visited pages composed, but only measure, place and draw the selected page.
@Composable
private fun TabHost(
    page: Int,
    instant: Boolean,
    swipeEnabled: Boolean,
    select: (Int) -> Unit,
    content: @Composable (Int) -> Unit,
) {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val choose by rememberUpdatedState(select)
    var drag by remember(page, swipeEnabled, instant) { mutableFloatStateOf(0f) }
    val swipe =
        if (!swipeEnabled) Modifier
        else
            Modifier.pointerInput(page, instant, direction) {
                var distance = 0f
                var started = 0L
                var elapsed = 0L
                detectHorizontalDragGestures(
                    onDragStart = {
                        distance = 0f
                        started = 0L
                        elapsed = 0L
                    },
                    onDragCancel = { drag = 0f },
                    onDragEnd = {
                        val threshold = minOf(size.width * .20f, 88.dp.toPx())
                        val flick = elapsed in 1..180 && kotlin.math.abs(distance) >= 32.dp.toPx()
                        if (flick || kotlin.math.abs(distance) >= threshold) {
                            val next = page + if (distance * direction < 0) 1 else -1
                            if (next in tabs.indices) choose(next)
                        }
                        drag = 0f
                    },
                ) { change, delta ->
                    if (started == 0L) started = change.uptimeMillis
                    elapsed = change.uptimeMillis - started
                    distance += delta
                    val next = page + if (distance * direction < 0) 1 else -1
                    if (!instant)
                        drag =
                            if (next in tabs.indices)
                                (distance * .2f).coerceIn(-size.width * .04f, size.width * .04f)
                            else 0f
                }
            }
    val visited = remember { mutableSetOf<Int>() }
    val warmed = remember { mutableStateListOf<Int>() }
    // Warm one unmeasured screen at a time after navigation settles. Hidden
    // owners remain CREATED, so they do not start observing the queue.
    LaunchedEffect(page) {
        for (index in listOf(1, 3, 4)) {
            if (index == page || index in visited || index in warmed) continue
            kotlinx.coroutines.delay(500)
            kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
                val queue = android.os.Looper.myQueue()
                val handler =
                    android.os.MessageQueue.IdleHandler {
                        continuation.resumeWith(Result.success(Unit))
                        false
                    }
                queue.addIdleHandler(handler)
                continuation.invokeOnCancellation { queue.removeIdleHandler(handler) }
            }
            warmed.add(index)
        }
    }
    var previous by remember { mutableIntStateOf(page) }
    val offset =
        remember(page, instant) {
            Animatable(if (instant) 0f else direction * page.compareTo(previous) * .04f)
        }
    SideEffect {
        visited.add(page)
        previous = page
    }
    LaunchedEffect(offset) {
        if (offset.value != 0f) offset.animateTo(0f, tween(165))
    }
    Layout(
        modifier =
            Modifier.widthIn(max = 620.dp).fillMaxSize().then(swipe).graphicsLayer {
                translationX = size.width * offset.value + drag
            },
        content = {
            tabs.indices.forEach { index ->
                if (page == index || index in visited || index in warmed)
                    key(index) {
                        val owner =
                            rememberLifecycleOwner(
                                if (index == page) Lifecycle.State.RESUMED
                                else Lifecycle.State.CREATED
                            )
                        CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                            Box(Modifier.layoutId(index)) { content(index) }
                        }
                    }
            }
        },
    ) { children, constraints ->
        val selected = children.first { it.layoutId == page }.measure(constraints)
        layout(selected.width, selected.height) { selected.place(0, 0) }
    }
}

@Composable
private fun ActiveOverlay(
    model: AsterModel,
    active: State<Task?>,
    visible: Boolean,
    instant: Boolean,
    modifier: Modifier,
) {
    AnimatedContent(
        if (visible) active.value else null,
        modifier = modifier.padding(start = 20.dp, end = 20.dp, bottom = 84.dp),
        contentKey = { it != null },
        transitionSpec = {
            if (instant) (EnterTransition.None togetherWith ExitTransition.None).using(null)
            else
                ((slideInVertically(spring(.82f, 500f)) { it } + fadeIn(tween(160))) togetherWith
                        (slideOutVertically(tween(180)) { it } + fadeOut(tween(140))))
                    .using(null)
        },
        label = "Active download",
    ) { row ->
        if (row != null) ActiveIndicator(model, row, Modifier)
    }
}

@Composable
private fun ActiveIndicator(model: AsterModel, row: Task, modifier: Modifier) {
    Surface(
        onClick = { model.page.value = 1 },
        modifier = modifier.widthIn(max = 480.dp),
        shape = round,
        color = palette.surfaceContainerHigh.copy(alpha = .97f),
        border = glassEdge,
        shadowElevation = 4.dp,
    ) {
        Column(Modifier.padding(10.dp)) {
            Transfer(model, row, small = true) {
                if (row.stage != Stage.Publishing)
                    IconButton({ model.change(row, Stage.Paused) }) {
                        Icon(Icons.Outlined.Pause, "Pause")
                    }
            }
        }
    }
}

private val tabs =
    listOf(
        "Home" to Icons.Outlined.Home,
        "Downloads" to Icons.Outlined.Download,
        "Convert" to Icons.Outlined.Autorenew,
        "History" to Icons.Outlined.History,
        "Settings" to Icons.Outlined.Settings,
    )

@Composable
private fun Dock(page: Int, modifier: Modifier, reduceMotion: Boolean, choose: (Int) -> Unit) {
    val density = LocalDensity.current
    val available = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val extra =
        (78 * density.fontScale).dp.takeIf { available >= (34 + 48 * tabs.size).dp + it } ?: 0.dp
    // The front moves first. The trailing edge catches up without overshooting the dock.
    val target = 48.dp * page
    val front =
        animateDpAsState(
            target,
            if (reduceMotion) snap() else spring(.85f, 650f, visibilityThreshold = .3.dp),
            label = "Pill front",
        )
    val tail =
        animateDpAsState(
            target,
            if (reduceMotion) snap() else spring(1f, 540f, visibilityThreshold = .3.dp),
            label = "Pill tail",
        )
    Surface(
        modifier.padding(horizontal = 12.dp),
        shape = CircleShape,
        color = palette.surfaceContainerHigh.copy(alpha = .94f),
        shadowElevation = 4.dp,
        border = glassEdge,
    ) {
        Box(Modifier.padding(5.dp)) {
            val direction =
                if (
                    androidx.compose.ui.platform.LocalLayoutDirection.current ==
                        androidx.compose.ui.unit.LayoutDirection.Rtl
                )
                    -1
                else 1
            Box(
                Modifier.size(48.dp + extra, 48.dp)
                    .graphicsLayer {
                        val x = front.value.toPx()
                        val lag = (tail.value.toPx() - x).coerceIn(-14.dp.toPx(), 14.dp.toPx())
                        translationX = direction * (x + lag / 2)
                        scaleX = 1f + kotlin.math.abs(lag) / size.width
                        scaleY = 1f - kotlin.math.abs(lag) / size.height * .16f
                    }
                    .background(palette.primary, CircleShape)
            )
            val expansions =
                tabs.indices.map { index ->
                    animateFloatAsState(
                        if (page == index) 1f else 0f,
                        if (reduceMotion || extra == 0.dp) snap() else tween(165),
                        label = "Tab expansion",
                    )
                }
            Row {
                tabs.forEachIndexed { index, (label, icon) ->
                    val selected = page == index
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val scale =
                        animateFloatAsState(
                            if (pressed && !reduceMotion) .9f else 1f,
                            if (reduceMotion) snap()
                            else if (pressed) tween(75) else spring(.62f, 620f),
                            label = "Tab press",
                        )
                    val expansion = expansions[index]
                    val color = if (selected) palette.onPrimary else palette.onSurfaceVariant
                    // Hit targets immediately follow the destination. The visual elements
                    // move independently without remeasuring text or resizing the row.
                    Layout(
                        modifier =
                            Modifier.size(48.dp + if (selected) extra else 0.dp, 48.dp)
                                .selectable(
                                    selected,
                                    interactionSource = interaction,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { choose(index) },
                                ),
                        content = {
                            Icon(icon, label, Modifier.size(20.dp), tint = color)
                            if (extra > 0.dp)
                                Text(
                                    label,
                                    Modifier.padding(start = 7.dp).clearAndSetSemantics {},
                                    color = color,
                                    style = asterType.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                        },
                    ) { items, constraints ->
                        val loose = constraints.copy(minWidth = 0, minHeight = 0)
                        val glyph = items.first().measure(loose)
                        val caption =
                            items.getOrNull(1)?.measure(loose.copy(maxWidth = extra.roundToPx()))
                        val h = constraints.maxHeight
                        val gap = extra.roundToPx()
                        val start = (48.dp.roundToPx() - glyph.width) / 2
                        fun shift(): Float {
                            var preceding = if (page < index) -1f else 0f
                            for (i in 0 until index) preceding += expansions[i].value
                            return direction *
                                (gap * preceding +
                                    (gap - (caption?.width ?: 0)) * expansion.value / 2)
                        }
                        layout(constraints.maxWidth, h) {
                            glyph.placeRelativeWithLayer(start, (h - glyph.height) / 2) {
                                translationX = shift()
                                scaleX = scale.value
                                scaleY = scale.value
                            }
                            caption?.placeRelativeWithLayer(
                                start + glyph.width,
                                (h - caption.height) / 2,
                            ) {
                                translationX = shift()
                                transformOrigin =
                                    TransformOrigin(if (direction == 1) 0f else 1f, .5f)
                                alpha = expansion.value
                                scaleX = expansion.value * scale.value
                                scaleY = scale.value
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Home(
    model: AsterModel,
    video: Boolean,
    playlist: Boolean,
    mini: Boolean,
    showPlaylist: (Boolean) -> Unit,
) {
    val url by model.url.collectAsStateWithLifecycle()
    val preview by model.preview.collectAsStateWithLifecycle()
    val status by model.status.collectAsStateWithLifecycle()
    var configure by rememberSaveable(url) { mutableStateOf(false) }
    var initialSelection by
        rememberSaveable(
            preview,
            stateSaver =
                androidx.compose.runtime.saveable.Saver<Set<Int>, IntArray>(
                    save = { it.toIntArray() },
                    restore = { it.toSet() },
                ),
        ) {
            mutableStateOf(
                preview
                    ?.entries
                    ?.mapIndexedNotNull { i, item -> i.takeIf { validUrl(item.url) } }
                    ?.toSet()
                    .orEmpty()
            )
        }
    var skip by rememberSaveable(preview) { mutableStateOf(true) }
    val picking = playlist && preview?.summary == true
    val selection by model.selection.collectAsStateWithLifecycle()
    val selected = if (picking) selection.selected else initialSelection
    val media = if (picking) preview?.copy(entries = selection.entries) else preview
    LaunchedEffect(preview) { if (preview == null) showPlaylist(false) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val prefs by model.prefs.collectAsStateWithLifecycle()
    var mode by
        rememberSaveable(url, video) { mutableStateOf(if (video) Mode.Video else Mode.Music) }
    fun submit(options: DownloadConfig) {
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        val source = media ?: return
        model.enqueue(source, selected, options, skip)
        configure = false
        showPlaylist(false)
    }
    fun selectVideos() {
        configure = false
        showPlaylist(true)
    }
    val linkScroll = rememberScrollState()
    PlaylistNavigation(media != null && playlist, { it }) { selecting ->
        if (selecting) {
            val source = preview ?: return@PlaylistNavigation
            val selectingSummary = source.summary
            var failed by remember(url) { mutableStateOf(false) }
            if (playlist && selectingSummary && !selection.complete && !failed) {
                LaunchedEffect(url) { if (!model.selectVideos(url)) failed = true }
            }
            Playlist(
                model,
                if (selectingSummary) source.copy(entries = selection.entries) else source,
                mode,
                if (selectingSummary) selection.selected else initialSelection,
                { if (picking) model.chooseVideos(it) else initialSelection = it },
                skip,
                { skip = it },
                { showPlaylist(false) },
                {
                    if (picking) model.chooseVideos(selected)
                    configure = true
                },
                loading = picking && !selection.complete && !failed,
                failed = failed,
                retry = { failed = false },
            )
        } else {
            LinkScreen(model, url, status, media, mini, linkScroll) {
                if (media != null) {
                    PreviewCard(
                        media,
                        url,
                        mode,
                        { mode = it },
                        selected.size,
                        ::selectVideos,
                        { configure = true },
                    ) {
                        if (prefs[askLocation] == true) configure = true
                        else
                            submit(
                                DownloadConfig(
                                    mode,
                                    mode.defaultFormat,
                                    0,
                                    prefs[mode.folderKey()].orEmpty(),
                                    media.title,
                                    prefs[embedTags] != false,
                                    false,
                                )
                            )
                    }
                }
            }
        }
    }
    if (configure && media != null)
        Configuration(
            model,
            media,
            mode == Mode.Video,
            selected.size,
            { configure = false },
            ::submit,
            ::selectVideos,
        )
}

private enum class LinkPhase {
    Empty,
    Edit,
    Fetch,
    Error,
    Preview,
    Pending,
}

@Composable
private fun LinkScreen(
    model: AsterModel,
    url: String,
    status: String,
    media: Preview?,
    mini: Boolean,
    scroll: ScrollState,
    preview: @Composable () -> Unit,
) {
    val requester = remember { FocusRequester() }
    var editing by remember { mutableStateOf(false) }
    val instant = LocalReducedMotion.current
    val phase =
        when {
            editing -> LinkPhase.Edit
            url.isEmpty() -> LinkPhase.Empty
            status == "Reading media…" -> LinkPhase.Fetch
            status.isNotEmpty() -> LinkPhase.Error
            media != null -> LinkPhase.Preview
            else -> LinkPhase.Pending
        }
    fun paste() {
        val clip = model.app.getSystemService(ClipboardManager::class.java).primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
        if (text.isNullOrBlank()) model.message("Copy a media link first")
        else {
            model.accept(text.toString())
            editing = false
        }
    }
    BackHandler(editing) { editing = false }
    LaunchedEffect(media) { if (media != null) editing = false }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = (maxHeight - 68.dp).coerceAtLeast(0.dp)
        Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
            Header("Aster", brand = true) {
                if (editing) TextButton({ editing = false }) { Text("Cancel") }
            }
            AnimatedContent(
                phase,
                transitionSpec = {
                    if (instant) (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    else {
                        val amount = if (targetState == LinkPhase.Edit) 6 else 20
                        ((fadeIn(tween(175, 45)) +
                                slideInVertically(tween(230)) { it / amount }) togetherWith
                                (fadeOut(tween(125)) + slideOutVertically(tween(160)) { -it / 22 }))
                            .using(null)
                    }
                },
                label = "Link preview",
            ) { current ->
                val empty = current == LinkPhase.Empty
                val editor = current == LinkPhase.Edit
                if (editor) LaunchedEffect(editing) { if (editing) requester.requestFocus() }
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(min = available)
                        .padding(bottom = if (editor) 16.dp else if (mini) 188.dp else 92.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (empty) {
                        Spacer(Modifier.weight(1f))
                        HomeArtwork()
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "What would you\nlike to download?",
                            style = asterType.headlineMedium,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            "Paste a video, audio or\nplaylist link to get started.",
                            Modifier.padding(top = 4.dp, bottom = 24.dp),
                            style = asterType.bodyMedium,
                            textAlign = TextAlign.Center,
                            color = palette.onSurfaceVariant,
                        )
                    } else if (editor) {
                        Text(
                            "Enter media link",
                            Modifier.fillMaxWidth().padding(top = 12.dp),
                            style = asterType.titleLarge,
                        )
                        Text(
                            "Supports YouTube, SoundCloud, Vimeo, and playlists.",
                            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp),
                            style = asterType.bodySmall,
                            color = palette.onSurfaceVariant,
                        )
                    } else Spacer(Modifier.height(12.dp))
                    val shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)
                    if (!editor) {
                        Surface(
                            onClick = { editing = true },
                            shape = shape,
                            color = glass,
                            border = glassEdge,
                        ) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .padding(start = 16.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.Link, null, Modifier.size(20.dp))
                                Text(
                                    url.ifEmpty { "Paste a link here" },
                                    Modifier.weight(1f).padding(start = 8.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style =
                                        if (empty) asterType.bodyMedium
                                        else asterType.bodySmall.copy(fontFamily = mono),
                                    color =
                                        if (empty) palette.onSurfaceVariant else palette.onSurface,
                                )
                                if (empty)
                                    IconButton(::paste) {
                                        Icon(
                                            Icons.Outlined.ContentPaste,
                                            "Paste",
                                            Modifier.size(20.dp),
                                        )
                                    }
                                else
                                    IconButton({ model.input("") }) {
                                        Icon(Icons.Outlined.Close, "Clear link")
                                    }
                            }
                        }
                    } else
                        TextField(
                            url,
                            { text -> model.input(text, typing = isTypingEdit(url, text)) },
                            Modifier.fillMaxWidth()
                                .focusRequester(requester)
                                .border(BorderStroke(2.dp, palette.primary), shape),
                            singleLine = true,
                            shape = shape,
                            colors =
                                TextFieldDefaults.colors(
                                    focusedContainerColor = glass,
                                    unfocusedContainerColor = glass,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                ),
                            textStyle = asterType.bodySmall.copy(fontFamily = mono),
                            keyboardOptions =
                                KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Done,
                                ),
                            keyboardActions = KeyboardActions(onDone = { editing = false }),
                            placeholder = {
                                Text("Paste a link here", style = asterType.bodyMedium)
                            },
                            leadingIcon = { Icon(Icons.Outlined.Link, null, Modifier.size(20.dp)) },
                            trailingIcon = {
                                if (url.isEmpty())
                                    IconButton(::paste) {
                                        Icon(
                                            Icons.Outlined.ContentPaste,
                                            "Paste",
                                            Modifier.size(20.dp),
                                        )
                                    }
                                else
                                    IconButton({ model.input("") }) {
                                        Icon(Icons.Outlined.Close, "Clear link")
                                    }
                            },
                        )
                    if (empty) {
                        ActionButton(
                            ::paste,
                            Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 56.dp),
                            elevation = ButtonDefaults.buttonElevation(defaultElevation = 5.dp),
                        ) {
                            ActionLabel(Icons.Outlined.ContentPaste, "Paste from clipboard")
                        }
                        Row(
                            Modifier.padding(top = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.Share,
                                null,
                                Modifier.size(15.dp),
                                tint = palette.onSurfaceVariant,
                            )
                            Text(
                                "You can also share links directly to Aster.",
                                Modifier.padding(start = 6.dp),
                                style = asterType.bodySmall,
                                color = palette.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                    } else if (editor) {
                        Surface(
                            onClick = ::paste,
                            shape = CircleShape,
                            color = glass,
                            modifier = Modifier.padding(top = 16.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.ContentPaste, null, Modifier.size(18.dp))
                                Text(
                                    "From clipboard",
                                    Modifier.weight(1f).padding(start = 10.dp),
                                    style = asterType.bodyMedium,
                                )
                                Text("Paste", style = asterType.labelLarge)
                            }
                        }
                    }
                    if (current == LinkPhase.Fetch || (editor && status == "Reading media…")) {
                        if (instant)
                            HorizontalDivider(
                                Modifier.padding(top = 10.dp),
                                color = palette.primary,
                            )
                        else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
                        Text(
                            "Fetching media info…",
                            Modifier.fillMaxWidth().padding(top = 6.dp),
                            style = asterType.bodySmall,
                        )
                        if (!editor) {
                            Spacer(Modifier.height(22.dp))
                            Box(
                                Modifier.fillMaxWidth()
                                    .aspectRatio(16 / 9f)
                                    .background(glass, round),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painterResource(R.drawable.aster_mark),
                                    null,
                                    Modifier.size(38.dp),
                                    tint = palette.onSurface.copy(alpha = .15f),
                                )
                            }
                            listOf(.56f, 1f, .75f, 1f).forEachIndexed { i, width ->
                                Spacer(
                                    Modifier.align(Alignment.Start)
                                        .padding(top = if (i % 3 == 0) 24.dp else 10.dp)
                                        .fillMaxWidth(width)
                                        .height(if (i == 3) 56.dp else 20.dp)
                                        .background(glass, CircleShape)
                                )
                            }
                        }
                    } else if (current == LinkPhase.Error || (editor && status.isNotEmpty())) {
                        Text(
                            status,
                            Modifier.fillMaxWidth().padding(top = 12.dp),
                            color = palette.error,
                            style = asterType.bodyMedium,
                        )
                        if (validUrl(url)) TextButton({ model.input(url) }) { Text("Retry") }
                    }
                    if (current == LinkPhase.Preview) preview()
                }
            }
        }
    }
}

@Composable
private fun PreviewCard(
    media: Preview,
    url: String,
    mode: Mode,
    choose: (Mode) -> Unit,
    count: Int,
    select: () -> Unit,
    configure: () -> Unit,
    download: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 22.dp)) {
        Box {
            Artwork(media.thumbnail, Modifier.fillMaxWidth().aspectRatio(16 / 9f), 24)
            if (media.duration > 0)
                Text(
                    duration(media.duration),
                    Modifier.align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .background(Color.Black.copy(alpha = .72f), CircleShape)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    color = Color.White,
                    style = asterType.labelSmall,
                )
        }
        Row(
            Modifier.padding(top = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val host =
                remember(url) { android.net.Uri.parse(url).host.orEmpty().removePrefix("www.") }
            Text(
                if (host == "youtu.be" || host == "youtube.com") "YouTube" else host,
                Modifier.widthIn(max = 125.dp)
                    .background(glass, CircleShape)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                style = asterType.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                        media.creator.takeIf { it.isNotBlank() },
                        if (media.playlist) media.itemLabel else null,
                    )
                    .joinToString(" • "),
                style = asterType.bodySmall,
                color = palette.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            media.title,
            Modifier.padding(top = 8.dp, bottom = 20.dp),
            style = asterType.titleLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        ModeSelector(mode, choose = choose)
        Text(
            if (mode == Mode.Music) "Original audio · No conversion" else "MP4 · Best quality",
            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 20.dp),
            textAlign = TextAlign.Center,
            style = asterType.bodySmall,
            fontFamily = mono,
            color = palette.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(
                download,
                Modifier.weight(1f).heightIn(min = 56.dp),
                enabled = media.summary || count > 0,
            ) {
                ActionLabel(
                    Icons.Outlined.Download,
                    if (media.summary) "Download all"
                    else if (media.playlist) "Download $count" else "Download",
                )
            }
            FilledTonalIconButton(
                configure,
                Modifier.size(56.dp),
                enabled = media.summary || count > 0,
            ) {
                Icon(Icons.Outlined.Tune, "Configure download")
            }
        }
        if (media.playlist)
            TextButton(select, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Select videos")
            }
    }
}
