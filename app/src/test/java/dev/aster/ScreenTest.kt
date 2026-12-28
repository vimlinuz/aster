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
        model.page.value = 4
        val settings = settled()
        org.junit.Assert.assertFalse(home.sameAs(settings))
        for (target in listOf(1, 2, 3, 0, 4)) {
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
        val full = requireNotNull(model.preview.value)
        val summary = full.copy(entries = emptyList(), duration = 0)
        model.preview.value = summary
        capture()
        // An idle queue must persist only the header and leave discovery to the service.
        val options = DownloadConfig(Mode.Video, "mp4", 720, "", "", true, true)
        model.enqueue(summary, emptySet(), options, true)
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (model.page.value != 1) {
            check(System.nanoTime() < deadline)
            looper.idle()
            Thread.yield()
        }
        val queue = model.app.queue
        runBlocking {
            val parent = requireNotNull(queue.nextPlaylist())
            check(parent.url == url && parent.cursor == 0 && queue.next() == null)
            queue.mark(parent.id, Stage.Queued, Stage.Discovering)
            check(queue.append(parent, 0, full.entries))
            queue.mark(parent.id, Stage.Discovering, Stage.Listed)
            check(queue.next()?.quality == 720)
        }
        model.preview.value = full
        for (page in 0..4) {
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
        model.page.value = 1
        // Wait for Room paging to deliver the group before opening its detail view.
        val ready = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        do {
            check(System.nanoTime() < ready)
            repeat(4) {
                looper.idleFor(Duration.ofMillis(250))
                Thread.yield()
            }
            settled()
            tap(115f, 245f)
            activity.onBackPressedDispatcher.onBackPressed()
            looper.idle()
            if (model.page.value == 1) break
            model.page.value = 1
        } while (true)
        model.page.value = 0
        settled()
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
