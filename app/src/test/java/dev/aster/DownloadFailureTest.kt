package dev.aster

import org.junit.Assert.*
import org.junit.Test

class DownloadFailureTest {
    @Test
    fun previewShowsSafeReasonsForExtractorAndNetworkFailures() {
        val secret = "https://example.org/media?token=secret"
        assertEquals(
            "Media not found (404)",
            DownloadException(classifyFailure("ERROR: HTTP Error 404: Not Found $secret"))
                .previewMessage(),
        )
        assertEquals("Video is private", Exception("ERROR: Private video $secret").previewMessage())
        assertEquals("Connection timed out", java.net.SocketTimeoutException().previewMessage())
        assertEquals(
            "Connection interrupted",
            java.net.UnknownHostException(secret).previewMessage(),
        )
        assertTrue(Exception("HTTP Error 403").previewMessage().contains("denied access"))
        assertFalse(Exception(secret).previewMessage().contains("secret"))
    }

    @Test
    fun workerRetainsOnlyTheRecognizedCauseAcrossGenericExitLines() {
        val reason =
            DownloadFailure.Unknown.withWorkerError("ERROR: Private video https://host/secret")
                .withWorkerError("ERROR: Download failed")
                .withWorkerError("ERROR: 1")
        val exception = DownloadException(reason)
        assertEquals(DownloadFailure.Private, exception.downloadFailure())
        assertFalse(exception.message!!.contains("secret"))
    }

    @Test
    fun specificRestrictionsTakePriorityAndNeverTriggerRecovery() {
        for ((text, reason) in
            listOf(
                "Video unavailable. This video has been removed by the uploader" to
                    DownloadFailure.Removed,
                "Private video. Sign in if you've been granted access" to DownloadFailure.Private,
                "Video unavailable due to a copyright claim" to DownloadFailure.Copyright,
                "The uploader has not made this video available in your country" to
                    DownloadFailure.Region,
                "Sign in to confirm your age" to DownloadFailure.Age,
                "Sign in to confirm you’re not a bot" to DownloadFailure.Verification,
                "Join this channel to get access to members-only content" to
                    DownloadFailure.Members,
                "Premieres in 3 hours" to DownloadFailure.Upcoming,
                "Unable to extract player response" to DownloadFailure.Extraction,
                "HTTP Error 404: Not Found" to DownloadFailure.Missing,
                "HTTP Error 410: Gone" to DownloadFailure.Gone,
                "HTTP Error 429" to DownloadFailure.Limited,
                "Requested format is not available" to DownloadFailure.Format,
                "No space left on device" to DownloadFailure.Space,
            )) {
            val failure =
                classifyFailure(
                    "ERROR: Connection reset\nERROR: [youtube] id: $text https://host/secret"
                )
            assertEquals(text, reason, failure)
            assertEquals(reason, DownloadFailure.saved(failure.summary))
            assertFalse(failure.shouldRetry(false, 0))
            assertFalse(failure.shouldRetry(true, 0))
        }
    }

    @Test
    fun retriesOnlyTemporaryProblemsWithABoundedOnlineBudget() {
        for (text in
            listOf(
                "HTTP Error 503",
                "Unable to download webpage: read timed out",
                "Connection reset",
            )) {
            val failure = classifyFailure(text)
            assertTrue(failure.shouldRetry(false, 2))
            assertFalse(failure.shouldRetry(false, 3))
            assertTrue(failure.shouldRetry(true, 3))
        }
        assertEquals(DownloadFailure.Timeout, classifyFailure("The read operation timed out"))
        val unknown = classifyFailure("https://host/copyright?token=secret /data/secret")
        assertEquals(DownloadFailure.Unknown, unknown)
        assertFalse(unknown.shouldRetry(false, 0))
        assertEquals(unknown, DownloadFailure.saved("legacy failure /data/secret"))
        assertFalse(unknown.details.contains("secret"))
    }
}
