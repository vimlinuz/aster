package dev.aster

import android.graphics.*
import android.os.Looper
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModelProvider
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Aster::class, qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest {
    @Test
    fun switchesTabsAndRendersPages() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val model = ViewModelProvider(activity)[AsterModel::class.java]
        val root = activity.window.decorView
        val looper = Shadows.shadowOf(Looper.getMainLooper())
        fun settled(): Bitmap {
            looper.idleFor(Duration.ofMillis(600))
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            return bitmap
        }
        val home = settled()
        model.page.value = 3
        val settings = settled()
        org.junit.Assert.assertFalse(home.sameAs(settings))
        for (target in listOf(1, 2, 0, 3)) {
            model.page.value = target
            looper.idleFor(Duration.ofMillis(60))
        }
        org.junit.Assert.assertTrue(settings.sameAs(settled()))
        model.page.value = 0
        org.junit.Assert.assertTrue(home.sameAs(settled()))
        // Repeat with reduced motion in the same activity so both paths use the same window.
        val pages = mutableListOf<Bitmap>()
        fun applyTheme(name: String) {
            runBlocking {
                model.app.preferences.edit {
                    it[reduceMotion] = true
                    it[theme] = name
                }
            }
            // DataStore runs on IO, independent of Robolectric's virtual clock.
            val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
            while (model.prefs.value[theme] != name) {
                check(System.nanoTime() < deadline) { "Theme was not applied: $name" }
                looper.idle()
                Thread.yield()
            }
        }
        fun capture() {
            val bitmap = settled()
            org.junit.Assert.assertFalse(pages.any { it.sameAs(bitmap) })
            pages.add(bitmap)
        }
        applyTheme("Light")
        capture()
        applyTheme("Dark")
        capture()
        val url = "https://example.org/clip"
        model.url.value = url
        model.status.value = "Reading media…"
        capture()
        model.status.value = ""
        model.preview.value =
            Preview(
                "Deep Space Telemetry — Voyager 1 Interstellar Signal Analysis",
                "Astrophysics Archive",
                868,
                null,
                List(18) { Entry("Signal $it", url, "key$it") },
                true,
            )
        for (page in 0..3) {
            model.page.value = page
            capture()
        }
        model.page.value = 0
        looper.idleFor(Duration.ofMillis(500))
        fun tap(x: Float, y: Float) {
            val t = android.os.SystemClock.uptimeMillis()
            for (a in 0..1) {
                val event = android.view.MotionEvent.obtain(t, t + a * 30L, a, x, y, 0)
                root.dispatchTouchEvent(event)
                event.recycle()
            }
            looper.idleFor(Duration.ofMillis(600))
        }
        // Fixed 360 x 800 mdpi viewport. Select items, then Download selected.
        tap(180f, 640f)
        capture()
        val windows = android.view.inspector.WindowInspector.getGlobalWindowViews().size
        tap(260f, 755f)
        org.junit.Assert.assertEquals(
            windows + 1,
            android.view.inspector.WindowInspector.getGlobalWindowViews().size,
        )
        controller.pause().stop().destroy()
    }
}
