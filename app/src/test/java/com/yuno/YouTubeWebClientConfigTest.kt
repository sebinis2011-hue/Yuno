package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
