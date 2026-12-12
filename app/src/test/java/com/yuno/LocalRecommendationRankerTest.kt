package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRecommendationRankerTest {
    private fun video(id: String, title: String, channelId: String) = VideoItem(
        id = id,
        title = title,
        channel = channelId,
        channelUrl = "https://www.youtube.com/channel/$channelId",
        thumbnail = null,
        avatar = null,
        durationSec = 120,
        views = 0,
        uploaded = null,
    )

    @Test
    fun ranksByLocalTitleInterestsAndHidesWatchedVideos() {
        val history = listOf(video("watched0001", "Kotlin Android tutorial", "UC_history"))
        val unrelated = video("unrelated001", "Basketball highlights", "UC_sports")
        val similar = video("similar00001", "Kotlin Android tips", "UC_other")

        val ranked = LocalRecommendationRanker.rank(
            listOf(unrelated, history.single(), similar),
            history,
        )

        assertEquals(listOf("similar00001", "unrelated001"), ranked.map { it.id })
        assertFalse(ranked.any { it.id == "watched0001" })
    }

    @Test
    fun usesRecentChannelAffinityAndDeduplicatesCandidates() {
        val watched = video("watched0001", "Cooking", "UC_cook")
        val sameChannel = video("samechannel1", "New upload", "UC_cook")
        val otherChannel = video("otherchan001", "New upload", "UC_other")

        val ranked = LocalRecommendationRanker.rank(
            listOf(otherChannel, sameChannel, otherChannel),
            listOf(watched),
        )

        assertEquals(listOf("samechannel1", "otherchan001"), ranked.map { it.id })
    }

    @Test
    fun extractsUniqueHistoryChannelsForLocalCandidateDiscovery() {
        val history = listOf(
            video("video000001", "One", "UC_first"),
            video("video000002", "Two", "UC_first"),
            video("video000003", "Three", "UC_second"),
        )

        assertEquals(listOf("UC_first", "UC_second"), LocalRecommendationRanker.channelIds(history))
        assertTrue(LocalRecommendationRanker.rank(history, history).isEmpty())
    }

    @Test
    fun mergesAccountHistoryBehindLocalRecencyWithoutDuplicates() {
        val local = video("local000000", "Local recent", "UC_local")
        val shared = video("shared00001", "Local metadata", "UC_local")
        val remote = video("remote00001", "Account history", "UC_remote")
        val remoteShared = video("shared00001", "Remote metadata", "UC_remote")

        val merged = mergeWatchHistory(listOf(local, shared), listOf(remote, remoteShared))

        assertEquals(listOf("local000000", "shared00001", "remote00001"), merged.map { it.id })
        assertEquals("Local metadata", merged[1].title)
    }

    @Test
    fun historyMergeRespectsStorageLimit() {
        val local = video("local000000", "Recent", "UC_local")
        val remote = listOf(
            video("remote00001", "Older one", "UC_remote"),
            video("remote00002", "Older two", "UC_remote"),
        )

        assertEquals(
            listOf("local000000", "remote00001"),
            mergeWatchHistory(listOf(local), remote, limit = 2).map { it.id },
        )
    }
}
