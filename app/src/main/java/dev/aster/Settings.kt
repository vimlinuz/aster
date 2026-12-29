package dev.aster

import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
private fun IconSample(icon: LauncherIcon) {
    val resources = LocalResources.current
    val resource =
        if (icon == LauncherIcon.System) {
            if (isSystemInDarkTheme()) LauncherIcon.Dark.drawable else LauncherIcon.Light.drawable
        } else icon.drawable
    Spacer(
        Modifier.size(38.dp).drawWithCache {
            val image = checkNotNull(ResourcesCompat.getDrawable(resources, resource, null))
            image.setBounds(0, 0, size.width.toInt(), size.height.toInt())
            onDrawBehind { image.draw(drawContext.canvas.nativeCanvas) }
        }
    )
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Text(
        title,
        Modifier.padding(top = 18.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelLarge,
        color = palette.onSurfaceVariant,
    )
    Surface(shape = round, color = glass, border = glassEdge) {
        Column(Modifier.padding(horizontal = 14.dp)) { content() }
    }
}

@Composable
fun Settings(model: AsterModel, prefs: Preferences, mini: Boolean = false) {
    val launcher by model.launcherIcon.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.loadIcon() }
    var dialog by rememberSaveable { mutableStateOf("") }
    val mode = if (prefs[defaultVideo] == true) Mode.Video else Mode.Music
    val pickerMusic = folderPicker(model) { model.set(musicFolder, it) }
    val pickerVideo = folderPicker(model) { model.set(videoFolder, it) }
    val rate = prefs[rateLimit] ?: 0
    @Composable
    fun toggle(
        key: Preferences.Key<Boolean>,
        icon: ImageVector,
        title: String,
        detail: String,
        default: Boolean = false,
    ) {
        val on = prefs[key] ?: default
        Setting(icon, title, detail, { model.set(key, !on) }) { Checkbox(on, null) }
    }
    LazyColumn(contentPadding = PaddingValues(bottom = if (mini) 200.dp else 108.dp)) {
        item {
            Header("Settings")
            Section("Appearance") {
                Setting(
                    Icons.Outlined.Contrast,
                    "Theme",
                    prefs[theme] ?: "Follow system",
                    { dialog = "Theme" },
                )
                Setting(
                    Icons.Outlined.Apps,
                    "App icon",
                    launcher?.label.orEmpty(),
                    { dialog = "App icon" },
                ) {
                    launcher?.let { IconSample(it) }
                }
                toggle(
                    black,
                    Icons.Outlined.DarkMode,
                    "AMOLED mode",
                    "Pure black surfaces in dark theme",
                )
                if (Build.VERSION.SDK_INT >= 31)
                    toggle(
                        dynamicColors,
                        Icons.Outlined.Palette,
                        "Dynamic colors",
                        "Material You wallpaper palette",
                    )
                toggle(
                    reduceMotion,
                    Icons.Outlined.Animation,
                    "Reduce animations",
                    "Minimize transitions between screens",
                )
            }
        }
        item {
            Section("Downloads") {
                Setting(
                    Icons.Outlined.Tune,
                    "Defaults",
                    if (mode == Mode.Music) "Music • Original audio"
                    else "Video • MP4 (Best available)",
                    { dialog = "Defaults" },
                )
                Setting(
                    Icons.Outlined.Folder,
                    "Download directories",
                    Mode.entries.joinToString(" • ") {
                        folderLabel(prefs[it.folderKey()].orEmpty(), it)
                    },
                    { dialog = "Download directories" },
                )
                toggle(
                    askLocation,
                    Icons.Outlined.FolderOpen,
                    "Ask for save location",
                    "Confirm destination before each download",
                )
                toggle(
                    alerts,
                    Icons.Outlined.Notifications,
                    "Result notifications",
                    "Notify when a download finishes or fails",
                    true,
                )
            }
        }
        item {
            Section("Playlist & Metadata") {
                toggle(
                    playlistFolders,
                    Icons.Outlined.CreateNewFolder,
                    "Create playlist subfolders",
                    "Number items in default storage folders",
                )
                val mask = prefs.downloadMetadata()
                val count = MetadataOption.entries.count { it.enabled(mask) }
                Setting(
                    Icons.Outlined.Image,
                    "Download metadata",
                    if (count == 0) "Off by default"
                    else "$count of ${MetadataOption.entries.size} options enabled",
                    { dialog = "Download metadata" },
                ) {
                    Icon(Icons.Outlined.ChevronRight, null)
                }
            }
        }
        item {
            Section("Network") {
                toggle(wifiOnly, Icons.Outlined.Wifi, "Wi-Fi only", "Pause transfers outside Wi-Fi")
                Setting(
                    Icons.Outlined.Speed,
                    "Rate limits & retries",
                    if (rate > 0) "1 transfer • $rate KiB/s • 10 retries"
                    else "Up to 2 transfers • Unlimited • 10 retries",
                    { dialog = "Rate limit" },
                )
            }
        }
        item {
            Section("Storage") {
                Setting(
                    Icons.Outlined.CleaningServices,
                    "Clear cache",
                    "Remove cached artwork and keep partial downloads",
                    { dialog = "Clear cache" },
                )
                Setting(
                    Icons.Outlined.Inventory2,
                    "Clear download archive",
                    "Reset duplicate checks for music or video",
                    { dialog = "Clear download archive" },
                )
                CompositionLocalProvider(LocalContentColor provides palette.error) {
                    Setting(
                        Icons.Outlined.DeleteSweep,
                        "Clear download history",
                        "Remove finished entries without deleting files",
                        { dialog = "Clear download history" },
                    )
                }
            }
        }
        item {
            Section("About") {
                val versions by model.versions.collectAsStateWithLifecycle()
                Setting(Icons.Outlined.Info, "Aster " + BuildConfig.VERSION_NAME, versions)
                Setting(
                    Icons.Outlined.Shield,
                    "Privacy & open-source licenses",
                    "No telemetry, analytics or background tracking",
                    { dialog = "Privacy & open-source licenses" },
                )
            }
        }
    }
    if (dialog.isNotEmpty()) {
        fun close() {
            dialog = ""
        }
        if (
            dialog in
                listOf(
                    "App icon",
                    "Download metadata",
                    "Theme",
                    "Defaults",
                    "Download directories",
                    "Clear download archive",
                )
        ) {
            GlassSheet(model, ::close) {
                Text(
                    dialog,
                    Modifier.fillMaxWidth().padding(bottom = 16.dp),
                    style = asterType.titleMedium,
                )
                when (dialog) {
                    "App icon" -> {
                        SheetGroup {
                            Column(Modifier.selectableGroup()) {
                                LauncherIcon.entries.forEach { icon ->
                                    val chosen = icon == launcher
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .selectable(chosen, role = Role.RadioButton) {
                                                model.changeIcon(icon)
                                                close()
                                            }
                                            .heightIn(min = 64.dp)
                                            .padding(horizontal = 16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        IconSample(icon)
                                        Text(
                                            icon.label,
                                            Modifier.weight(1f),
                                            style = asterType.bodyLarge,
                                        )
                                        RadioButton(chosen, null)
                                    }
                                }
                            }
                        }
                        Text(
                            "Follow system uses your phone’s theme. Your launcher may take a moment to update or apply its own icon colors.",
                            Modifier.padding(top = 12.dp),
                            style = asterType.bodySmall,
                            color = palette.onSurfaceVariant,
                        )
                    }
                    "Download metadata" -> {
                        var choices by rememberSaveable {
                            mutableIntStateOf(prefs.downloadMetadata())
                        }
                        MetadataChoices(choices) { choices = it }
                        ActionButton(
                            {
                                model.set(metadataDefaults, choices)
                                close()
                            },
                            Modifier.fillMaxWidth().padding(top = 16.dp),
                        ) {
                            Text("Save defaults")
                        }
                    }
                    "Theme" ->
                        SheetGroup {
                            Column(Modifier.selectableGroup()) {
                                listOf("System", "Light", "Dark").forEach { value ->
                                    val selected = (prefs[theme] ?: "System") == value
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .selectable(selected, role = Role.RadioButton) {
                                                model.set(theme, value)
                                                close()
                                            }
                                            .heightIn(min = 56.dp)
                                            .padding(horizontal = 16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        RadioButton(selected, null)
                                        Text(value, style = asterType.bodyLarge)
                                    }
                                }
                            }
                        }
                    "Defaults" ->
                        ModeSelector(mode) {
                            model.set(defaultVideo, it == Mode.Video)
                            close()
                        }
                    "Download directories" -> {
                        SheetGroup {
                            Mode.entries.forEach { m ->
                                val path = prefs[m.folderKey()].orEmpty()
                                Column(Modifier.padding(horizontal = 14.dp)) {
                                    Setting(
                                        Icons.Outlined.Folder,
                                        m.name,
                                        folderLabel(path, m),
                                        {
                                            (if (m == Mode.Music) pickerMusic else pickerVideo)
                                                .launch(null)
                                        },
                                    ) {
                                        Icon(Icons.Outlined.ChevronRight, null)
                                    }
                                    if (path.isNotEmpty())
                                        TextButton({ model.set(m.folderKey(), "") }) {
                                            Text("Use default")
                                        }
                                }
                                if (m != Mode.entries.last())
                                    HorizontalDivider(color = palette.onSurface.copy(alpha = .09f))
                            }
                        }
                        TextButton(::close) { Text("Done") }
                    }
                    "Clear download archive" -> {
                        Text(
                            "Keep files and history. Previously downloaded items can be downloaded again.",
                            style = asterType.bodyMedium,
                            color = palette.onSurfaceVariant,
                        )
                        Mode.entries.forEach { m ->
                            Spacer(Modifier.height(12.dp))
                            DestructiveRow("Clear $m archive", Icons.Outlined.Inventory2) {
                                model.clear(m)
                                close()
                            }
                        }
                        TextButton(::close) { Text("Cancel") }
                    }
                }
            }
            return
        }
        var input by rememberSaveable(dialog) { mutableStateOf(rate.toString()) }
        val confirmation = dialog in listOf("Clear download history", "Clear cache", "Rate limit")
        AlertDialog(
            onDismissRequest = ::close,
            title = { Text(dialog) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when (dialog) {
                        "Rate limit" ->
                            OutlinedTextField(
                                input,
                                { if (it.length <= 7 && it.all(Char::isDigit)) input = it },
                                singleLine = true,
                                label = { Text("KiB/s · 0 for unlimited") },
                                keyboardOptions =
                                    KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                        "Clear cache" ->
                            Text("Clear cached artwork? Downloads and partial files will be kept.")
                        "Clear download history" ->
                            Text(
                                "Remove completed, cancelled and skipped entries? Files and duplicate records will be kept."
                            )
                        else ->
                            Text(
                                "Download only media you have permission to save. History stays on this device. Previews contact the source and artwork providers.\n\nAster source · MIT\nAndroidX, Kotlin, Coil · Apache 2.0\nPlus Jakarta Sans, JetBrains Mono · OFL 1.1\nyoutubedl-android · GPLv3\nyt-dlp source · Unlicense\nFFmpeg · LGPL/GPL depending on build. See README for distribution terms."
                            )
                    }
                }
            },
            confirmButton = {
                TextButton({
                    when (dialog) {
                        "Rate limit" -> model.set(rateLimit, input.toIntOrNull() ?: 0)
                        "Clear download history" -> model.clearHistory()
                        "Clear cache" -> model.clearArtwork()
                    }
                    close()
                }) {
                    Text(
                        if (dialog == "Rate limit") "Save"
                        else if (confirmation) "Clear" else "Done"
                    )
                }
            },
            dismissButton = { if (confirmation) TextButton(::close) { Text("Cancel") } },
        )
    }
}

