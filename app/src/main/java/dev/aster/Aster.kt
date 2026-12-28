package dev.aster

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
            .addMigrations(
                upgradeQueue,
                indexQueue,
                playlistQueue,
                metadataQueue,
                playlistStatsIndex,
            )
            .build()
            .queue()
    }
    // Keep transient progress out of Room so it does not invalidate paging.
    val liveTransfers = kotlinx.coroutines.flow.MutableStateFlow<Map<Long, Task>>(emptyMap())
    internal val picker by lazy { scope.async { PickerDatabase.open(this@Aster).picker() } }
    val engine by lazy { YtDlpEngine(this) }
    val storage by lazy { Storage(contentResolver) }

    fun connected(wifi: Boolean): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            (!wifi || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }

    fun directory(id: Long) = File(noBackupFilesDir, "aster/$id")

    internal val conversions by lazy { Conversions(this) }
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
