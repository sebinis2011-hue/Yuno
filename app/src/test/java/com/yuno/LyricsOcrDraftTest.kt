package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsOcrDraftTest {
    @Test
    fun repeatedTextAcrossAdjacentFramesIsCollapsed() {
        val old = listOf(CaptionCue(1_000L, 9_000L, "Subscribe for more"))
        val incoming = listOf(
            CaptionCue(8_000L, 16_000L, " subscribe   for more "),
            CaptionCue(21_000L, 29_000L, "SUBSCRIBE FOR MORE"),
        )

        val additions = mergeOcrDraftCues(old, incoming)

        assertEquals(1, additions.size)
        assertEquals(21_000L, additions.single().startMs)
    }

    @Test
    fun differentVisibleLinesAreKeptEvenAtTheSameTimestamp() {
        val incoming = listOf(
            CaptionCue(5_000L, 13_000L, "We are the champions"),
            CaptionCue(5_000L, 13_000L, "字幕のテスト"),
        )

        val additions = mergeOcrDraftCues(emptyList(), incoming)

        assertEquals(2, additions.size)
    }

    @Test
    fun blankOcrResultsAreIgnored() {
        val additions = mergeOcrDraftCues(
            emptyList(),
            listOf(CaptionCue(0L, 8_000L, "   "), CaptionCue(1L, 8_001L, "OK")),
        )

        assertEquals(1, additions.size)
        assertTrue(additions.single().text == "OK")
    }
}