fun Mode.folderKey() = if (this == Mode.Music) musicFolder else videoFolder

fun folderLabel(path: String, mode: Mode) =
    if (path.isEmpty()) mode.folder
    else
        path.toUri().lastPathSegment?.substringAfter(':')?.ifEmpty { "Selected storage" }
            ?: "Selected folder"

@Composable
fun folderPicker(model: AsterModel, onPick: (String) -> Unit) =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null)
            runCatching {
                    model.app.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                    onPick(uri.toString())
                }
                .onFailure { model.message("Cannot retain folder access") }
    }

@Composable
fun ModeSelector(mode: Mode, musicLabel: String = "Music", choose: (Mode) -> Unit) {
    Surface(
        color = if (darkSurface) glass else palette.surfaceContainerHigh.copy(alpha = .78f),
        border = glassEdge,
        shape = CircleShape,
    ) {
        val instant = LocalReducedMotion.current
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
        val position =
            animateFloatAsState(
                mode.ordinal.toFloat(),
                if (instant) snap() else spring(.86f, 600f),
                label = "Media mode",
            )
        Box(Modifier.fillMaxWidth().padding(4.dp)) {
            Box(Modifier.matchParentSize()) {
                Spacer(
                    Modifier.fillMaxHeight()
                        .fillMaxWidth(.5f)
                        .graphicsLayer { translationX = size.width * position.value * direction }
                        .background(palette.primary, CircleShape)
                )
            }
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                Mode.entries.forEach { m ->
                    val icon =
                        if (m == Mode.Music) Icons.Outlined.MusicNote else Icons.Outlined.Movie
                    val tint by
                        animateColorAsState(
                            if (m == mode) palette.onPrimary else palette.primary,
                            if (instant) snap() else tween(160),
                            label = "Mode tint",
                        )
                    CompositionLocalProvider(
                        LocalContentColor provides tint,
                        LocalTextStyle provides asterType.labelLarge,
                    ) {
                        Row(
                            Modifier.weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .selectable(m == mode, role = Role.RadioButton) { choose(m) }
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ActionLabel(icon, if (m == Mode.Music) musicLabel else m.name)
                        }
                    }
                }
            }
        }
    }
}
