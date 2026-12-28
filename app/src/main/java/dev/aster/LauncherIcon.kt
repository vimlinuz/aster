package dev.aster

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

// Android persists component overrides, so there is no second preference to synchronize.
internal enum class LauncherIcon(val label: String, val drawable: Int, private val alias: String) {
    System("Follow system", R.drawable.aster, "LauncherSystem"),
    Light("Light", R.drawable.aster_light, "LauncherLight"),
    Dark("Dark", R.drawable.aster_dark, "LauncherDark");

    fun component(context: Context) = ComponentName(context, "dev.aster.$alias")

    fun applyTo(context: Context) {
        val manager = context.packageManager
        val flags = PackageManager.DONT_KILL_APP
        val changes =
            (listOf(this) + (entries - this)).map { icon ->
                icon.component(context) to
                    when {
                        this == System -> PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                        icon == this -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        else -> PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    }
            }
        if (Build.VERSION.SDK_INT >= 33) {
            manager.setComponentEnabledSettings(
                changes.map { (name, state) ->
                    PackageManager.ComponentEnabledSetting(name, state, flags)
                }
            )
        } else {
            // Before API 33 the switch cannot be atomic. Enable the destination first
            // so even an interruption cannot leave the app without a launcher entry.
            for ((name, state) in changes) manager.setComponentEnabledSetting(name, state, flags)
        }
    }

    companion object {
        fun current(context: Context): LauncherIcon =
            entries.firstOrNull {
                context.packageManager.getComponentEnabledSetting(it.component(context)) ==
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } ?: System
    }
}
