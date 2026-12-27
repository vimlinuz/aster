package dev.aster

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.datastore.preferences.core.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class AsterModel(application: Application) : AndroidViewModel(application) {
    val app = application as Aster
    private val queue = app.queue
    val activeTask = queue.observeActive().distinctUntilChanged()
    val queueStatus = queue.observeStatus().distinctUntilChanged()

    fun downloads(filter: DownloadFilter) = Pager(downloadWindow) { queue.pages(filter) }.flow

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

    fun input(text: String, typing: Boolean = false) {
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
            if (typing) delay(500)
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

// Allow pages to drop behind the viewport. Placeholders retain the scroll range.
val downloadWindow =
    PagingConfig(
        pageSize = 24,
        initialLoadSize = 48,
        prefetchDistance = 10,
        maxSize = 96,
        jumpThreshold = 96,
        enablePlaceholders = true,
    )

// TextField sends both keyboard edits and clipboard replacements through onValueChange.
internal fun isTypingEdit(previous: String, next: String): Boolean {
    val prefix = previous.commonPrefixWith(next).length
    val suffix = previous.commonSuffixWith(next).length
    return next.length - prefix - suffix <= 1
}
