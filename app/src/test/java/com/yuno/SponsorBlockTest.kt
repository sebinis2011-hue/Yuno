package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Test

class SponsorBlockTest {
    private fun segment(
        source: SponsorBlock.SegmentSource,
        startMs: Long,
    ) = SponsorBlock.Segment(
        uuid = "${source.name}:$startMs",
        category = SponsorBlock.Category.Sponsor,
        startMs = startMs,
        endMs = startMs + 5_000,
        source = source,
    )

    @Test
    fun localSuggestionsRemainVisibleWhenSponsorBlockIsDisabled() {
        val community = segment(SponsorBlock.SegmentSource.Community, 1_000)
        val local = segment(SponsorBlock.SegmentSource.LocalSuggestion, 10_000)

        assertEquals(
            listOf(local),
            SponsorBlock.visibleSegments(
                listOf(community, local),
                sponsorBlockEnabled = false,
                communitySegmentsEnabled = true,
                localSuggestionsEnabled = true,
            ),
        )
    }

    @Test
    fun communitySegmentsRemainHiddenWhenTheirOwnSettingIsDisabled() {
        val community = segment(SponsorBlock.SegmentSource.Community, 1_000)
        val local = segment(SponsorBlock.SegmentSource.LocalSuggestion, 10_000)

        assertEquals(
            listOf(local),
            SponsorBlock.visibleSegments(
                listOf(community, local),
                sponsorBlockEnabled = true,
                communitySegmentsEnabled = false,
                localSuggestionsEnabled = true,
            ),
        )
    }

    @Test
    fun communitySegmentsRemainHiddenWhenSponsorBlockIsDisabled() {
        val community = segment(SponsorBlock.SegmentSource.Community, 1_000)

        assertEquals(
            emptyList<SponsorBlock.Segment>(),
            SponsorBlock.visibleSegments(
                listOf(community),
                sponsorBlockEnabled = false,
                communitySegmentsEnabled = true,
                localSuggestionsEnabled = true,
            ),
        )
    }

    @Test
    fun communityRefreshDoesNotEraseLocalSuggestions() {
        val videoId = "test-video"
        val community = segment(SponsorBlock.SegmentSource.Community, 1_000)
        val local = segment(SponsorBlock.SegmentSource.LocalSuggestion, 10_000)
        try {
            SponsorBlock.forUi[videoId] = listOf(local)
            SponsorBlock.setCommunitySegments(videoId, listOf(community))

            assertEquals(
                listOf(community, local),
                SponsorBlock.forUi[videoId],
            )
        } finally {
            SponsorBlock.forUi.remove(videoId)
        }
    }

    @Test
    fun removingSponsorBlockSegmentsPreservesLocalSuggestions() {
        val videoId = "test-video"
        val community = segment(SponsorBlock.SegmentSource.Community, 1_000)
        val local = segment(SponsorBlock.SegmentSource.LocalSuggestion, 10_000)
        try {
            SponsorBlock.forUi[videoId] = listOf(community, local)
            SponsorBlock.removeCommunitySegments()

            assertEquals(listOf(local), SponsorBlock.forUi[videoId])
        } finally {
            SponsorBlock.forUi.remove(videoId)
        }
    }
}
