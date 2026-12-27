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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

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
    MaterialTheme(
        colorScheme = colors,
        typography = asterType,
    ) {
        Surface(Modifier.fillMaxSize()) {
            Box(
                Modifier.then(if (amoled || dynamic) Modifier else Modifier.ambient(dark))
                    .safeDrawingPadding(),
                contentAlignment = Alignment.TopCenter,
            ) {
                var playlist by rememberSaveable(page) { mutableStateOf(false) }
                val active by model.activeTask.collectAsStateWithLifecycle(null)
                val mini = active.takeIf { page != 1 && !playlist && !WindowInsets.isImeVisible }
                val instant = prefs[reduceMotion] == true
                AnimatedContent(
                    targetState = page,
                    modifier = Modifier.widthIn(max = 620.dp).fillMaxSize(),
                    transitionSpec = {
                        if (instant) EnterTransition.None togetherWith ExitTransition.None
                        else {
                            val direction = if (targetState > initialState) 1 else -1
                            val enter =
                                slideInHorizontally(spring(dampingRatio = 1f, stiffness = 480f)) {
                                    direction * it / 16
                                } +
                                    scaleIn(
                                        spring(dampingRatio = 1f, stiffness = 480f),
                                        initialScale = .983f,
                                    ) +
                                    fadeIn(tween(155, 25))
                            val exit =
                                slideOutHorizontally(tween(150)) { -direction * it / 24 } +
                                    scaleOut(tween(150), targetScale = .988f) +
                                    fadeOut(tween(110))
                            enter togetherWith exit
                        }
                    },
                    label = "Tab content",
                ) { destination ->
                    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                        when (destination) {
                            0 ->
                                Home(model, prefs[defaultVideo] == true, playlist, mini != null) {
                                    playlist = it
                                }
                            1 -> Downloads(model)
                            2 -> Downloads(model, history = true, mini = mini != null)
                            3 -> Settings(model, prefs, mini != null)
                        }
                    }
                }
                if (!playlist && !WindowInsets.isImeVisible) {
                    if (mini != null)
                        ActiveIndicator(
                            model,
                            mini,
                            Modifier.align(Alignment.BottomCenter)
                                .padding(start = 20.dp, end = 20.dp, bottom = 84.dp),
                        )
                    Dock(
                        page,
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                        instant,
                    ) {
                        model.page.value = it
                    }
                }
            }
        }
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
        "History" to Icons.Outlined.History,
        "Settings" to Icons.Outlined.Settings,
    )

