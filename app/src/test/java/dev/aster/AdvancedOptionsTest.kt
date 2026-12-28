package dev.aster

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Aster::class, qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class AdvancedOptionsTest {
    @Test
    fun openingNearBottomRevealsOptionsAndKeepsSelection() {
        val controller =
            Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).setup()
        val activity = controller.get()
        val scroll = ScrollState(0)
        var reduced by mutableStateOf(false)
        var expanded by mutableStateOf(false)
        var mask by mutableIntStateOf(MetadataOption.Cover.bit)
        activity.setContent {
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                Column(Modifier.height(360.dp).verticalScroll(scroll)) {
                    Spacer(Modifier.height(270.dp))
                    AdvancedOptions(scroll, "Metadata", expanded, { expanded = !expanded }) {
                        MetadataChoices(mask) { mask = it }
                    }
                }
            }
        }
        val looper = Shadows.shadowOf(Looper.getMainLooper())
        fun settle() = repeat(50) { looper.idleFor(Duration.ofMillis(16)) }
        fun tap(offset: Int) {
            val time = SystemClock.uptimeMillis()
            val y = 270f - scroll.value + offset
            for (action in 0..1) {
                val event = MotionEvent.obtain(time, time + action * 30L, action, 120f, y, 0)
                activity.window.decorView.dispatchTouchEvent(event)
                event.recycle()
            }
            settle()
        }
        settle()
        tap(34)
        assertTrue(expanded)
        assertTrue("Scroll offset was ${scroll.value}", scroll.value in 120..270)
        tap(104)
        assertEquals(MetadataOption.all, mask)
        tap(34)
        assertFalse(expanded)
        reduced = true
        settle()
        tap(34)
        assertTrue(scroll.value in 120..270)
        assertEquals(MetadataOption.all, mask)
        tap(104)
        assertEquals(0, mask)
        controller.pause().stop().destroy()
    }
}
