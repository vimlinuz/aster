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
    internal val launcherIcon = MutableStateFlow<LauncherIcon?>(null)

    internal fun loadIcon() {
        viewModelScope.launch(Dispatchers.IO) { launcherIcon.value = LauncherIcon.current(app) }
    }

    internal fun changeIcon(icon: LauncherIcon) {
        if (launcherIcon.value == icon) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { icon.applyTo(app) }
                launcherIcon.value = icon
            } catch (e: RuntimeException) {
                if (e is CancellationException) throw e
                loadIcon()
                message("Could not change the app icon.")
            }
        }
    }

    internal val localFiles = MutableStateFlow<List<LocalMedia>>(emptyList())
    internal val readingFiles = MutableStateFlow(false)
    internal val requestedConversionMode = MutableStateFlow<Mode?>(null)

    internal fun addLocalFiles(uris: List<Uri>) {
        viewModelScope.launch {
            if (readingFiles.value) return@launch
            readingFiles.value = true
            try {
                val known = localFiles.value.mapTo(hashSetOf()) { it.uri }
                val batch = ArrayList<LocalMedia>(16)
                for (uri in uris) {
                    if (uri.scheme != "content" || !known.add(uri)) continue
                    val item =
                        withContext(Dispatchers.IO) {
                            val name =
                                runCatching {
                                        app.contentResolver
                                            .query(
                                                uri,
                                                arrayOf(
                                                    android.provider.OpenableColumns.DISPLAY_NAME
                                                ),
                                                null,
                                                null,
                                                null,
                                            )
                                            ?.use {
                                                if (it.moveToFirst()) it.getString(0) else null
                                            }
                                    }
                                    .getOrNull() ?: "Media"
                            val length =
                                runCatching {
                                        android.media.MediaMetadataRetriever().use {
                                            it.setDataSource(app, uri)
                                            it.extractMetadata(
                                                    android.media.MediaMetadataRetriever
                                                        .METADATA_KEY_DURATION
                                                )
                                                ?.toLongOrNull()
                                        }
                                    }
                                    .getOrNull() ?: 0L
                            LocalMedia(uri, name, length)
                        }
                    batch.add(item)
                    if (batch.size == 16 || localFiles.value.isEmpty()) {
                        localFiles.update { it + batch }
                        batch.clear()
                    }
                }
                if (batch.isNotEmpty()) localFiles.update { it + batch }
            } finally {
                readingFiles.value = false
            }
        }
    }

    private val queue = app.queue
    val activeTask = queue.observeActive().distinctUntilChanged()
    val queueStatus = queue.observeStatus().distinctUntilChanged()

    fun downloads(filter: DownloadFilter) = Pager(downloadWindow) { queue.pages(filter) }.flow

    val prefs =
        app.preferences.data.stateIn(viewModelScope, SharingStarted.Eagerly, emptyPreferences())
    val url = MutableStateFlow("")
    val page = MutableStateFlow(0)
    val preview = MutableStateFlow<Preview?>(null)
    internal val selection = MutableStateFlow(PlaylistSelection())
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
        discardPicker()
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
            val inspection = CompletableDeferred<Preview?>()
            launch(Dispatchers.IO) {
                try {
                    app.engine.prepare(link, inspection) {
                        app.connected(app.preferences.data.first()[wifiOnly] == true)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Speculation is optional. Preview and normal download still work
                    // independently.
                }
            }
            try {
                val result = withContext(Dispatchers.IO) { app.engine.inspect(link) }
                inspection.complete(result)
                preview.value = result
                status.value = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                inspection.complete(null)
                status.value = e.previewMessage()
            }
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
            if (queue.next() != null || queue.nextPlaylist() != null) start()
        }
    }

    fun playlistStats(parent: Long?) =
        queue
            .stats(parent)
            .map { rows -> rows.associateBy { it.batch } }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    fun children(id: Long, section: PlaylistSection) =
        Pager(downloadWindow) { queue.children(id, section.stages) }.flow

    fun restartChildren(id: Long, section: PlaylistSection) {
        require(section == PlaylistSection.Failed || section == PlaylistSection.Paused)
        viewModelScope.launch {
            queue.restartChildren(id, section.stages.single())
            start()
        }
    }

    fun controlPlaylist(parent: Task, action: Stage) {
        viewModelScope.launch {
            when (action) {
                Stage.Paused -> queue.pauseBatch(parent.batch)
                Stage.Cancelled -> queue.cancelBatch(parent.batch)
                Stage.Queued,
                Stage.Failed -> {
                    queue.restartBatch(
                        parent.batch,
                        if (action == Stage.Failed) Stage.Failed else Stage.Paused,
                    )
                    start()
                }
                else -> error("Unsupported playlist action")
            }
        }
    }

    internal fun pickerPages(session: String, query: String) = flow {
        // The first insert can race Room's initial empty query and observer registration.
        // Start paging after the first commit, then let Room handle subsequent batches.
        val ready = selection.first { it.session != session || it.loaded > 0 || it.complete }
        if (ready.session != session) return@flow
        val cache = app.picker.await()
        emitAll(
            Pager(downloadWindow) {
                    if (query.isEmpty()) cache.pages(session)
                    else cache.search(session, query.lowercase())
                }
                .flow
        )
    }

    internal fun toggleVideo(session: String, position: Int) {
        selection.update {
            if (it.session == session && position < it.loaded)
                it.change(PickAction.Invert, intArrayOf(position))
            else it
        }
    }

    internal suspend fun chooseVideos(action: PickAction, query: String) {
        val snapshot = selection.updateAndGet { it.copy(edited = true) }
        withContext(Dispatchers.Default) {
            val matches =
                app.picker.await().matches(snapshot.session, query.lowercase(), snapshot.loaded)
            selection.update {
                if (it.session == snapshot.session) it.change(action, matches) else it
            }
        }
    }

    internal fun freezeSelection() {
        selection.update { it.copy(edited = true) }
    }

    private fun discardPicker() {
        val old = selection.value
        selection.value = PlaylistSelection()
        if (old.loaded > 0) app.scope.launch { app.picker.await().discard(old.session) }
    }

    override fun onCleared() {
        discardPicker()
    }

    suspend fun selectVideos(link: String, source: Preview): Boolean = coroutineScope {
        val tag = "select-${UUID.randomUUID()}"
        val session = selection.value.session
        var offset = selection.value.loaded
        val work =
            async(Dispatchers.IO) {
                runCatching {
                        val cache = app.picker.await()
                        fun append(batch: List<Entry>): Boolean {
                            if (
                                !isActive || selection.value.session != session || url.value != link
                            )
                                return false
                            val rows = batch.mapIndexed { index, entry ->
                                PickerRow(session, offset + index, entry)
                            }
                            runBlocking { cache.insert(rows) }
                            selection.update {
                                if (it.session == session && it.loaded == offset) it.append(rows)
                                else it
                            }
                            offset += rows.size
                            if (selection.value.session != session) {
                                runBlocking { cache.discard(session) }
                                return false
                            }
                            return selection.value.loaded == offset
                        }
                        if (source.summary)
                            app.engine.streamEntries(
                                link,
                                offset,
                                tag,
                                batchSize = downloadWindow.initialLoadSize,
                                emit = ::append,
                            )
                        else
                            for (batch in source.entries.asSequence().drop(offset).chunked(96)) {
                                if (!append(batch)) break
                            }
                    }
                    .isSuccess
            }
        try {
            if (!work.await() || url.value != link || selection.value.session != session)
                return@coroutineScope false
            selection.update { it.copy(complete = true) }
            true
        } finally {
            if (!work.isCompleted)
                withContext(NonCancellable + Dispatchers.IO) {
                    com.yausername.youtubedl_android.YoutubeDL.destroyProcessById(tag)
                }
        }
    }

    internal fun enqueue(
        media: Preview,
        selected: PlaylistSelection?,
        options: DownloadConfig,
        skip: Boolean,
    ) {
        val mode = options.mode
        val dest = options.folder
        val group =
            media.title
                .takeIf { media.playlist && prefs.value[playlistFolders] == true && dest.isEmpty() }
                ?.let { safeName(it).trim('.').ifBlank { "Playlist" } }
        val template =
            Task(
                url = url.value,
                title = media.title,
                key = "",
                mode = mode,
                destination = dest,
                batch = UUID.randomUUID().toString(),
                originalAudio = options.format == "original",
                artwork = media.thumbnail,
                format = options.format,
                quality = options.quality,
                metadata = options.metadata,
                subfolder = group,
                repeat = !skip,
            )
        viewModelScope.launch {
            if (media.playlist) {
                if (selected != null) {
                    if (selected.count == 0) return@launch
                    try {
                        val cache = app.picker.await()
                        cache.enqueueSelection(queue, template, selected)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        message("Could not queue the selection. Reload the playlist and try again.")
                        return@launch
                    }
                } else {
                    val entries =
                        withContext(Dispatchers.Default) {
                            media.entries.filter { validUrl(it.url) }
                        }
                    if (entries.isEmpty() && !media.summary) return@launch
                    queue.addPlaylist(
                        template.copy(
                            cursor = entries.size,
                            stage = if (media.summary) Stage.Queued else Stage.Listed,
                        ),
                        entries,
                    )
                }
            } else {
                val entry = media.entries.single()
                queue.insert(
                    listOf(
                        template.copy(
                            url = entry.url,
                            key = entry.key,
                            title = options.filename.ifBlank { entry.title },
                        )
                    )
                )
            }
            page.value = 1
            if (!options.queued) start()
        }
    }

    fun change(task: Task, stage: Stage) {
        viewModelScope.launch {
            if (stage == Stage.Queued) {
                val row = queue.get(task.id) ?: return@launch
                if (row.stage == Stage.Skipped && row.parentId != null) {
                    queue.update(row.copy(stage = stage, repeat = true, percent = -1, detail = ""))
                } else if (row.stage == Stage.Completed || row.stage == Stage.Skipped) {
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
                                parentId = null,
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

    fun copyLink(url: String) {
        app.getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Source", url))
        if (android.os.Build.VERSION.SDK_INT < 33) message("Link copied")
    }

    fun removePlaylist(id: Long) {
        viewModelScope.launch {
            val discarded = queue.removePlaylist(id)
            if (discarded == null) {
                message("Cancel remaining downloads or wait for saving to finish.")
                return@launch
            }
            app.scope.launch {
                for (entry in discarded) app.directory(entry).deleteRecursively()
            }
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
                    if (row.parentId != null) queue.clearEmptyGroups(row.parentId)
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
