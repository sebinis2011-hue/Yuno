package com.yuno

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoEnhancementApiTest {
    @Test
    fun doesNotSkipAnUntrustedTopRankedTitleForALowerRankedEntry() {
        val entries = JSONArray()
            .put(JSONObject().put("votes", -1).put("locked", false).put("title", "Untrusted"))
            .put(JSONObject().put("votes", 12).put("locked", false).put("title", "Lower ranked"))
        assertNull(firstTrustedDeArrowEntry(entries))
    }

    @Test
    fun acceptsTheFirstLockedOrNonNegativeVoteEntry() {
        val locked = JSONArray().put(JSONObject().put("votes", -5).put("locked", true))
        val voted = JSONArray().put(JSONObject().put("votes", 0).put("locked", false))
        assertEquals(true, firstTrustedDeArrowEntry(locked)?.optBoolean("locked"))
        assertEquals(0, firstTrustedDeArrowEntry(voted)?.optInt("votes"))
    }

    @Test
    fun removesDeArrowCasePreservationMarkersWithoutChangingOrdinaryGreaterThanText() {
        assertEquals("The iPhone review is better", cleanDeArrowTitle("The >iPhone review is better"))
        assertEquals("5 > 3, and iPhone", cleanDeArrowTitle("5 > 3, and >iPhone"))
    }

    @Test
    fun preservesRandomTimeFractionsInTheFinalTenPercent() {
        assertEquals(0.95, normalizeDeArrowRandomFraction(0.95)!!, 0.000001)
        assertEquals(0.4, normalizeDeArrowRandomFraction(0.4)!!, 0.000001)
        assertNull(normalizeDeArrowRandomFraction(Double.NaN))
        assertNull(normalizeDeArrowRandomFraction(1.01))
    }

    @Test
    fun rejectsThumbnailTimestampsOutsideKnownVideoDuration() {
        assertEquals(19.5, validDeArrowTimestamp(19.5, 20.0)!!, 0.000001)
        assertNull(validDeArrowTimestamp(20.0, 20.0))
        assertNull(validDeArrowTimestamp(-0.1, 20.0))
    }
}
