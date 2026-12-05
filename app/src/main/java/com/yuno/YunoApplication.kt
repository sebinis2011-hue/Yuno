package com.yuno

import android.app.Application
import android.content.ComponentCallbacks2
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import org.schabi.newpipe.extractor.NewPipe

class YunoApplication : Application(), ImageLoaderFactory {

    /** The Shorts feed, players and bank: one per process, outliving any window. */
    val shorts by lazy { ShortsState(this, kotlinx.coroutines.MainScope()) }

    override fun onCreate() {
        super.onCreate()
        // Before anything that could crash, so its stack trace is kept (Settings › About › Crash report).
        CrashLog.install(this)
        // First: everything below may already word something (str()).
        AppLanguage.init(this)
        NewPipe.init(NewPipeDownloader.instance)
        // The iOS client only adds HLS livestream formats; Yuno plays VOD, so skip that request.
        org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor.setFetchIosClient(false)
        ThemeSettings.init(this)
        ChannelColorSetting.init(this)
        LiquidGlassSetting.init(this)
        Onboarding.init(this)
        QualityPreference.init(this)
        PlaybackSpeed.init(this)
        PlayerControls.init(this)
        FullscreenZoom.init(this)
        SeekStep.init(this)
        RepeatPlayback.init(this)
        VideoEnhancements.init(this)
        VideoEnhancementScheduler.init(this)
        ChaptersStayOpen.init(this)
        AutoPip.init(this)
        CaptionSettings.init(this)
        MediaFeatureSettings.init(this)
        WhisperTinyModelManager.init(this)
        YouTubeHistorySync.init(this)
        LyricsStore.init(this)
        CaptionTranslator.refresh()
        SearchHistory.init(this)
        ResumeStore.init(this)
        WatchHistory.init(this)
        SavedSession.init(this)
        Account.init(this)
        Bells.init(this)
        NewVideos.schedule(this)
        SponsorBlock.init(this)
        ShortsSetting.init(this)
        ShortsBank.init(this)
        AppUpdate.init(this)
        // Stream URLs are bound to the network they were fetched on: forget them on a switch.
        getSystemService(android.net.ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
            object : android.net.ConnectivityManager.NetworkCallback() {
                private var last: android.net.Network? = null
                override fun onAvailable(network: android.net.Network) {
                    if (last != null && last != network) StreamCache.invalidateAll()
                    last = network
                }
            },
        )
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val uiHidden = level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        val backgroundPressure = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (backgroundPressure) {
            LocalAudioAi.trimMemory(suspendCapture = true)
        } else if (uiHidden && !MediaFeatureSettings.audioAnalysisCaptureEnabled) {
            LocalAudioAi.trimMemory()
        }
        if (uiHidden || backgroundPressure) {
            LocalVideoSponsorOcr.trimMemory()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        LocalAudioAi.trimMemory(suspendCapture = true)
        LocalVideoSponsorOcr.trimMemory()
    }

    // Thumbnails are in every list and the player; a short crossfade replaces pop-in.
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .crossfade(180)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
        .build()
}