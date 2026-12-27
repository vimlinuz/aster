package dev.aster

import android.app.*
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class DownloadService : Service() {
    private val app
        get() = application as Aster

    private val queue
        get() = app.queue

    private val manager
        get() = getSystemService(NotificationManager::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var runner: Job? = null
    private var current: Long? = null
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
            builder.setContentText("${task.stage}  ${task.detail}")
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
            if (runner?.isActive != true) runner = scope.launch { drain() }
        }
        return START_NOT_STICKY
    }

    private suspend fun drain() {
        while (true) {
            val started = latest
            val task = queue.next()
            if (task == null) {
                // The last command will restart the runner after its Room write.
                if (pendingCommands > 0) return
                if (started != latest) continue
                stopSelfResult(started)
                return
            }
            current = task.id
            try {
                process(task)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message =
                    when {
                        e.message?.contains("No space", true) == true -> "Insufficient storage"
                        e.message?.contains("codec", true) == true ->
                            "Codec incompatible with output container"
                        e.message?.contains("ffmpeg", true) == true ->
                            "FFmpeg processing failed. Check codec compatibility."
                        else -> "Download failed. Check availability, connection and free space."
                    }
                queue.transition(task.id, Stage.Failed, message)
            } finally {
                app.liveTransfer.value = null
            }
            current = null
            val result = queue.get(task.id) ?: continue
            if (result.stage in listOf(Stage.Completed, Stage.Cancelled, Stage.Skipped)) {
                withContext(Dispatchers.IO) { app.directory(task.id).deleteRecursively() }
            }
            if (
                result.stage in listOf(Stage.Failed, Stage.Completed) &&
                    app.preferences.data.first()[alerts] != false
            )
                manager.notify(task.id.toInt() + 1, notification(result))
        }
    }

    private fun connected(wifi: Boolean): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            (!wifi || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }

    private suspend fun process(task: Task) = supervisorScope {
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
            manager.notify(1, notification(queue.get(id)))
            delay(2000)
            settings = app.preferences.data.first()
        }
        if (queue.transition(id, Stage.Extracting) == 0) return@supervisorScope
        val progress = AtomicReference(Progress(Stage.Extracting))
        val work =
            async(Dispatchers.IO) {
                app.engine.download(
                    task,
                    app.directory(id),
                    settings[rateLimit] ?: 0,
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
                app.liveTransfer.value = live
                manager.notify(1, notification(live))
                previous = p
            }
            delay(600)
        }
        if (interrupted) {
            queue.transition(id, Stage.Queued)
            return@supervisorScope
        }
        val file = work.await()
        if (queue.transition(id, Stage.Publishing) == 0) return@supervisorScope
        manager.notify(1, notification(task.copy(stage = Stage.Publishing)))
        try {
            val output =
                if (task.extension == "original") task.copy(format = file.extension) else task
            val uri = withContext(Dispatchers.IO) { app.storage.publish(output, file) }
            queue.complete(output, uri)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            queue.update(
                task.copy(
                    stage = Stage.Failed,
                    detail = "Cannot save. Check folder access and free space.",
                )
            )
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        current?.let {
            app.scope.launch { app.queue.transition(it, Stage.Paused, "Android time limit") }
        }
        stopSelf()
    }

    override fun onDestroy() {
        current?.let { app.scope.launch { app.engine.stop(it) } }
        scope.cancel()
        super.onDestroy()
    }
}
