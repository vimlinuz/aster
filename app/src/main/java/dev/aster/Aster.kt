package dev.aster

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import java.io.File
import kotlinx.coroutines.*

val Context.preferences by preferencesDataStore("aster")
val musicFolder = stringPreferencesKey("music")
val videoFolder = stringPreferencesKey("video")
val defaultVideo = booleanPreferencesKey("videoDefault")
val wifiOnly = booleanPreferencesKey("wifi")
val alerts = booleanPreferencesKey("alerts")
val theme = stringPreferencesKey("theme")
val black = booleanPreferencesKey("black")
val rateLimit = intPreferencesKey("rate")

class Aster : Application() {
    val queue by lazy {
        Room.databaseBuilder(this, AsterDatabase::class.java, "aster.db")
            .addMigrations(upgradeQueue, indexQueue, playlistQueue)
            .build()
            .queue()
    }
    // Keep transient progress out of Room so it does not invalidate paging.
    val liveTransfers = kotlinx.coroutines.flow.MutableStateFlow<Map<Long, Task>>(emptyMap())
    val engine by lazy { YtDlpEngine(this) }
    val storage by lazy { Storage(contentResolver) }

    fun directory(id: Long) = File(noBackupFilesDir, "aster/$id")

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val recovered by lazy { scope.async { queue.recover() } }

    override fun onCreate() {
        super.onCreate()
        recovered.start()
    }
}

val dynamicColors = booleanPreferencesKey("dynamicColors")
val embedTags = booleanPreferencesKey("embed")
val playlistFolders = booleanPreferencesKey("playlistFolders")
val reduceMotion = booleanPreferencesKey("reduceMotion")
val askLocation = booleanPreferencesKey("askLocation")
