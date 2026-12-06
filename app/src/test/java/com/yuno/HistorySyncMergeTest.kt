package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Test

class HistorySyncMergeTest {
    private fun video(id: String, title: String = id) = VideoItem(
        id = id, title = title, channel = "", channelUrl = null,
        thumbnail = null, avatar = null, durationSec = 0L, views = -1L, uploaded = null,
    )

    @Test
    fun localAndRemoteHistoryAreCombinedWithoutDuplicates() {
        val merged = mergeHistoryVideos(
            listOf(video("local000001", "Played in Yuno"), video("shared00001", "Local copy")),
            listOf(video("remote00001", "Played in YouTube"), video("shared00001", "Remote copy")),
        )

        assertEquals(listOf("local000001", "shared00001", "remote00001"), merged.map { it.id })
        assertEquals("Local copy", merged[1].title)
    }

    @Test
    fun blankIdsAreIgnored() {
        assertEquals(emptyList<VideoItem>(), mergeHistoryVideos(listOf(video("")), emptyList()))
    }
}
