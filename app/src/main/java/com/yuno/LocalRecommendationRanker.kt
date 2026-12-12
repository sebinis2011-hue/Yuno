package com.yuno

import java.util.Locale

/**
 * Ranks public video candidates on-device from the viewer's recent local watch history.
 * Candidates come from the subscriptions feed or uploads from channels in that history;
 * this never asks YouTube's personalized Home endpoint for recommendations.
 */
internal object LocalRecommendationRanker {
    private val ignoredWords = setOf(
        "about", "after", "also", "and", "are", "como", "con", "del", "desde", "for", "from",
        "how", "into", "las", "los", "más", "not", "of", "para", "por", "que", "the", "this",
        "una", "uno", "was", "what", "when", "with", "you",
    )
    private val wordPattern = Regex("[\\p{L}\\p{N}]{3,}")

    fun channelIds(history: List<VideoItem>): List<String> =
        history.mapNotNull(VideoItem::channelId).distinct()

    fun rank(candidates: List<VideoItem>, history: List<VideoItem>): List<VideoItem> {
        val unique = candidates.distinctBy { it.id }
        val watchedIds = history.mapTo(HashSet()) { it.id }
        val unseen = unique.withIndex().filterNot { it.value.id in watchedIds }
        if (unseen.isEmpty() || history.isEmpty()) return unseen.map { it.value }

        val channelAffinity = HashMap<String, Float>()
        val topicAffinity = HashMap<String, Float>()
        history.take(100).forEachIndexed { index, item ->
            val weight = 1f / (1f + index * 0.08f)
            channelKey(item)?.let { channelAffinity[it] = (channelAffinity[it] ?: 0f) + weight }
            words(item.title).forEach { word ->
                topicAffinity[word] = (topicAffinity[word] ?: 0f) + weight
            }
        }
        val strongestChannel = channelAffinity.values.maxOrNull() ?: 1f
        val strongestTopic = topicAffinity.values.maxOrNull() ?: 1f
        val candidatesWithScores = unseen.map { indexed ->
            val item = indexed.value
            val tokens = words(item.title).distinct()
            val topicScore = if (tokens.isEmpty()) 0f else
                tokens.sumOf { (topicAffinity[it] ?: 0f).toDouble() }.toFloat() /
                    (tokens.size * strongestTopic)
            val sourceOrderScore = 1f - indexed.index.toFloat() / unique.size.coerceAtLeast(1)
            Candidate(
                item = item,
                sourceIndex = indexed.index,
                channel = channelKey(item),
                score = (channelKey(item)?.let { channelAffinity[it] } ?: 0f) / strongestChannel * 4f +
                    topicScore * 3f + sourceOrderScore * 0.4f,
            )
        }.toMutableList()

        val selected = ArrayList<VideoItem>(candidatesWithScores.size)
        val channelCounts = HashMap<String, Int>()
        while (candidatesWithScores.isNotEmpty()) {
            val bestIndex = candidatesWithScores.indices.maxWithOrNull(
                compareBy<Int> { index ->
                    val candidate = candidatesWithScores[index]
                    candidate.score - (candidate.channel?.let { channelCounts[it] ?: 0 } ?: 0) * 1.25f
                }.thenBy { -candidatesWithScores[it].sourceIndex },
            ) ?: break
            val best = candidatesWithScores.removeAt(bestIndex)
            selected += best.item
            best.channel?.let { channelCounts[it] = (channelCounts[it] ?: 0) + 1 }
        }
        return selected
    }

    private data class Candidate(
        val item: VideoItem,
        val sourceIndex: Int,
        val channel: String?,
        val score: Float,
    )

    private fun channelKey(item: VideoItem): String? =
        item.channelId()?.lowercase(Locale.ROOT)
            ?: item.channel.trim().takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)

    private fun words(text: String): List<String> =
        wordPattern.findAll(text.lowercase(Locale.ROOT))
            .map { it.value }
            .filterNot { it in ignoredWords }
            .toList()
}
