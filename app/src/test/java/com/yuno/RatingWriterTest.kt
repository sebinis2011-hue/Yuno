package com.yuno

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RatingWriterTest {
    @Test
    fun writesForOneVideoAreSerializedAndFailureUsesLastConfirmedRating() = runBlocking {
        val writer = RatingWriter()
        writer.confirm("abcdefghijk", LikeStatus.None)
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        val first = async {
            runCatching {
                writer.write(
                    "abcdefghijk", LikeStatus.None, LikeStatus.Like,
                    call = {
                        events += "like-start"
                        firstStarted.complete(Unit)
                        releaseFirst.await()
                        throw IOException("temporary failure")
                    },
                    rollback = { events += "rollback:$it" },
                )
            }
        }
        firstStarted.await()

        val second = async {
            writer.write(
                "abcdefghijk", LikeStatus.Like, LikeStatus.Dislike,
                call = { events += "dislike-write" },
                rollback = { events += "rollback-second:$it" },
            )
        }
        releaseFirst.complete(Unit)
        first.await()
        second.await()

        assertEquals(listOf("like-start", "rollback:None", "dislike-write"), events)
    }

    @Test
    fun successfulWriteBecomesRollbackTargetForNextFailure() = runBlocking {
        val writer = RatingWriter()
        writer.confirm("abcdefghijk", LikeStatus.None)
        var rollback: LikeStatus? = null

        writer.write(
            "abcdefghijk", LikeStatus.None, LikeStatus.Like,
            call = {},
            rollback = { rollback = it },
        )
        runCatching {
            writer.write(
                "abcdefghijk", LikeStatus.Like, LikeStatus.Dislike,
                call = { throw IOException("offline") },
                rollback = { rollback = it },
            )
        }

        assertEquals(LikeStatus.Like, rollback)
    }

    @Test
    fun confirmationCacheStaysBoundedAcrossLongVideoSessions() {
        val writer = RatingWriter()
        repeat(2_000) { index ->
            writer.confirm("video-${index.toString().padStart(11, '0')}", LikeStatus.None)
        }

        assertEquals(256, writer.retainedConfirmationCount)
        assertTrue(writer.retainedConfirmationCount < 2_000)
    }
}
