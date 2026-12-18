package com.yuno

import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * Yuno's replaceable extraction boundary.
 *
 * The first implementation deliberately delegates to NewPipe, which remains the default
 * YouTube provider. A future provider can be introduced without teaching PlaybackService
 * how extraction is performed.
 */
internal fun interface YunoStreamProvider {
    fun extract(videoId: String): StreamInfo
}

internal object NewPipeYouTubeStreamProvider : YunoStreamProvider {
    override fun extract(videoId: String): StreamInfo =
        StreamInfo.getInfo(ServiceList.YouTube, YouTube.watchUrl(videoId))
}

/** Single default provider; kept behind the interface for future provider replacement. */
internal object YunoStreamProviderRegistry {
    val default: YunoStreamProvider = NewPipeYouTubeStreamProvider
}
