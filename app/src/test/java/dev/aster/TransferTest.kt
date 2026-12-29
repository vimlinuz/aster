package dev.aster

import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.core.view.descendants
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.annotation.ResourcesMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
// Isolate Compose frame callbacks from the other Robolectric screen tests.
@ResourcesMode(ResourcesMode.Mode.NATIVE)
class TransferTest {
    @Test
    fun progressUpdatesLeaveActionsAloneAndRespectTaskAndStage() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val first =
            Task(1, "", "First", "first", Mode.Music, "", "batch", Stage.Downloading, percent = 10)
        val second = first.copy(id = 2, title = "Second", percent = 20)
        val live = mutableStateOf(emptyMap<Long, Task>())
        var actions = 0
        activity.setContent {
            Column {
                Transfer(live, first) { SideEffect { actions++ } }
                Transfer(live, second, small = true) { SideEffect { actions++ } }
            }
        }
        fun labels(): List<String> {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            repeat(24) { Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
            val root = activity.window.decorView as ViewGroup
            val compose = root.descendants.filterIsInstance<ViewRootForTest>().first()
            return compose.semanticsOwner.getAllSemanticsNodes(true).flatMap {
                it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text }
            }
        }
        assertTrue(labels().containsAll(listOf("10%", "20%")))
        val initial = actions
        assertTrue(initial >= 2)
        live.value = mapOf(1L to first.copy(percent = 45, detail = "1 MiB/s"))
        val updated = labels()
        assertTrue(updated.toString(), updated.containsAll(listOf("45% · 1 MiB/s", "20%")))
        live.value =
            mapOf(
                1L to first.copy(stage = Stage.Processing, percent = 99),
                2L to second.copy(percent = 26),
            )
        assertTrue(labels().containsAll(listOf("10%", "26%")))
        assertEquals(initial, actions)
        controller.pause().stop().destroy()
    }
}
