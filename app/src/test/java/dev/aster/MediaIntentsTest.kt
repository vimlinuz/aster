package dev.aster

import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MediaIntentsTest {
    @Test
    fun chooserGrantsReadAccessOnlyToTheSelectedFile() {
        val file = "content://media/external/audio/media/42".toUri()
        val view = viewMedia(file, "audio/mpeg")
        val share = shareMedia(file, "audio/mpeg")
        assertEquals(file, view.data)
        assertEquals(file, share.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        for (intent in listOf(view, share)) {
            assertEquals("audio/mpeg", intent.type)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
            val chooser = Intent.createChooser(intent, null)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, chooser.flags)
            val clip = requireNotNull(chooser.clipData)
            assertEquals(1, clip.itemCount)
            assertEquals(file, clip.getItemAt(0).uri)
        }
    }
}
