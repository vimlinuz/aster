package dev.aster

import android.graphics.*
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import java.time.Duration
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Aster::class, qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest {
    @Test
    fun rendersPages() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val model = ViewModelProvider(activity)[AsterModel::class.java]
        model.set(reduceMotion, true)
        val root = activity.window.decorView
        val pages = mutableListOf<Bitmap>()
        val looper = Shadows.shadowOf(Looper.getMainLooper())
        fun capture() {
            looper.idleFor(Duration.ofMillis(500))
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            org.junit.Assert.assertFalse(pages.any { it.sameAs(bitmap) })
            pages.add(bitmap)
        }
        capture()
        model.set(theme, "Dark")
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
