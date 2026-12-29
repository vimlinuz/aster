package dev.aster

import android.graphics.*
import android.os.Looper
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.core.view.descendants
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
    private fun completedFileOptions(model: AsterModel, root: android.view.View) {
        val looper = Shadows.shadowOf(Looper.getMainLooper())
        runBlocking {
            model.app.queue.insert(
                listOf(
                    Task(
                        url = "https://example.org/audio",
                        title = "Evening rain",
                        key = "audio",
                        mode = Mode.Music,
                        destination = "",
                        batch = "solo",
                        stage = Stage.Completed,
                        uri = "content://media/external/audio/media/42",
                    )
                )
            )
        }
        model.page.value = 1
        val inspector = { android.view.inspector.WindowInspector.getGlobalWindowViews() }
        looper.idleFor(Duration.ofMillis(800))
        val before = inspector().size
        fun tap(view: android.view.View, x: Float, y: Float) {
            val t = android.os.SystemClock.uptimeMillis()
            for (a in 0..1) {
                val event = android.view.MotionEvent.obtain(t, t + 30L * a, a, x, y, 0)
                view.dispatchTouchEvent(event)
                event.recycle()
            }
            looper.idleFor(Duration.ofMillis(650))
        }
        // Wait for the completed item to arrive through Room paging.
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        do {
            check(System.nanoTime() < deadline)
            looper.idleFor(Duration.ofMillis(400))
            tap(root, 302f, 166f)
        } while (inspector().size == before)
        val sheet = inspector().last()
        // Delete file should replace the options sheet with a confirmation dialog.
        tap(sheet, 110f, 746f)
        org.junit.Assert.assertEquals(before + 1, inspector().size)
        org.junit.Assert.assertFalse(sheet in inspector())
        org.junit.Assert.assertNotNull(runBlocking { model.app.queue.get(1) })
        inspector()
            .last()
            .dispatchKeyEvent(
                android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_BACK,
                )
            )
        inspector()
            .last()
            .dispatchKeyEvent(
                android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_UP,
                    android.view.KeyEvent.KEYCODE_BACK,
                )
            )
        looper.idleFor(Duration.ofMillis(500))
        org.junit.Assert.assertEquals(before, inspector().size)
        tap(root, 302f, 166f)
        tap(inspector().last(), 112f, 622f)
        val clipboard = model.app.getSystemService(android.content.ClipboardManager::class.java)
        org.junit.Assert.assertEquals(
            "https://example.org/audio",
            clipboard.primaryClip?.getItemAt(0)?.text,
        )
        org.junit.Assert.assertEquals(before, inspector().size)

        runBlocking {
            model.app.preferences.edit {
                it[reduceMotion] = true
                it[theme] = "Dark"
            }
        }
        val limit = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (model.prefs.value[reduceMotion] != true) {
            check(System.nanoTime() < limit)
            looper.idle()
            Thread.yield()
        }
        looper.idleFor(Duration.ofMillis(600))
        tap(root, 302f, 166f)
        val dark = inspector().last()
        tap(dark, 293f, 414f)
        org.junit.Assert.assertEquals(2, model.page.value)
        val ready = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (model.readingFiles.value) {
            check(System.nanoTime() < ready)
            looper.idle()
            Thread.yield()
        }
        org.junit.Assert.assertEquals(
            "content://media/external/audio/media/42",
            model.localFiles.value.single().uri.toString(),
        )
        model.localFiles.value = emptyList()
        runBlocking {
            model.app.preferences.edit {
                it.remove(reduceMotion)
                it.remove(theme)
            }
        }
        runBlocking { model.app.queue.remove(requireNotNull(model.app.queue.get(1))) }
        model.page.value = 0
    }

    @Test
    fun switchesTabsAndRendersPages() {
        android.provider.Settings.Global.putFloat(
            RuntimeEnvironment.getApplication().contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val model = ViewModelProvider(activity)[AsterModel::class.java]
        val root = activity.window.decorView
        val looper = Shadows.shadowOf(Looper.getMainLooper())
        fun settled(): Bitmap {
            repeat(38) { looper.idleFor(Duration.ofMillis(16)) }
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            return bitmap
        }
        fun tap(x: Float, y: Float, view: android.view.View = root, waitMs: Long = 600) {
            val t = android.os.SystemClock.uptimeMillis()
            for (a in 0..1) {
                val event = android.view.MotionEvent.obtain(t, t + a * 30L, a, x, y, 0)
                view.dispatchTouchEvent(event)
                event.recycle()
            }
            repeat((waitMs / 16).toInt()) { looper.idleFor(Duration.ofMillis(16)) }
        }
        fun swipe(dx: Float, dy: Float = 0f) {
            val t = android.os.SystemClock.uptimeMillis()
            for (step in 0..8) {
                val action =
                    when (step) {
                        0 -> android.view.MotionEvent.ACTION_DOWN
                        8 -> android.view.MotionEvent.ACTION_UP
                        else -> android.view.MotionEvent.ACTION_MOVE
                    }
                val event =
                    android.view.MotionEvent.obtain(
                        t,
                        t + step * 30L,
                        action,
                        180f + dx * step / 8,
                        380f + dy * step / 8,
                        0,
                    )
                root.dispatchTouchEvent(event)
                event.recycle()
            }
            settled()
        }
        val home = settled()
        tap(135f, 502f)
        check(!home.sameAs(settled()))
        activity.onBackPressedDispatcher.onBackPressed()
        check(home.sameAs(settled()))
        swipe(140f)
        check(model.page.value == 0)
        swipe(-20f)
        check(model.page.value == 0)
        swipe(-140f)
        check(model.page.value == 1)
        swipe(10f, -130f)
        check(model.page.value == 1)
        swipe(140f)
        check(model.page.value == 0)
        completedFileOptions(model, root)
        settled()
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
        fun applyTheme(name: String, reduced: Boolean = true) {
            runBlocking {
                model.app.preferences.edit {
                    it[reduceMotion] = reduced
                    it[theme] = name
                }
            }
            // DataStore runs on IO, independent of Robolectric's virtual clock.
            val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
            while (model.prefs.value[theme] != name || model.prefs.value[reduceMotion] != reduced) {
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
        val options = DownloadConfig(Mode.Video, "mp4", 720, "", "", MetadataOption.legacy, true)
        model.enqueue(summary, null, options, true)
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
        model.page.value = 4
        settled()
        swipe(-140f)
        check(model.page.value == 4)
        val inspector = { android.view.inspector.WindowInspector.getGlobalWindowViews() }
        val baseWindows = inspector().size
        fun back() {
            val v = inspector().last()
            for (a in 0..1) v.dispatchKeyEvent(
                android.view.KeyEvent(a, android.view.KeyEvent.KEYCODE_BACK)
            )
            looper.idleFor(Duration.ofMillis(500))
        }
        // Theme, app icon, default media type and download directories should each open one panel.
        for (y in listOf(155f, 223f, 538f, 608f)) {
            tap(120f, y)
            check(inspector().size == baseWindows + 1)
            back()
            check(inspector().size == baseWindows)
        }
        model.page.value = 1
        val first = runBlocking {
            requireNotNull(queue.next()).also { queue.cancelBatch(it.batch) }
        }
        // Wait for Room paging to deliver the group before opening its detail view.
        val ready = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        do {
            check(System.nanoTime() < ready)
            repeat(4) {
                looper.idleFor(Duration.ofMillis(250))
                Thread.yield()
            }
            settled()
            tap(115f, 174f)
            activity.onBackPressedDispatcher.onBackPressed()
            looper.idle()
            if (model.page.value == 1) break
            model.page.value = 1
        } while (true)
        // Advance frame by frame here so a snap to either endpoint cannot pass as a push.
        applyTheme("Dark", reduced = false)
        settled()
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        fun headerFrame(): Bitmap {
            looper.idleFor(Duration.ofMillis(16))
            return Bitmap.createBitmap(root.width, 68, Bitmap.Config.ARGB_8888).also {
                root.draw(Canvas(it))
            }
        }
        try {
            settled()
            val overview = headerFrame()
            tap(115f, 174f, waitMs = 0)
            val opening = List(22) { headerFrame() }
            settled()
            val detail = headerFrame()
            check(!detail.sameAs(overview))
            check(opening.any { !it.sameAs(overview) && !it.sameAs(detail) })
            swipe(-140f)
            check(model.page.value == 1 && detail.sameAs(headerFrame()))
            activity.onBackPressedDispatcher.onBackPressed()
            val closing = List(22) { headerFrame() }
            check(closing.any { !it.sameAs(detail) && !it.sameAs(overview) })
            settled()
            check(overview.sameAs(headerFrame()))
        } finally {
            org.robolectric.shadows.ShadowChoreographer.setPaused(false)
        }
        // Reopen the cancelled playlist and wait for its first child to be paged in.
        settled()
        tap(115f, 174f)
        val compose =
            (root as android.view.ViewGroup).descendants.filterIsInstance<ViewRootForTest>().first()
        fun visible(label: String) =
            compose.semanticsOwner.getAllSemanticsNodes(true).any { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
            }
        fun awaitRow(label: String) {
            val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
            do {
                check(System.nanoTime() < deadline) { "Missing $label" }
                settled()
            } while (!visible(label))
        }
        fun expand(label: String) {
            val heading =
                compose.semanticsOwner.getAllSemanticsNodes(true).single { node ->
                    node.config.contains(SemanticsProperties.Heading) &&
                        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } ==
                            true
                }
            check(heading.config[SemanticsActions.OnClick].action!!.invoke())
        }
        awaitRow("Cancelled")
        check(!visible(first.title))
        runBlocking { queue.update(first.copy(stage = Stage.Downloading, percent = 43)) }
        awaitRow("Downloading")
        awaitRow(first.title)
        fun downloadingTop() =
            compose.semanticsOwner
                .getAllSemanticsNodes(true)
                .single {
                    it.config.contains(SemanticsProperties.Heading) &&
                        it.config.getOrNull(SemanticsProperties.Text)?.any { text ->
                            text.text == "Downloading"
                        } == true
                }
                .boundsInRoot
                .top
        settled()
        val initialTop = downloadingTop()
        model.app.liveTransfers.value =
            mapOf(
                first.id to first.copy(stage = Stage.Downloading, percent = 43, detail = "2MiB/s")
            )
        awaitRow("↓ 2.0 MiB/s")
        check(downloadingTop() == initialTop)
        model.app.liveTransfers.value = emptyMap()
        settled()
        check(!visible("↓ 2.0 MiB/s") && downloadingTop() == initialTop)
        runBlocking { queue.transition(first.id, Stage.Failed, DownloadFailure.Private.summary) }
        awaitRow("Failed")
        settled()
        check(!visible("Downloading") && !visible(first.title))
        expand("Failed")
        awaitRow(first.title)
        for (themeName in listOf("Light", "Dark")) {
            applyTheme(themeName)
            settled()
            check(visible(first.title) && visible(DownloadFailure.Private.summary))
            val labels =
                compose.semanticsOwner.getAllSemanticsNodes(true).flatMap {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                }
            check("Download failed" in labels && "Retry ${first.title}" in labels)
        }
        tap(302f, 268f)
        check(inspector().size == baseWindows + 1)
        val sheet =
            (inspector().last() as android.view.ViewGroup)
                .descendants
                .filterIsInstance<ViewRootForTest>()
                .first()
        fun sheetNode(label: String) =
            sheet.semanticsOwner.getAllSemanticsNodes(true).single { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
            }
        check(sheetNode("View error details").config[SemanticsActions.OnClick].action!!.invoke())
        settled()
        sheetNode(DownloadFailure.Private.details)
        sheetNode("Retry")
        check(sheetNode("Hide error details").config[SemanticsActions.OnClick].action!!.invoke())
        settled()
        sheetNode("View error details")
        back()
        check(inspector().size == baseWindows)
        runBlocking { queue.cancelBatch(first.batch) }
        val cleared = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (visible("Failed")) {
            check(System.nanoTime() < cleared)
            settled()
        }
        settled()
        expand("Cancelled")
        awaitRow(first.title)
        // Compare the exposed background beside the rounded summary and pinned header.
        val summaryFrame = settled()
        val heading =
            compose.semanticsOwner.getAllSemanticsNodes(true).single {
                it.config.contains(SemanticsProperties.Heading) &&
                    it.config.getOrNull(SemanticsProperties.Text)?.any { text ->
                        text.text == "Cancelled"
                    } == true
            }
        val stack =
            generateSequence(heading) { it.parent }
                .first {
                    it.config.contains(SemanticsActions.ScrollToIndex)
                }
        val bounds = stack.boundsInRoot
        val scrollTo = requireNotNull(stack.config[SemanticsActions.ScrollToIndex].action)
        check(scrollTo(5))
        val pinned = settled()
        check(!visible(first.title))
        val y = bounds.top.toInt() + 2
        for (x in listOf(bounds.left.toInt() + 2, bounds.right.toInt() - 3)) {
            check(summaryFrame.getPixel(x, y) == pinned.getPixel(x, y)) {
                "Row visible outside the pinned header at $x, $y"
            }
        }
        check(scrollTo(0))
        awaitRow(first.title)
        activity.onBackPressedDispatcher.onBackPressed()
        settled()
        tap(115f, 174f)
        awaitRow(first.title) // Expansion survives returning to the playlist.
        val childReady = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        do {
            check(System.nanoTime() < childReady)
            settled()
            tap(302f, 268f)
        } while (inspector().size == baseWindows)
        // Remove the first cancelled entry without touching the rest of the group.
        tap(124f, 744f, inspector().last())
        check(inspector().size == baseWindows)
        val removed = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (runBlocking { queue.get(first.id) } != null) {
            check(System.nanoTime() < removed)
            looper.idle()
            Thread.yield()
        }
        check(runBlocking { queue.get(requireNotNull(first.parentId)) } != null)
        // Dismissing the playlist confirmation keeps the group. Confirming returns to Downloads.
        val group = requireNotNull(first.parentId)
        fun openRemoval() {
            settled()
            tap(315f, 34f)
            check(inspector().size == baseWindows + 1)
            tap(115f, 744f, inspector().last())
            check(inspector().size == baseWindows + 1)
        }
        openRemoval()
        back()
        check(inspector().size == baseWindows)
        check(runBlocking { queue.get(group) } != null)
        openRemoval()
        tap(295f, 202f, inspector().last())
        val removalDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (runBlocking { queue.get(group) } != null) {
            check(System.nanoTime() < removalDeadline)
            looper.idle()
            Thread.yield()
        }
        settled()
        check(inspector().size == baseWindows)
        check(model.page.value == 1)
        model.page.value = 0
        settled()
        // Fixed 360 x 800 mdpi viewport. Select items, then Download selected.
        tap(180f, 640f)
        awaitRow("Download 18")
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
