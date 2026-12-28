package dev.aster

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject

internal data class LocalMedia(val uri: Uri, val name: String, val durationMs: Long = 0)

internal data class Batch(val files: List<LocalMedia>, val options: Conversion, val folder: String)

internal data class ConversionStatus(
    val text: String,
    val percent: Int = -1,
    val running: Boolean = true,
)

internal data class Converted(val name: String, val uri: Uri, val mime: String)

private val recentKey = stringPreferencesKey("recentConversions")

internal class Conversions(private val app: Aster) {
    val status = MutableStateFlow<ConversionStatus?>(null)
    val recent =
        app.preferences.data.map { prefs ->
            val rows = JSONArray(prefs[recentKey] ?: "[]")
            List(rows.length()) { i ->
                val row = rows.getJSONObject(i)
                Converted(
                    row.getString("name"),
                    Uri.parse(row.getString("uri")),
                    row.getString("mime"),
                )
            }
        }
    var batch: Batch? = null
        private set

    @Volatile private var cancelled = false
    @Volatile private var process: Process? = null
    private val hardwareAvc by lazy {
        // This wrapper bundles a Media NDK stub. Mixing it with system libraries can
        // abort the encoder. Only use MediaCodec when FFmpeg resolves Android’s own NDK.
        val libraries = File(app.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib")
        if (File(libraries, "libmediandk.so").exists()) return@lazy false
        runCatching {
                android.media
                    .MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
                    .codecInfos
                    .any {
                        it.isEncoder && it.isHardwareAccelerated && "video/avc" in it.supportedTypes
                    }
            }
            .getOrDefault(false)
    }

    fun forget(uri: Uri) {
        app.scope.launch {
            app.preferences.edit { prefs ->
                val rows = JSONArray(prefs[recentKey] ?: "[]")
                for (i in rows.length() - 1 downTo 0) {
                    if (rows.getJSONObject(i).getString("uri") == uri.toString()) rows.remove(i)
                }
                prefs[recentKey] = rows.toString()
            }
        }
    }

    fun start(request: Batch) {
        if (batch != null || request.files.isEmpty()) return
        cancelled = false
        batch = request
        status.value = ConversionStatus("Preparing…")
        try {
            app.startForegroundService(Intent(app, ConversionService::class.java))
        } catch (e: Exception) {
            finish("Could not start conversion")
        }
    }

    fun cancel() {
        cancelled = true
        process?.destroyForcibly()
    }

    fun finish(text: String) {
        batch = null
        status.value = ConversionStatus(text, running = false)
    }

    private fun checkRunning() {
        if (cancelled) throw CancellationException()
    }

    private fun execute(binary: String, args: List<String>, line: (String) -> Unit) {
        checkRunning()
        val child = app.engine.tool(binary, args).start()
        process = child
        try {
            checkRunning()
            child.inputStream.bufferedReader().useLines { lines ->
                lines.forEach {
                    checkRunning()
                    line(it)
                }
            }
            val code = child.waitFor()
            checkRunning()
            check(code == 0) {
                if (binary == "ffprobe") "Unsupported or unreadable media"
                else "Conversion failed. Try another format or check free space."
            }
        } finally {
            if (child.isAlive) child.destroyForcibly()
            process = null
        }
    }

    private fun probe(file: File): MediaStreams {
        val json = StringBuilder()
        execute(
            "ffprobe",
            listOf(
                "-v",
                "error",
                "-show_entries",
                "stream=index,codec_type,codec_name:stream_disposition=attached_pic:format=duration",
                "-of",
                "json",
            ) + localInput + file.path,
        ) {
            json.appendLine(it)
        }
        val data = JSONObject(json.toString())
        val rows = data.getJSONArray("streams")
        var video = ""
        var audio = ""
        var cover = -1
        for (i in 0 until rows.length()) {
            val stream = rows.getJSONObject(i)
            val codec = stream.optString("codec_name")
            when (stream.optString("codec_type")) {
                "video" ->
                    if (stream.optJSONObject("disposition")?.optInt("attached_pic") == 1) {
                        if (cover < 0) cover = stream.getInt("index")
                    } else if (video.isEmpty()) video = codec
                "audio" -> if (audio.isEmpty()) audio = codec
            }
        }
        return MediaStreams(
            video,
            audio,
            cover,
            data.optJSONObject("format")?.optDouble("duration", 0.0) ?: 0.0,
        )
    }

    suspend fun run(request: Batch, report: (ConversionStatus) -> Unit): String {
        val dir = File(app.cacheDir, "convert")
        var done = 0
        val failures = mutableListOf<String>()
        try {
            request.files.forEachIndexed { index, item ->
                checkRunning()
                fun update(stage: String, pct: Int = -1) {
                    report(
                        ConversionStatus(
                            "$stage · ${index+1}/${request.files.size} · ${item.name}",
                            pct,
                        )
                    )
                }
                try {
                    dir.deleteRecursively()
                    dir.mkdirs()
                    update("Reading")
                    val input = File(dir, "input")
                    requireNotNull(app.contentResolver.openInputStream(item.uri)).use { stream ->
                        input.outputStream().use { out ->
                            val bytes = ByteArray(128 * 1024)
                            while (true) {
                                checkRunning()
                                val n = stream.read(bytes)
                                if (n < 0) break
                                out.write(bytes, 0, n)
                            }
                        }
                    }
                    val info = probe(input)
                    val options = request.options
                    val file = File(dir, "output.${options.format}")
                    val inputArgs =
                        listOf(
                            "-nostdin",
                            "-v",
                            "error",
                            "-nostats",
                            "-progress",
                            "pipe:1",
                            "-threads",
                            "2",
                        ) + localInput + listOf("-i", input.path)
                    val software = options.arguments(info)
                    val preferred =
                        if ("libx264" in software && hardwareAvc)
                            options.arguments(info, hardware = true)
                        else software
                    update("Converting")
                    fun encode(args: List<String>) {
                        execute("ffmpeg", inputArgs + args + file.path) { line ->
                            if (info.seconds > 0 && line.startsWith("out_time_us=")) {
                                line.substringAfter('=').toLongOrNull()?.let {
                                    update(
                                        "Converting",
                                        (it / 10000 / info.seconds).toInt().coerceIn(0, 99),
                                    )
                                }
                            }
                        }
                        check(file.length() > 0) { "Empty output" }
                    }
                    try {
                        encode(preferred)
                    } catch (e: IllegalStateException) {
                        checkRunning()
                        if (preferred == software) throw e
                        file.delete()
                        update("Retrying with software encoder")
                        encode(software)
                    }
                    input.delete()
                    checkRunning()
                    update("Saving")
                    val task =
                        Task(
                            url = "",
                            key = "",
                            title =
                                safeName(item.name.substringBeforeLast('.')).take(48) +
                                    " - converted",
                            mode = options.mode,
                            destination = request.folder,
                            batch = "",
                            format = options.format,
                        )
                    val uri = app.storage.publish(task, file, ::checkRunning)
                    done++
                    val entry =
                        JSONObject()
                            .put("name", task.title + "." + task.extension)
                            .put("uri", uri)
                            .put("mime", task.mime)
                    app.preferences.edit { prefs ->
                        val previous = JSONArray(prefs[recentKey] ?: "[]")
                        val next = JSONArray().put(entry)
                        repeat(minOf(19, previous.length())) { next.put(previous.get(it)) }
                        prefs[recentKey] = next.toString()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    checkRunning()
                    val reason =
                        if (e is IllegalStateException || e is IllegalArgumentException) e.message
                        else null
                    failures.add(item.name + " · " + (reason ?: "Check file access and free space"))
                }
            }
        } catch (e: CancellationException) {
            return "Cancelled · $done saved"
        } finally {
            dir.deleteRecursively()
        }
        return if (failures.isEmpty()) "$done converted"
        else "$done saved · ${failures.size} failed\n${failures.first()}"
    }
}

class ConversionService : Service() {
    private val conversions
        get() = (application as Aster).conversions

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(state: ConversionStatus): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = Intent(this, MainActivity::class.java).setAction("dev.aster.CONVERT")
        val cancel = Intent(this, ConversionService::class.java).setAction("cancel")
        return Notification.Builder(this, "conversion")
            .setSmallIcon(R.drawable.aster_mark)
            .setOnlyAlertOnce(true)
            .setContentTitle("Aster · Convert")
            .setContentText(state.text)
            .setContentIntent(PendingIntent.getActivity(this, 2, open, flags))
            .setProgress(100, state.percent.coerceAtLeast(0), state.percent < 0)
            .addAction(
                Notification.Action.Builder(
                        null,
                        "Cancel",
                        PendingIntent.getService(this, 2, cancel, flags),
                    )
                    .build()
            )
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "cancel") {
            if (job != null) conversions.cancel() else stopSelf()
            return START_NOT_STICKY
        }
        val request = conversions.batch
        if (request == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (job != null) return START_NOT_STICKY
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("conversion", "Conversions", NotificationManager.IMPORTANCE_LOW)
        )
        val type =
            if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        startForeground(-2, notification(ConversionStatus("Preparing…")), type)
        job = scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    conversions.run(request) { state ->
                        if (state != conversions.status.value) {
                            conversions.status.value = state
                            manager.notify(-2, notification(state))
                        }
                    }
                }
            job = null
            conversions.finish(result)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        if (job != null) {
            conversions.cancel()
            conversions.finish("Conversion interrupted")
        }
        scope.cancel()
        super.onDestroy()
    }
}
