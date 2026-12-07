package com.yuno

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ShortWatchTrackingTest {
    @Test
    fun reelRequestUsesTheWebReelItemWatchEnvelope() {
        val request = buildShortReelItemWatchRequest("abcdefghijk")

        assertEquals("abcdefghijk", request.getJSONObject("playerRequest").getString("videoId"))
        assertEquals("CAUwAg%3D%3D", request.getString("params"))
        assertFalse(request.getBoolean("disablePlayerResponse"))
        assertFalse(request.has("videoId"))
    }

    @Test
    fun shortHistoryPingUsesPlaybackStatsWithoutNeedingWatchtimeUrl() {
        val base = "https://s.youtube.com/api/stats/playback?ei=e1&vm=v1&of=o1"
        val value = buildShortPlaybackHistoryUrl(base, "shortCPN12345678", "web-version-1")
        val url = value?.toHttpUrlOrNull()

        assertNotNull(url)
        assertEquals("www.youtube.com", url!!.host)
        assertEquals("shortCPN12345678", url.queryParameter("cpn"))
        assertEquals("251", url.queryParameter("fmt"))
        assertEquals("0", url.queryParameter("rtn"))
        assertEquals("0", url.queryParameter("rt"))
        assertEquals("web", url.queryParameter("c"))
        assertEquals("web-version-1", url.queryParameter("cver"))
        assertEquals("web-version-1", url.queryParameter("cbrver"))
    }

    @Test
    fun shortHistoryPingKeepsServerIssuedSessionParameters() {
        val base = "https://s.youtube.com/api/stats/playback?ei=e1&vm=v1&of=o1&cpn=serverCPN"
        val value = buildShortPlaybackHistoryUrl(base, "clientCPN", "web-version-1")
        val url = value?.toHttpUrlOrNull()

        assertNotNull(url)
        assertEquals("serverCPN", url!!.queryParameter("cpn"))
    }

    @Test
    fun rejectsAnonymousShortPlaybackStatsUrls() {
        assertNull(
            buildShortPlaybackHistoryUrl(
                "https://s.youtube.com/api/stats/playback?ei=e1&vm=v1",
                "shortCPN12345678",
                "web-version-1",
            ),
        )
    }
}
