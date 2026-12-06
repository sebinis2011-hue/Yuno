package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class WatchHistoryTrackingTest {
    private val valid = "https://s.youtube.com/api/stats/playback?ei=event&vm=visitor&of=opaque&docid=video&cpn=session"

    @Test
    fun accountTrackingHostIsNormalizedToYoutubeWebOrigin() {
        val normalized = normalizeWatchTrackingUrl(valid, "playback")
        assertEquals("www.youtube.com", normalized?.toHttpUrlOrNull()?.host)
        assertEquals("/api/stats/playback", normalized?.toHttpUrlOrNull()?.encodedPath)
    }

    @Test
    fun incompleteSessionParametersAreRejected() {
        val missingVm = "https://www.youtube.com/api/stats/playback?ei=event&of=opaque"
        val missingOf = "https://www.youtube.com/api/stats/watchtime?ei=event&vm=visitor"
        assertNull(normalizeWatchTrackingUrl(missingVm, "playback"))
        assertNull(normalizeWatchTrackingUrl(missingOf, "watchtime"))
    }

    @Test
    fun foreignHostsAndWrongEndpointsAreRejected() {
        val foreign = valid.replace("s.youtube.com", "example.com")
        assertNull(normalizeWatchTrackingUrl(foreign, "playback"))
        assertNull(normalizeWatchTrackingUrl(valid, "watchtime"))
        assertNull(normalizeWatchTrackingUrl(valid, "qoe"))
    }

    @Test
    fun missingParametersAreAddedWithoutDuplicatingYoutubeSessionValues() {
        val result = buildWatchTrackingUrl(
            valid,
            "playback",
            mapOf("cpn" to "new-session", "docid" to "other-video", "cmt" to "0", "ver" to "2"),
        )?.toHttpUrlOrNull()

        assertEquals("session", result?.queryParameter("cpn"))
        assertEquals("video", result?.queryParameter("docid"))
        assertEquals("0", result?.queryParameter("cmt"))
        assertEquals("2", result?.queryParameter("ver"))
        assertEquals(1, result?.queryParameterNames?.count { it == "cpn" })
    }

    @Test
    fun secureHttpsYoutubeTrackingUrlsAreRequired() {
        assertNull(normalizeWatchTrackingUrl(valid.replace("https://", "http://"), "playback"))
        assertFalse(normalizeWatchTrackingUrl(valid, "playback").isNullOrBlank())
        assertTrue(normalizeWatchTrackingUrl(valid.replace("s.youtube.com", "youtube.com"), "playback")
            ?.contains("www.youtube.com") == true)
    }
}
