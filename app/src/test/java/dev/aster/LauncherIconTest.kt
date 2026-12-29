package dev.aster

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.util.TypedValue
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LauncherIconTest {
    @Test
    fun switchesOnlyTheLauncherEntry() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.packageManager
        val launch =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(app.packageName)
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(app.packageName)
        fun checkIcon(icon: LauncherIcon) {
            assertEquals(icon, LauncherIcon.current(app))
            val matches = manager.queryIntentActivities(launch, 0)
            assertEquals(
                listOf(icon.component(app).className),
                matches.map { it.activityInfo.name },
            )
            assertEquals(
                MainActivity::class.java.name,
                matches.single().activityInfo.targetActivity,
            )
            assertEquals(
                MainActivity::class.java.name,
                manager.queryIntentActivities(share, 0).single().activityInfo.name,
            )
        }
        checkIcon(LauncherIcon.System)
        for (icon in listOf(LauncherIcon.Dark, LauncherIcon.Light, LauncherIcon.System)) {
            icon.applyTo(app)
            checkIcon(icon)
        }
    }

    @Test
    fun onlySystemFollowsNightMode() {
        val app = RuntimeEnvironment.getApplication()
        fun context(mode: Int): Context =
            app.createConfigurationContext(Configuration().apply { uiMode = mode })
        val day = context(Configuration.UI_MODE_NIGHT_NO)
        val night = context(Configuration.UI_MODE_NIGHT_YES)
        fun path(context: Context, icon: LauncherIcon) =
            TypedValue()
                .also {
                    context.resources.getValue(icon.drawable, it, true)
                }
                .string
                .toString()
        val light = path(day, LauncherIcon.Light)
        val dark = path(night, LauncherIcon.Dark)
        assertNotEquals(light, dark)
        assertEquals(light, path(day, LauncherIcon.System))
        assertEquals(dark, path(night, LauncherIcon.System))
        assertEquals(light, path(night, LauncherIcon.Light))
        assertEquals(dark, path(day, LauncherIcon.Dark))
    }
}