@Composable
private fun Dock(page: Int, modifier: Modifier, reduceMotion: Boolean, choose: (Int) -> Unit) {
    val density = LocalDensity.current
    val available = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val extra = (78 * density.fontScale).dp.takeIf { available >= 226.dp + it } ?: 0.dp
    // The front moves first. The trailing edge catches up without overshooting the dock.
    val target = 48.dp * page
    val front =
        animateDpAsState(
            target,
            if (reduceMotion) snap() else spring(.85f, 650f),
            label = "Pill front",
        )
    val tail =
        animateDpAsState(
            target,
            if (reduceMotion) snap() else spring(1f, 450f),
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
                    val width =
                        animateDpAsState(
                            if (selected) 48.dp + extra else 48.dp,
                            if (reduceMotion) snap() else spring(1f, 550f),
                            label = "Tab width",
                        )
                    val tint by
                        animateColorAsState(
                            if (selected) palette.onPrimary else palette.onSurfaceVariant,
                            if (reduceMotion) snap() else tween(170),
                            label = "Tab color",
                        )
                    Surface(
                        selected = selected,
                        onClick = { choose(index) },
                        shape = CircleShape,
                        color = Color.Transparent,
                        contentColor = tint,
                        interactionSource = interaction,
                        modifier =
                            Modifier.height(48.dp).layout { measurable, constraints ->
                                val w =
                                    width.value
                                        .roundToPx()
                                        .coerceIn(constraints.minWidth, constraints.maxWidth)
                                val item =
                                    measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                                layout(item.width, item.height) { item.place(0, 0) }
                            },
                    ) {
                        Row(
                            Modifier.clipToBounds().graphicsLayer {
                                scaleX = scale.value
                                scaleY = scale.value
                            },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(icon, label, Modifier.size(20.dp))
                            if (extra > 0.dp) {
                                AnimatedVisibility(
                                    visible = selected,
                                    enter =
                                        expandHorizontally(
                                            if (reduceMotion) snap() else spring(1f, 550f),
                                            expandFrom = Alignment.Start,
                                        ) + fadeIn(if (reduceMotion) snap() else tween(135, 55)),
                                    exit =
                                        shrinkHorizontally(
                                            if (reduceMotion) snap() else spring(1f, 550f),
                                            shrinkTowards = Alignment.Start,
                                        ) + fadeOut(if (reduceMotion) snap() else tween(85)),
                                ) {
                                    Text(
                                        label,
                                        Modifier.padding(start = 7.dp).clearAndSetSemantics {},
                                        style = asterType.labelMedium,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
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
    var selected by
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
    val media = preview
    LaunchedEffect(media) { if (media == null) showPlaylist(false) }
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
    if (media != null && playlist && media.summary) {
        BackHandler { showPlaylist(false) }
        var failed by remember(url) { mutableStateOf(false) }
        LaunchedEffect(url, failed) {
            if (!failed && !model.selectVideos(url)) failed = true
        }
        Header("Select videos") { TextButton({ showPlaylist(false) }) { Text("Back") } }
        Text(
            media.title,
            style = asterType.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(16.dp))
        if (failed) {
            Text("Could not load the video list.")
            TextButton({ failed = false }) { Text("Retry") }
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Loading videos…", Modifier.padding(top = 12.dp))
        }
    } else if (media != null && playlist) {
        Playlist(
            model,
            media,
            mode,
            selected,
            { selected = it },
            skip,
            { skip = it },
            { showPlaylist(false) },
            { configure = true },
        )
    } else {
        LinkScreen(model, url, status, media, mini) {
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
                                mode.extension,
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

@Composable
private fun LinkScreen(
    model: AsterModel,
    url: String,
    status: String,
    media: Preview?,
    mini: Boolean,
    preview: @Composable () -> Unit,
) {
    val requester = remember { FocusRequester() }
    var editing by remember { mutableStateOf(false) }
    val empty = url.isEmpty() && !editing
    val fetching = status == "Reading media…"
    val prefs by model.prefs.collectAsStateWithLifecycle()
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
    LaunchedEffect(editing) { if (editing) requester.requestFocus() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = maxHeight
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = available)
                .padding(bottom = if (editing) 16.dp else if (mini) 188.dp else 92.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Header("Aster", brand = true) {
                if (editing) TextButton({ editing = false }) { Text("Cancel") }
            }
            if (empty) {
                Spacer(Modifier.weight(1f))
                Image(
                    painterResource(
                        if (darkSurface) R.drawable.orbit_dark else R.drawable.orbit_light
                    ),
                    null,
                    Modifier.size(224.dp, 176.dp)
                        .background(
                            Brush.radialGradient(listOf(Color(0x264285F4), Color.Transparent))
                        ),
                )
                Text(
                    "What would you\nlike to download?",
                    style = asterType.headlineMedium,
                    textAlign = TextAlign.Center,
                )
                Text(
                    "Paste a video, audio or playlist link to get started.",
                    Modifier.padding(top = 8.dp, bottom = 24.dp),
                    style = asterType.bodyMedium,
                    textAlign = TextAlign.Center,
                    color = palette.onSurfaceVariant,
                )
            } else if (editing) {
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
            if (!editing) {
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
                            color = if (empty) palette.onSurfaceVariant else palette.onSurface,
                        )
                        if (empty)
                            IconButton(::paste) {
                                Icon(Icons.Outlined.ContentPaste, "Paste", Modifier.size(20.dp))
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
                    placeholder = { Text("Paste a link here", style = asterType.bodyMedium) },
                    leadingIcon = { Icon(Icons.Outlined.Link, null, Modifier.size(20.dp)) },
                    trailingIcon = {
                        if (url.isEmpty())
                            IconButton(::paste) {
                                Icon(Icons.Outlined.ContentPaste, "Paste", Modifier.size(20.dp))
                            }
                        else
                            IconButton({ model.input("") }) {
                                Icon(Icons.Outlined.Close, "Clear link")
                            }
                    },
                )
            if (empty) {
                Button(
                    ::paste,
                    Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 56.dp),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 5.dp),
                ) {
                    ActionLabel(Icons.Outlined.ContentPaste, "Paste from clipboard")
                }
                Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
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
            } else if (editing) {
                Surface(
                    onClick = ::paste,
                    shape = CircleShape,
                    color = glass,
                    modifier = Modifier.padding(top = 16.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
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
            if (fetching) {
                if (prefs[reduceMotion] == true)
                    HorizontalDivider(Modifier.padding(top = 10.dp), color = palette.primary)
                else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
                Text(
                    "Fetching media info…",
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    style = asterType.bodySmall,
                )
                if (!editing) {
                    Spacer(Modifier.height(22.dp))
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(16 / 9f).background(glass, round),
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
            } else if (status.isNotEmpty()) {
                Text(
                    status,
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    color = palette.error,
                    style = asterType.bodyMedium,
                )
                if (validUrl(url)) TextButton({ model.input(url) }) { Text("Retry") }
            }
            if (!editing) preview()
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
        ModeSelector(mode, choose)
        Text(
            "${mode.extension.uppercase()} · Best quality",
            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 20.dp),
            textAlign = TextAlign.Center,
            style = asterType.bodySmall,
            fontFamily = mono,
            color = palette.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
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
