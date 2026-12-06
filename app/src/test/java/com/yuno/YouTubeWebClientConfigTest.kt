package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeWebClientConfigTest {
    @Test
    fun extractsCurrentWebClientVersionAndVisitorData() {
        val html = """<script>ytcfg.set({"INNERTUBE_CLIENT_VERSION":"2.20261205.01.00","VISITOR_DATA":"visitor-token"});</script>"""

        val config = parseYouTubeWebClientConfig(html)

        assertEquals("2.20261205.01.00", config?.clientVersion)
        assertEquals("visitor-token", config?.visitorData)
    }

    @Test
    fun rejectsHomepageWithoutClientVersion() {
        assertNull(parseYouTubeWebClientConfig("""<script>ytcfg.set({"VISITOR_DATA":"visitor-token"});</script>"""))
    }

    @Test
    fun visitorDataMayBeAbsentWhenClientVersionExists() {
        val config = parseYouTubeWebClientConfig("""{"INNERTUBE_CLIENT_VERSION":"2.20261205.01.00"}""")

        assertEquals("2.20261205.01.00", config?.clientVersion)
        assertNull(config?.visitorData)
    }
    @Test
    fun extractsOneConsistentCpnFromMediaUrls() {
        val cpn = "AbCdEfGhIjKlMn_0"
        assertEquals(cpn, extractPlaybackCpnFromStreamUrls(listOf(
            "https://rr1.googlevideo.com/videoplayback?itag=137&cpn=$cpn",
            "https://rr1.googlevideo.com/videoplayback?itag=140&cpn=$cpn",
        )))
    }

    @Test
    fun rejectsMissingOrConflictingMediaCpns() {
        assertNull(extractPlaybackCpnFromStreamUrls(listOf("https://rr1.googlevideo.com/videoplayback?itag=137")))
        assertNull(extractPlaybackCpnFromStreamUrls(listOf(
            "https://rr1.googlevideo.com/videoplayback?cpn=AbCdEfGhIjKlMn_0",
            "https://rr1.googlevideo.com/videoplayback?cpn=ZbCdEfGhIjKlMn_0",
        )))
        assertTrue(extractPlaybackCpnFromStreamUrls(emptyList()).isNullOrEmpty())
    }

}
