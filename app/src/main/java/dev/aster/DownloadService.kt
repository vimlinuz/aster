package dev.aster

import android.app.*
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class DownloadService : Service() {
    private val app
        get() = application as Aster

    private val queue
        get() = app.queue

    private val manager
        get() = getSystemService(NotificationManager::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var runner: Job? = null
    private var discovery: Job? = null
    private var discovering: Long? = null
    // Owned by the main dispatcher. Two transfers and one prepared or processing item.
    private val workers = linkedSetOf<Long>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val publisher = Mutex()
    private var publishing: Long? = null

    private var latest = 0
    private var pendingCommands = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(
            NotificationChannel("queue", "Downloads", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(1, notification(null))
    }

    private fun notification(task: Task?): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val builder =
            Notification.Builder(this, "queue")
                .setSmallIcon(R.drawable.aster_mark)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setContentTitle(task?.title ?: "Aster")
        if (task != null) {
            builder.setContentText(task.statusText)
            if (task.stage.active) builder.setProgress(100, task.percent, task.percent < 0)
            if (task.stage != Stage.Publishing && task.stage != Stage.Completed) {
                val action = if (task.stage == Stage.Failed) "Retry" else "Cancel"
                val intent =
                    Intent(this, DownloadService::class.java)
                        .setAction(action)
                        .putExtra("id", task.id)
                val pending =
                    PendingIntent.getForegroundService(this, task.id.toInt(), intent, flags)
                builder.addAction(Notification.Action.Builder(null, action, pending).build())
            }
        }
        return builder.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latest = startId
        pendingCommands++
        scope.launch {
            app.recovered.await()
            val id = intent?.getLongExtra("id", -1) ?: -1
            when (intent?.action) {
                "Cancel" -> queue.transition(id, Stage.Cancelled)
                "Retry" ->
                    queue
                        .get(id)
                        ?.takeIf { it.stage == Stage.Failed }
                        ?.let {
                            queue.update(it.copy(stage = Stage.Queued, detail = "", percent = -1))
                            manager.cancel(id.toInt() + 1)
                        }
            }
            pendingCommands--
            wake.trySend(Unit)
            if (runner?.isActive != true) runner = scope.launch { drain() }
        }
        return START_NOT_STICKY
    }

    private fun policy(capped: Boolean): TransferPolicy {
        val cm = getSystemService(ConnectivityManager::class.java)
        val network = cm.getNetworkCapabilities(cm.activeNetwork)
        val heat = getSystemService(android.os.PowerManager::class.java).currentThermalStatus
        return transferPolicy(network?.linkDownstreamBandwidthKbps ?: 0, heat, capped)
    }

    private suspend fun drain() {
        while (true) {
            val started = latest
            if (discovery?.isActive != true) {
                val parent = queue.nextPlaylist()
                if (parent != null)
                    discovery = scope.launch {
                        try {
                            discover(parent)
                        } finally {
                            discovery = null
                            wake.trySend(Unit)
                        }
                    }
            }
            val budget = policy((app.preferences.data.first()[rateLimit] ?: 0) > 0)
            if (workers.size - (if (publishing != null) 1 else 0) < budget.workers) {
                val task = queue.nextAvailable(workers.toList())
                if (task != null) {
                    workers.add(task.id)
                    scope.launch {
                        try {
                            runTask(task)
                        } finally {
                            val wasFirst = workers.firstOrNull() == task.id
                            workers.remove(task.id)
                            app.liveTransfers.value = app.liveTransfers.value - task.id
                            if (wasFirst) {
                                val next =
                                    workers.firstOrNull()?.let { app.liveTransfers.value[it] }
                                if (next != null || discovery?.isActive == true)
                                    manager.notify(1, notification(next))
                            }
                            wake.trySend(Unit)
                        }
                    }
                    continue
                }
            }
            if (workers.isNotEmpty() || discovery?.isActive == true) {
                wake.receive()
                continue
            }
            // A worker can finish or discovery can append while a Room read is suspended.
            if (wake.tryReceive().isSuccess || started != latest) continue
            if (pendingCommands == 0) stopSelfResult(started)
            return
        }
    }

    private suspend fun runTask(task: Task) {
        var attempts = 0
        while (true) {
            try {
                process(task)
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val offline = !connected(app.preferences.data.first()[wifiOnly] == true)
                val stage = queue.get(task.id)?.stage
                if (
                    stage !in listOf(Stage.Extracting, Stage.Downloading, Stage.Waiting) ||
                        (!offline && (!transientNetworkFailure(e.message) || attempts >= 3))
                ) {
                    queue.transition(task.id, Stage.Failed, downloadFailure(e.message))
                    break
                }
                if (!waitForRetry(task.id, offline, attempts)) break
                if (!offline) attempts++
            }
        }
        val result = queue.get(task.id) ?: return
        if (result.stage in listOf(Stage.Completed, Stage.Cancelled, Stage.Skipped)) {
            withContext(Dispatchers.IO) { app.directory(task.id).deleteRecursively() }
        }
        if (
            result.stage in listOf(Stage.Failed, Stage.Completed) &&
                app.preferences.data.first()[alerts] != false
        )
            manager.notify(task.id.toInt() + 1, notification(result))
    }

    private suspend fun waitForRetry(id: Long, offline: Boolean, attempt: Int): Boolean {
        val seconds = if (offline) 1 else 2 shl attempt
        app.liveTransfers.value = app.liveTransfers.value - id
        val text =
            if (offline) "Waiting for network or Wi-Fi"
            else "Connection lost · retrying in ${seconds}s"
        if (queue.transition(id, Stage.Waiting, text) == 0) return false
        repeat(seconds) {
            delay(1000)
            if (queue.get(id)?.stage != Stage.Waiting) return false
        }
        return true
    }

    private var discoveryRetries = 0
    private var retryParent: Long? = null

    private suspend fun discover(parent: Task) = supervisorScope {
        val id = parent.id
        if (queue.mark(id, Stage.Queued, Stage.Discovering) == 0) return@supervisorScope
        discovering = id
        try {
            while (!connected(app.preferences.data.first()[wifiOnly] == true)) {
                if (
                    queue.mark(
                        id,
                        Stage.Discovering,
                        Stage.Discovering,
                        "Waiting for network or Wi-Fi",
                    ) == 0
                )
                    return@supervisorScope
                delay(2000)
            }
            if (queue.mark(id, Stage.Discovering, Stage.Discovering) == 0) return@supervisorScope
            if (workers.isEmpty())
                manager.notify(
                    1,
                    notification(null).also {
                        it.extras.putString(Notification.EXTRA_TITLE, parent.title)
                        it.extras.putString(Notification.EXTRA_TEXT, "Discovering videos…")
                    },
                )
            var offset = requireNotNull(parent.cursor)
            val worker =
                async(Dispatchers.IO) {
                    app.engine.discover(parent) { entries ->
                        // Apply backpressure on the stdout reader, not the service main thread.
                        val accepted = runBlocking { queue.append(parent, offset, entries) }
                        if (accepted) {
                            offset += entries.size
                            wake.trySend(Unit)
                        }
                        accepted
                    }
                }
            var interrupted = false
            while (!worker.isCompleted) {
                if (
                    queue.get(id)?.stage != Stage.Discovering ||
                        !connected(app.preferences.data.first()[wifiOnly] == true)
                ) {
                    interrupted = true
                    withContext(Dispatchers.IO) { app.engine.stop(id) }
                }
                delay(300)
            }
            if (interrupted) queue.mark(id, Stage.Discovering, Stage.Queued)
            else {
                worker.await()
                queue.mark(id, Stage.Discovering, Stage.Listed)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (retryParent != id) {
                retryParent = id
                discoveryRetries = 0
            }
            val offline = !connected(app.preferences.data.first()[wifiOnly] == true)
            if (offline || (transientNetworkFailure(e.message) && discoveryRetries < 3)) {
                if (!offline) delay(2000L shl discoveryRetries++)
                queue.mark(id, Stage.Discovering, Stage.Queued)
            } else {
                discoveryRetries = 0
                queue.mark(id, Stage.Discovering, Stage.Failed, "Could not finish loading playlist")
            }
        } finally {
            discovering = null
        }
    }

    private fun connected(wifi: Boolean): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            (!wifi || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }

    private suspend fun process(task: Task) {
        val target = app.storage.Direct(task, app.directory(task.id))
        try {
            transfer(task, target)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { target.discard() }
        }
    }

    private suspend fun transfer(task: Task, target: Storage.Direct) = supervisorScope {
        val id = task.id
        if (!task.repeat && queue.archived(task.key, task.mode, task.destination)) {
            queue.transition(id, Stage.Skipped, "Already downloaded")
            return@supervisorScope
        }
        if (!validUrl(task.url)) {
            queue.transition(id, Stage.Failed, "Unavailable playlist entry")
            return@supervisorScope
        }
        var settings = app.preferences.data.first()
        while (!connected(settings[wifiOnly] == true)) {
            if (queue.transition(id, Stage.Waiting, "Waiting for network or Wi-Fi") == 0)
                return@supervisorScope
            if (workers.firstOrNull() == id) manager.notify(1, notification(queue.get(id)))
            delay(2000)
            settings = app.preferences.data.first()
        }
        if (queue.transition(id, Stage.Extracting) == 0) return@supervisorScope
        val progress = AtomicReference(Progress(Stage.Extracting))
        val budget = policy((settings[rateLimit] ?: 0) > 0)
        val work =
            async(Dispatchers.IO) {
                app.engine.download(
                    task,
                    app.directory(id),
                    settings[rateLimit] ?: 0,
                    budget.fragments,
                    target,
                    progress::set,
                )
            }
        var interrupted = false
        var previous: Progress? = null
        while (!work.isCompleted) {
            val p = progress.get()
            val running =
                if (previous?.stage == p.stage) queue.get(id)?.stage?.active == true
                else queue.transition(id, p.stage, p.detail, p.percent) == 1
            if (
                !running ||
                    (p.stage != Stage.Processing &&
                        !connected(app.preferences.data.first()[wifiOnly] == true))
            ) {
                interrupted = true
                withContext(Dispatchers.IO) { app.engine.stop(id) }
            } else if (previous != p) {
                val live = task.copy(stage = p.stage, percent = p.percent, detail = p.detail)
                app.liveTransfers.value = app.liveTransfers.value + (id to live)
                if (workers.firstOrNull() == id) manager.notify(1, notification(live))
                previous = p
            }
            withTimeoutOrNull(500) { work.join() }
        }
        if (interrupted) {
            queue.transition(id, Stage.Queued)
            return@supervisorScope
        }
        val file = work.await()
        app.liveTransfers.value = app.liveTransfers.value - id
        publisher.withLock {
            if (queue.transition(id, Stage.Publishing) == 0) return@supervisorScope
            publishing = id
            wake.trySend(Unit)
            if (workers.firstOrNull() == id)
                manager.notify(1, notification(task.copy(stage = Stage.Publishing)))
            try {
                val output =
                    if (task.extension == "original") task.copy(format = file.extension) else task
                val uri = withContext(Dispatchers.IO) { target.publish(output, file) }
                queue.complete(output, uri)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                queue.update(
                    task.copy(
                        stage = Stage.Failed,
                        detail = "Cannot save. Check folder access and free space.",
                    )
                )
            } finally {
                publishing = null
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        workers.forEach { id ->
            app.scope.launch { app.queue.transition(id, Stage.Paused, "Android time limit") }
        }
        stopSelf()
    }

    override fun onDestroy() {
        discovering?.let { id ->
            app.scope.launch {
                queue.mark(id, Stage.Discovering, Stage.Paused)
                app.engine.stop(id)
            }
        }
        workers.forEach { id -> app.scope.launch { app.engine.stop(id) } }
        scope.cancel()
        app.scope.launch { app.engine.releaseWorkers() }
        super.onDestroy()
    }
}
