package dev.aster

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.datastore.preferences.core.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class AsterModel(application: Application) : AndroidViewModel(application) {
    val app = application as Aster
    private val queue = app.queue
    val activeTask = queue.observeActive().distinctUntilChanged()
    val downloads =
        queue
            .observe()
            .map(::downloadList)
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), DownloadList())
    val prefs =
        app.preferences.data.stateIn(viewModelScope, SharingStarted.Eagerly, emptyPreferences())
    val url = MutableStateFlow("")
    val page = MutableStateFlow(0)
    val preview = MutableStateFlow<Preview?>(null)
    val status = MutableStateFlow("")
    val versions =
        flow {
                emit(
                    runCatching { app.engine.versions() }
                        .getOrDefault("Engine versions unavailable")
                )
            }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.Lazily, "Checking versions…")
    private var lookup: Job? = null

    fun <T> set(key: Preferences.Key<T>, value: T) {
        viewModelScope.launch { app.preferences.edit { it[key] = value } }
    }

    fun clearHistory() {
        viewModelScope.launch { queue.clearHistory() }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clearArtwork() {
        viewModelScope.launch {
            val loader = coil.Coil.imageLoader(app)
            loader.memoryCache?.clear()
            withContext(Dispatchers.IO) { loader.diskCache?.clear() }
        }
    }

    fun pauseAll() {
        viewModelScope.launch { queue.pauseAll() }
    }

    fun resumeAll() {
        viewModelScope.launch {
            queue.resumeAll()
            start()
        }
    }

    fun input(text: String) {
        lookup?.cancel()
        url.value = text.trim()
        preview.value = null
        status.value = ""
        if (url.value.isBlank()) return
        val link = url.value
        if (!validUrl(link)) {
            status.value = "Enter an HTTP or HTTPS link."
            return
        }
        lookup = viewModelScope.launch {
            delay(500)
            status.value = "Reading media…"
            val result =
                withContext(Dispatchers.IO) { runCatching { app.engine.inspect(link) }.getOrNull() }
            preview.value = result
            status.value =
                if (result == null) "Could not read media. Check the link and connection." else ""
        }
    }

    fun accept(text: String) {
        page.value = 0
        input(Regex("""https?://\S+""").find(text)?.value ?: text)
    }

    fun start() {
        runCatching { app.startForegroundService(Intent(app, DownloadService::class.java)) }
            .onFailure { message("Open Downloads and resume the queue.") }
    }

    fun resumePending() {
        viewModelScope.launch {
            app.recovered.await()
            if (queue.next() != null) start()
        }
    }

    fun enqueue(entries: List<Entry>, options: DownloadConfig, skip: Boolean, playlist: String?) {
        val mode = options.mode
        val dest = options.folder
        val group =
            playlist
                ?.takeIf { prefs.value[playlistFolders] == true && dest.isEmpty() }
                ?.let { safeName(it).trim('.').ifBlank { "Playlist" } }
        val batch = UUID.randomUUID().toString()
        viewModelScope.launch {
            queue.insert(
                entries.mapIndexed { index, it ->
                    Task(
                        url = it.url,
                        title =
                            if (playlist == null) options.filename.ifBlank { it.title }
                            else if (group != null) "%03d %s".format(index + 1, it.title)
                            else it.title,
                        originalAudio = options.format == "original",
                        artwork = it.thumbnail,
                        format = options.format,
                        quality = options.quality,
                        embed = options.embed,
                        subfolder = group,
                        repeat = !skip,
                        key = it.key,
                        mode = mode,
                        destination = dest,
                        batch = batch,
                    )
                }
            )
            page.value = 1
            if (!options.queued) start()
        }
    }

    fun change(task: Task, stage: Stage) {
        viewModelScope.launch {
            if (stage == Stage.Queued) {
                val row = queue.get(task.id) ?: return@launch
                if (row.stage == Stage.Completed || row.stage == Stage.Skipped) {
                    queue.insert(
                        listOf(
                            row.copy(
                                id = 0,
                                stage = stage,
                                repeat = true,
                                format = if (row.originalAudio == true) "original" else row.format,
                                uri = null,
                                percent = -1,
                                detail = "",
                                batch = UUID.randomUUID().toString(),
                            )
                        )
                    )
                } else if (row.stage in listOf(Stage.Paused, Stage.Cancelled, Stage.Failed)) {
                    queue.update(row.copy(stage = stage, percent = -1, detail = ""))
                }
                start()
            } else if (stage == Stage.Cancelled && task.stage == Stage.Paused) {
                if (queue.cancelPaused(task.id) == 1)
                    withContext(Dispatchers.IO) {
                        app.directory(task.id).deleteRecursively()
                    }
            } else queue.transition(task.id, stage)
        }
    }

    fun remove(row: Task, deleteFile: Boolean) {
        viewModelScope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    if (
                        deleteFile &&
                            !runCatching { app.storage.delete(Uri.parse(row.uri)) }
                                .getOrDefault(false)
                    )
                        return@withContext false
                    app.directory(row.id).deleteRecursively()
                    if (deleteFile) queue.forget(row.archive())
                    queue.remove(row)
                    true
                }
            if (!ok) message("Cannot delete file. Check access in your file manager.")
        }
    }

    fun clear(mode: Mode) {
        viewModelScope.launch { queue.clear(mode) }
    }

    fun message(text: String) = Toast.makeText(app, text, Toast.LENGTH_LONG).show()
}

// Build the tabs together on the worker dispatcher, preserving queue order within each group.
data class DownloadList(
    val all: List<Task> = emptyList(),
    val active: List<Task> = emptyList(),
    val completed: List<Task> = emptyList(),
    val failed: List<Task> = emptyList(),
    val running: Boolean = false,
    val queued: Boolean = false,
    val paused: Boolean = false,
    val batchLabel: String? = null,
)

fun downloadList(rows: List<Task>): DownloadList {
    val running = mutableListOf<Task>()
    val queued = mutableListOf<Task>()
    val history = mutableListOf<Task>()
    val paused = mutableListOf<Task>()
    val completed = mutableListOf<Task>()
    val failed = mutableListOf<Task>()
    for (row in rows) {
        when {
            row.stage.active -> running.add(row)
            row.stage == Stage.Queued -> queued.add(row)
            else -> {
                history.add(row)
                when (row.stage) {
                    Stage.Paused -> paused.add(row)
                    Stage.Completed -> completed.add(row)
                    Stage.Failed -> failed.add(row)
                    else -> Unit
                }
            }
        }
    }
    val label =
        running.firstOrNull()?.let { task ->
            var count = 0
            var position = 0
            for (row in rows) if (row.batch == task.batch) {
                count++
                if (row.id == task.id) position = count
            }
            if (count > 1) "Item $position of $count" else null
        }
    val pending = running + queued
    return DownloadList(
        pending + history,
        pending + paused,
        completed,
        failed,
        running.isNotEmpty(),
        queued.isNotEmpty(),
        paused.isNotEmpty(),
        label,
    )
}
