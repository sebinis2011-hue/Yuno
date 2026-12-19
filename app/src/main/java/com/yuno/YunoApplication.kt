package com.yuno

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import org.schabi.newpipe.extractor.NewPipe

class YunoApplication : Application(), ImageLoaderFactory {
    @Volatile private var yunoImageLoader: ImageLoader? = null

    /** The Shorts feed, players and bank: one per process, outliving any window. */
    val shorts by lazy { ShortsState(this, kotlinx.coroutines.MainScope()) }

    override fun onCreate() {
        super.onCreate()
        // Before anything that could crash, so its stack trace is kept (Settings › About › Crash report).
        CrashLog.install(this)
        // First: everything below may already word something (str()).
        AppLanguage.init(this)
        NewPipe.init(NewPipeDownloader.instance)
        // NewPipeExtractor 0.27.x no longer exposes the legacy iOS-client toggle.
        ThemeSettings.init(this)
        YunoShieldPreferences.init(this)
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
        YunoDiagnostics.record(this, "app_trim_memory", "level=$level")
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            yunoImageLoader?.memoryCache?.clear()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        YunoDiagnostics.record(this, "app_low_memory")
        yunoImageLoader?.memoryCache?.clear()
    }

    // Thumbnails are in every list and the player; a short crossfade replaces pop-in.
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .crossfade(180)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.12).build() }
        .build()
        .also { yunoImageLoader = it }
}
