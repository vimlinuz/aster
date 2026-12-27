package dev.aster

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences

@Composable
fun Settings(model: AsterModel, prefs: Preferences) {
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Default mode")
        Choices(listOf("Music", "Video"), if (prefs[defaultVideo] == true) "Video" else "Music") {
            model.set(defaultVideo, it == "Video")
        }
        Mode.entries.forEach { mode ->
            val key = if (mode == Mode.Music) musicFolder else videoFolder
            val picker =
                rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri
                    ->
                    if (uri != null)
                        runCatching {
                                model.app.contentResolver.takePersistableUriPermission(
                                    uri,
                                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                )
                                model.set(key, uri.toString())
                            }
                            .onFailure { model.message("Cannot retain folder access") }
                }
            Text("$mode · " + prefs[key].orEmpty().ifBlank { mode.folder })
            Row {
                TextButton({ picker.launch(null) }) { Text("Choose folder") }
                TextButton({ model.set(key, "") }) { Text("Use default") }
            }
        }
        HorizontalDivider()
        Choices(listOf("System", "Light", "Dark"), prefs[theme] ?: "System") {
            model.set(theme, it)
        }
        listOf(
                black to "AMOLED black in dark mode",
                wifiOnly to "Wi-Fi only",
                alerts to "Result notifications",
            )
            .forEach { (key, title) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f))
                    Switch(prefs[key] ?: (key == alerts), { model.set(key, it) })
                }
            }
        var rate by
            remember(prefs[rateLimit]) { mutableStateOf(prefs[rateLimit]?.toString().orEmpty()) }
        OutlinedTextField(
            rate,
            { if (it.length <= 7 && it.all(Char::isDigit)) rate = it },
            label = { Text("KiB/s limit · 0 for unlimited") },
            singleLine = true,
        )
        TextButton({
            model.set(rateLimit, rate.toIntOrNull() ?: 0)
            model.message("Saved for next download")
        }) {
            Text("Save rate limit")
        }
        HorizontalDivider()
        Text("Clear duplicate records without deleting files or history.")
        Mode.entries.forEach { mode ->
            TextButton({
                model.clear(mode)
                model.message("$mode archive cleared")
            }) {
                Text("Clear $mode archive")
            }
        }
        HorizontalDivider()
        Text("Aster " + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.titleLarge)
        val versions by model.versions.collectAsState()
        Text(versions)
        Text("Download only media you have permission to save. History stays on this device.")
        Text(
            "Aster source · MIT\nAndroidX, Kotlin, Coil · Apache 2.0\nyoutubedl-android · GPLv3\nyt-dlp source · Unlicense\nFFmpeg · LGPL/GPL depending on build. See README for distribution terms."
        )
        Spacer(Modifier.height(16.dp))
    }
}
