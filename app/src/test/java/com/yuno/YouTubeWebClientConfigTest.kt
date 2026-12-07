package com.yuno

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeWebClientConfigTest {
    @Test
    fun extractsCurrentWebClientVersionAndVisitorData() {
        val html = """<script>ytcfg.set({"INNERTUBE_CLIENT_VERSION":"2.20261205.01.00","VISITOR_DATA":"visitor-token","HL":"es-419","GL":"CO"});</script>"""

        val config = parseYouTubeWebClientConfig(html)

        assertEquals("2.20261205.01.00", config?.clientVersion)
        assertEquals("visitor-token", config?.visitorData)
        assertEquals("es-419", config?.language)
        assertEquals("CO", config?.country)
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
    fun webContextContainsStandardRequestAndUserFields() {
        val context = buildWebClientContext("2.20261205.01.00", "visitor-token", language = "es-419", country = "CO")

        assertEquals("WEB", context.getJSONObject("client").getString("clientName"))
        assertEquals("DESKTOP", context.getJSONObject("client").getString("platform"))
        assertEquals("visitor-token", context.getJSONObject("client").getString("visitorData"))
        assertEquals("es-419", context.getJSONObject("client").getString("hl"))
        assertEquals("CO", context.getJSONObject("client").getString("gl"))
        assertEquals(true, context.getJSONObject("request").getBoolean("useSsl"))
        assertEquals(0, context.getJSONObject("request").getJSONArray("internalExperimentFlags").length())
        assertEquals(false, context.getJSONObject("user").getBoolean("lockedSafetyMode"))
    }

    @Test
    fun webContextPreservesWatchScreenAndCustomContext() {
        val existing = JSONObject("""{"client":{"clientScreen":"WATCH"},"request":{"customFlag":true},"user":{"lockedSafetyMode":true}}""")
        val context = buildWebClientContext("2.20261205.01.00", null, existing)

        assertEquals("WATCH", context.getJSONObject("client").getString("clientScreen"))
        assertEquals(true, context.getJSONObject("request").getBoolean("customFlag"))
        assertEquals(true, context.getJSONObject("user").getBoolean("lockedSafetyMode"))
    }

}
