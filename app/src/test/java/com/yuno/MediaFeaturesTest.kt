package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MediaFeaturesTest {
    @Test
    fun lrcParserSupportsOffsetAndMultipleTimestamps() {
        val cues = LrcParser.parse(
            """
            [ar:Example]
            [offset:+100]
            [00:01.00]First line
            [00:02.50][00:03.00]Second line
            """.trimIndent(),
        )

        assertEquals(3, cues.size)
        assertEquals(1_100L, cues[0].startMs)
        assertEquals(2_600L, cues[1].startMs)
        assertEquals(3_100L, cues[2].startMs)
        assertEquals("Second line", cues[1].text)
        assertEquals(2_600L, cues[0].endMs)
    }

    @Test
    fun lrcParserIgnoresUntimedMetadataAndInvalidTimes() {
        val cues = LrcParser.parse(
            """
            [ti:Example]
            [ar:Artist]
            [00:61.00]Invalid seconds
            [01:02.3]Valid line
            """.trimIndent(),
        )

        assertEquals(1, cues.size)
        assertEquals(62_300L, cues.single().startMs)
        assertEquals("Valid line", cues.single().text)
    }

    @Test
    fun localSponsorDetectorSuggestsExplicitEnglishAndSpanishSponsorship() {
        val english = LocalSponsorDetector.detect(
            listOf(
                CaptionCue(10_000, 11_000, "Before the announcement"),
                CaptionCue(11_000, 13_000, "This video is sponsored by Example"),
                CaptionCue(13_000, 15_000, "Thanks for supporting the channel"),
            ),
        )
        val spanish = LocalSponsorDetector.detect(
            listOf(
                CaptionCue(20_000, 21_000, "Antes del anuncio"),
                CaptionCue(21_000, 23_000, "Este video está patrocinado por Ejemplo"),
                CaptionCue(23_000, 25_000, "Gracias por apoyar el canal"),
            ),
        )

        assertEquals(1, english.size)
        assertEquals(1, spanish.size)
        assertTrue(english.single().confidence >= 0.9f)
        assertTrue(spanish.single().startMs < spanish.single().endMs)
    }

    @Test
    fun localSponsorDetectorDoesNotMatchOrdinaryMentions() {
        val candidates = LocalSponsorDetector.detect(
            listOf(
                CaptionCue(1_000, 2_000, "I bought this camera last year"),
                CaptionCue(2_000, 3_000, "It is useful for filming"),
            ),
        )
        assertTrue(candidates.isEmpty())
    }

    @Test
    fun localLyricsDraftDropsSoundCaptionsAndKeepsTimedLyrics() {
        val draft = LocalLyricsDraft.fromTimedCaptions(
            listOf(
                CaptionCue(0, 1_000, "[Music]"),
                CaptionCue(1_000, 2_000, "A lyric line"),
                CaptionCue(2_000, 3_000, "A lyric line"),
            ),
        )

        // Repeated lyric lines at different times must stay separate for synchronization.
        assertEquals(2, draft.size)
        assertEquals(listOf("A lyric line", "A lyric line"), draft.map { it.text })
        assertEquals(listOf(1_000L, 2_000L), draft.map { it.startMs })
        assertFalse(draft.any { it.sound })
    }
    @Test
    fun pcm16StereoIsDownmixedToMonoWithoutChangingSamples() {
        val buffer = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putShort(16_384.toShort())
        buffer.putShort(16_384.toShort())
        buffer.putShort((-16_384).toShort())
        buffer.putShort(16_384.toShort())
        buffer.flip()

        val mono = PcmAudioDecoder.toMono(buffer, 2, androidx.media3.common.C.ENCODING_PCM_16BIT)

        assertEquals(2, mono.size)
        assertEquals(0.5f, mono[0], 0.0001f)
        assertEquals(0f, mono[1], 0.0001f)
    }

    @Test
    fun floatStereoIsDownmixedAndClamped() {
        val buffer = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putFloat(1.5f)
        buffer.putFloat(-0.5f)
        buffer.flip()

        val mono = PcmAudioDecoder.toMono(buffer, 2, androidx.media3.common.C.ENCODING_PCM_FLOAT)

        assertEquals(1, mono.size)
        assertEquals(0.25f, mono.single(), 0.0001f)
    }

    @Test
    fun pcmDownmixCopiesIntoReusableBufferWithoutAdvancingPlayerBuffer() {
        val buffer = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putShort(16_384.toShort())
        buffer.putShort(16_384.toShort())
        buffer.putShort((-16_384).toShort())
        buffer.putShort(16_384.toShort())
        buffer.flip()
        val originalPosition = buffer.position()
        val output = FloatArray(4) { -1f }

        val copied = PcmAudioDecoder.copyToMono(
            input = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN),
            channels = 2,
            encoding = androidx.media3.common.C.ENCODING_PCM_16BIT,
            output = output,
            outputOffset = 1,
            maxFrames = 2,
        )

        assertEquals(2, copied)
        assertEquals(originalPosition, buffer.position())
        assertEquals(-1f, output[0], 0.0001f)
        assertEquals(0.5f, output[1], 0.0001f)
        assertEquals(0f, output[2], 0.0001f)
        assertEquals(-1f, output[3], 0.0001f)
    }

    @Test
    fun lrcFormatterRoundTripsTimedCues() {
        val expected = listOf(
            CaptionCue(1_230L, 2_500L, "First lyric"),
            CaptionCue(12_340L, 14_000L, "Second lyric"),
        )

        val actual = LrcParser.parse(LrcFormatter.format(expected))

        assertEquals(expected.map { it.startMs }, actual.map { it.startMs })
        assertEquals(expected.map { it.text }, actual.map { it.text })
    }

}
