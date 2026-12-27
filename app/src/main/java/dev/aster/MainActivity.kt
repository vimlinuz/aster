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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage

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
private fun Screens(model: AsterModel) {
    val prefs by model.prefs.collectAsStateWithLifecycle()
    val page by model.page.collectAsStateWithLifecycle()
    val rows by model.tasks.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val dark =
        when (prefs[theme]) {
            "Light" -> false
            "Dark" -> true
            else -> isSystemInDarkTheme()
        }
    val colors =
        when {
            Build.VERSION.SDK_INT >= 31 ->
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            dark -> darkColorScheme()
            else -> lightColorScheme()
        }
    val pages = listOf("Home", "Downloads", "Settings")
    BackHandler(page != 0) { model.page.value = 0 }
    MaterialTheme(
        colorScheme =
            if (dark && prefs[black] == true)
                colors.copy(background = Color.Black, surface = Color.Black)
            else colors
    ) {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    pages.forEachIndexed { i, name ->
                        NavigationBarItem(
                            page == i,
                            { model.page.value = i },
                            icon = {
                                Text(
                                    listOf("⌂", "↓", "⚙")[i],
                                    style = MaterialTheme.typography.titleLarge,
                                )
                            },
                            label = { Text(name) },
                        )
                    }
                }
            }
        ) { padding ->
            Column(Modifier.padding(padding).padding(horizontal = 20.dp).imePadding()) {
                Text(
                    if (page == 0) "Aster" else pages[page],
                    Modifier.padding(vertical = 16.dp),
                    style = MaterialTheme.typography.headlineMedium,
                )
                when (page) {
                    0 -> Home(model, rows, prefs[defaultVideo] == true)
                    1 -> Downloads(model, rows)
                    2 -> Settings(model, prefs)
                }
            }
        }
    }
}

@Composable
fun Choices(names: List<String>, selected: String, choose: (String) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        names.forEachIndexed { i, name ->
            SegmentedButton(
                selected == name,
                { choose(name) },
                shape = SegmentedButtonDefaults.itemShape(i, names.size),
            ) {
                Text(name)
            }
        }
    }
}

@Composable
private fun Home(model: AsterModel, rows: List<Task>, video: Boolean) {
    val url by model.url.collectAsStateWithLifecycle()
    val preview by model.preview.collectAsStateWithLifecycle()
    val status by model.status.collectAsStateWithLifecycle()
    var mode by rememberSaveable(video) { mutableStateOf(if (video) Mode.Video else Mode.Music) }
    var selected by
        remember(preview) { mutableStateOf(preview?.entries?.indices?.toSet().orEmpty()) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            OutlinedTextField(
                url,
                model::input,
                Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Media or playlist URL") },
                trailingIcon = {
                    TextButton({
                        val clip =
                            model.app.getSystemService(ClipboardManager::class.java).primaryClip
                        clip?.getItemAt(0)?.text?.toString()?.let(model::accept)
                    }) {
                        Text("Paste")
                    }
                },
            )
        }
        item { Choices(Mode.entries.map { it.name }, mode.name) { mode = Mode.valueOf(it) } }
        rows.find { it.stage.active }?.let { item { Transfer(it, rows, true) } }
        if (status.isNotBlank())
            item {
                Text(status)
                if (validUrl(url) && !status.startsWith("Reading"))
                    TextButton({ model.input(url) }) { Text("Try again") }
            }
        preview?.let { media ->
            item {
                media.thumbnail?.let {
                    AsyncImage(it, "Cover", Modifier.fillMaxWidth().height(170.dp))
                }
                Text(media.title, style = MaterialTheme.typography.titleLarge)
                Text(
                    listOfNotNull(
                            media.creator.takeIf { it.isNotBlank() },
                            if (media.playlist) "${media.entries.size} items"
                            else if (media.duration > 0)
                                "%d:%02d".format(media.duration / 60, media.duration % 60)
                            else null,
                        )
                        .joinToString(" · ")
                )
            }
            item {
                Button(
                    {
                        if (Build.VERSION.SDK_INT >= 33)
                            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        model.enqueue(media.entries.filterIndexed { i, _ -> i in selected }, mode)
                    },
                    Modifier.fillMaxWidth(),
                    enabled = selected.isNotEmpty(),
                ) {
                    Text(if (media.playlist) "Download ${selected.size} selected" else "Download")
                }
                if (media.playlist)
                    Row {
                        TextButton({ selected = media.entries.indices.toSet() }) {
                            Text("Select all")
                        }
                        TextButton({ selected = emptySet() }) { Text("Clear selection") }
                    }
            }
            if (media.playlist)
                itemsIndexed(media.entries) { i, entry ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(
                            i in selected,
                            { selected = if (it) selected + i else selected - i },
                        )
                        Text("${i + 1}. ${entry.title}")
                    }
                }
        }
    }
}
