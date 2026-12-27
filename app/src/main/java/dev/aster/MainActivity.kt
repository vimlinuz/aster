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
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
                } else lavender(dark)
            if (amoled) base.copy(background = Color.Black, surface = Color.Black) else base
        }
    BackHandler(page != 0) { model.page.value = 0 }
    MaterialTheme(
        colorScheme = colors,
        typography = asterType,
    ) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                var playlist by rememberSaveable(page) { mutableStateOf(false) }
                Column(Modifier.widthIn(max = 620.dp).fillMaxSize().padding(horizontal = 16.dp)) {
                    key(page) {
                        when (page) {
                            0 ->
                                Home(model, prefs[defaultVideo] == true, playlist) { playlist = it }
                            1 -> Downloads(model)
                            2 -> Settings(model, prefs)
                        }
                    }
                }
                if (!playlist && !WindowInsets.isImeVisible)
                    Dock(
                        page,
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                        prefs[reduceMotion] == true,
                    ) {
                        model.page.value = it
                    }
            }
        }
    }
}

@Composable
private fun Dock(page: Int, modifier: Modifier, reduceMotion: Boolean, choose: (Int) -> Unit) {
    Surface(
        modifier.padding(horizontal = 20.dp).widthIn(max = 430.dp).fillMaxWidth(),
        shape = CircleShape,
        color = palette.surfaceContainerHigh,
        shadowElevation = 4.dp,
        border = BorderStroke(1.dp, palette.outlineVariant.copy(alpha = .48f)),
    ) {
        Row(Modifier.padding(5.dp)) {
            listOf(
                    "Home" to Icons.Outlined.Home,
                    "Downloads" to Icons.Outlined.Download,
                    "Settings" to Icons.Outlined.Settings,
                )
                .forEachIndexed { i, (label, icon) ->
                    val active = page == i
                    val tint by
                        androidx.compose.animation.animateColorAsState(
                            if (active) palette.secondaryContainer else Color.Transparent,
                            animationSpec =
                                androidx.compose.animation.core.tween(if (reduceMotion) 0 else 120),
                            label = "Tab",
                        )
                    Surface(
                        selected = active,
                        onClick = { choose(i) },
                        shape = CircleShape,
                        color = tint,
                        contentColor =
                            if (active) palette.onSecondaryContainer else palette.onSurfaceVariant,
                        modifier =
                            Modifier.weight(if (i == 1) 1.28f else if (i == 2) 1.12f else 1f),
                    ) {
                        BoxWithConstraints(
                            Modifier.heightIn(min = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val compact =
                                maxWidth < 86.dp && i != 0 ||
                                    maxWidth < 67.dp ||
                                    androidx.compose.ui.platform.LocalDensity.current.fontScale >
                                        1.18f
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(icon, if (compact) label else null, Modifier.size(19.dp))
                                if (!compact) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(label, fontSize = 13.sp, maxLines = 1)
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
            mutableStateOf(preview?.entries?.indices?.toSet().orEmpty())
        }
    var skip by rememberSaveable(preview) { mutableStateOf(true) }
    val media = preview
    LaunchedEffect(media) { if (media == null) showPlaylist(false) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    if (media != null && playlist) {
        Playlist(
            model,
            media,
            selected,
            { selected = it },
            skip,
            { skip = it },
            { showPlaylist(false) },
            { configure = true },
        )
    } else {
        val current = model.activeTask.collectAsStateWithLifecycle(initialValue = null)
        LazyColumn(
            contentPadding = PaddingValues(bottom = 105.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Header("Aster", brand = true) {
                    IconButton({ model.page.value = 2 }) {
                        Icon(Icons.Outlined.Settings, "Settings")
                    }
                }
            }
            item {
                TextField(
                    url,
                    model::input,
                    Modifier.fillMaxWidth().border(1.dp, palette.outlineVariant, round),
                    singleLine = true,
                    shape = round,
                    colors = fieldColors(),
                    placeholder = { Text("Media or playlist URL") },
                    leadingIcon = { Icon(Icons.Outlined.Link, null, tint = palette.primary) },
                    trailingIcon = {
                        if (url.isNotEmpty())
                            IconButton({ model.input("") }) {
                                Icon(Icons.Outlined.Close, "Clear link")
                            }
                    },
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        {
                            val clip =
                                model.app.getSystemService(ClipboardManager::class.java).primaryClip
                            val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                            if (!text.isNullOrBlank()) {
                                model.accept(text.toString())
                                focus.clearFocus()
                            } else model.message("Copy a media link first")
                        },
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        border = BorderStroke(1.dp, palette.outlineVariant),
                    ) {
                        ActionLabel(Icons.Outlined.ContentPaste, "Paste")
                    }
                    FilledTonalButton(
                        {
                            focus.clearFocus()
                            model.input(url)
                        },
                        enabled = validUrl(url) && status != "Reading media…",
                    ) {
                        ActionLabel(Icons.Outlined.Search, "Fetch info")
                    }
                }
            }
            if (status.isNotBlank())
                item {
                    if (status == "Reading media…") LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(status, color = palette.onSurfaceVariant)
                }
            if (media != null)
                item {
                    Surface(
                        shape = round,
                        color = palette.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box {
                                Artwork(
                                    media.thumbnail,
                                    Modifier.fillMaxWidth().aspectRatio(16f / 9),
                                    16,
                                )
                                if (media.duration > 0)
                                    Surface(
                                        Modifier.align(Alignment.BottomEnd).padding(8.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        color = Color.Black.copy(alpha = .7f),
                                    ) {
                                        Text(
                                            duration(media.duration),
                                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                            }
                            Text(
                                media.title,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (media.creator.isNotBlank())
                                    Text(
                                        media.creator,
                                        Modifier.weight(1f, false),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = palette.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                if (media.playlist) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.QueueMusic,
                                        null,
                                        Modifier.padding(horizontal = 6.dp).size(17.dp),
                                        tint = palette.primary,
                                    )
                                    Text(
                                        "${media.entries.size} items",
                                        color = palette.primary,
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    { configure = true },
                                    Modifier.weight(1f).heightIn(min = 48.dp),
                                    enabled = selected.isNotEmpty(),
                                    contentPadding = PaddingValues(8.dp),
                                ) {
                                    ActionLabel(Icons.Outlined.Download, "Download")
                                }
                                if (media.playlist)
                                    FilledTonalButton(
                                        { showPlaylist(true) },
                                        Modifier.heightIn(min = 48.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                    ) {
                                        Text("Select items")
                                    }
                            }
                        }
                    }
                }
            current.value?.let { task ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Active download", Modifier.weight(1f))
                        TextButton({ model.page.value = 1 }) { Text("View all") }
                    }
                    Surface(
                        onClick = { model.page.value = 1 },
                        shape = round,
                        color = palette.surfaceContainer,
                    ) {
                        Column(Modifier.padding(16.dp)) { Transfer(task, small = true) }
                    }
                }
            }
        }
    }
    if (configure && media != null)
        Configuration(model, media, video, selected.size, { configure = false }) { options ->
            if (Build.VERSION.SDK_INT >= 33)
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            model.enqueue(
                media.entries.filterIndexed { i, _ -> i in selected },
                options,
                skip,
                media.title.takeIf { media.playlist },
            )
            configure = false
            showPlaylist(false)
        }
}
