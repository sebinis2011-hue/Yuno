package com.yuno

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import android.content.Context
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** A pageable list of videos (the account's home, subscriptions, history; a playlist; a channel's tab). */
@Stable
class FeedState(
    private val scope: CoroutineScope,
    /** Warm up the stream data of the first videos once a page lands (Home, Subscriptions). */
    private val prefetchTop: Int = 0,
    /**
     * Home: every refresh should bring different suggestions, as in the YouTube app. The
     * signed-in web feed returns much the same first page each time, so a refresh reads
     * on into the recommendation stream and keeps only videos not yet shown this session.
     */
    private val freshOnRefresh: Boolean = false,
    private val loader: suspend (next: String?) -> FeedPage,
) {
    var videos by mutableStateOf<List<VideoItem>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Bumped when a list that was already on screen is replaced (refresh, a new chip). First load does not. */
    var generation by mutableStateOf(0)
        private set
    /** A pull/button refresh is running (the first load shows its own spinner). */
    var refreshing by mutableStateOf(false)
        private set
    /** The category chips YouTube put over the feed's first page (Home); empty when it sent none. */
    var chips by mutableStateOf<List<FeedChip>>(emptyList())
        private set
    /** Channel Videos filters (a sort sheet plus chips). Empty on Home. */
    var filters by mutableStateOf<List<ChannelFilterGroup>>(emptyList())
        private set
    /** The chip whose feed is shown; null = the plain feed (the chip without a token, "All"). */
    var chip by mutableStateOf<FeedChip?>(null)
        private set
    /** A playlist's owner, from the first page's header. */
    var playlistOwner by mutableStateOf<String?>(null)
        private set
    /** A playlist's description, from the first page's header. Empty when YouTube sent none. */
    var playlistDescription by mutableStateOf("")
        private set
    private var next: String? = null
    private var loaded = false
    /** When the first page shown last landed (elapsedRealtime); 0 before. */
    private var landedAt = 0L
    /** Ids already put in front of the user this session (fresh-refresh feeds only). */
    private val shown = HashSet<String>()
    private var job: Job? = null
    val hasMore get() = next != null
    /** The next page's token (for a pager that pages on by itself, like Shorts over a channel's list). */
    val nextToken get() = next
    /** Not asked for yet: about to load (a list shows its spinner from the first frame, never nothing). */
    val waiting get() = !loaded
    /** Loaded, and YouTube sent no videos at all (no error either). */
    val loadedEmpty get() = loaded && !loading && error == null && videos.isEmpty()

    /**
     * Where this feed is scrolled. Lives here, not in the list on screen, so opening a video,
     * channel, playlist, or short and coming back lands on the same row.
     */
    val scroll = LazyListState()

    fun ensureLoaded() { if (!loaded && !loading) refresh() }

    /** The first page shown landed more than [ms] ago (false while nothing has). */
    fun olderThan(ms: Long) = landedAt != 0L && android.os.SystemClock.elapsedRealtime() - landedAt > ms

    /** Pull/button refresh: reloads what's shown, the chosen chip's feed included. */
    fun refresh() = load(fresh = true)

    /**
     * Shows [pick]'s feed from its first page. The plain chip ("All"), or the chip already
     * shown, goes back to the plain feed. The chips row stays as it is meanwhile.
     */
    fun selectChip(pick: FeedChip) {
        chip = if (pick.token == null || pick.title == chip?.title) null else pick
        videos = emptyList(); next = null
        generation++
        load(fresh = false)
    }

    /**
     * Loads the first page of what's chosen. The plain feed takes its chips from the answer;
     * [fresh]: a refresh of a fresh-on-refresh feed reads on to unseen videos. A chip's feed is
     * a continuation of the plain one, so its first page is the loader's page for its token.
     */
    private fun load(fresh: Boolean) {
        val replacing = videos.isNotEmpty()
        loaded = true
        loading = true
        refreshing = replacing
        error = null
        job?.cancel()
        val pick = chip
        job = scope.launch {
            val result = runCatching {
                when {
                    pick?.token != null -> loader(pick.token)
                    fresh && freshOnRefresh && shown.isNotEmpty() -> loadFresh()
                    else -> loader(null)
                }
            }
            if (!isActive) return@launch // a newer load (another chip) took over
            result
                .onSuccess {
                    videos = it.videos; next = it.next
                    if (replacing) generation++
                    landedAt = android.os.SystemClock.elapsedRealtime()
                    if (pick == null) {
                        chips = it.chips
                        if (freshOnRefresh) it.videos.forEach { v -> shown += v.id }
                    }
                    // A continuation of a chosen filter often has no chip bar. Keep the one already shown.
                    if (pick == null || it.filters.isNotEmpty()) filters = it.filters
                    it.playlistHeader?.let { header ->
                        playlistOwner = header.owner
                        playlistDescription = header.description
                    }
                    it.videos.take(prefetchTop).forEach { v -> StreamCache.prefetch(v.id) }
                }
                .onFailure { error = friendly(it) }
            loading = false
            refreshing = false
        }
    }

    fun loadMore() {
        val token = next ?: return
        if (loading) return
        loading = true
        val pick = chip
        job = scope.launch {
            val result = runCatching { loader(token) }
            if (!isActive) return@launch
            result
                .onSuccess { page ->
                    val seen = videos.mapTo(HashSet()) { it.id }
                    val added = page.videos.filter { seen.add(it.id) }
                    videos = videos + added
                    if (freshOnRefresh && pick == null) added.forEach { v -> shown += v.id }
                    next = page.next
                }
                .onFailure { error = friendly(it) }
            loading = false
        }
    }

    /**
     * Unseen videos only: reads up to [FRESH_PAGES] pages into the feed until there are
     * [FRESH_TARGET]. If YouTube has nothing new at all, falls back to the plain first page.
     */
    private suspend fun loadFresh(): FeedPage {
        val first = loader(null)
        val fresh = LinkedHashMap<String, VideoItem>()
        var token = first.next
        first.videos.filter { it.id !in shown }.forEach { fresh[it.id] = it }
        var pages = 1
        while (fresh.size < FRESH_TARGET && token != null && pages < FRESH_PAGES) {
            val page = loader(token)
            page.videos.filter { it.id !in shown }.forEach { fresh.putIfAbsent(it.id, it) }
            token = page.next
            pages++
        }
        if (fresh.isEmpty()) return first
        return FeedPage(fresh.values.toList(), token, first.chips)
    }

    fun reset() {
        job?.cancel()
        shown.clear()
        videos = emptyList(); next = null; loaded = false; loading = false; error = null
        chips = emptyList(); chip = null; landedAt = 0L
        scroll.requestScrollToItem(0)
    }

    private companion object {
        const val FRESH_TARGET = 16
        const val FRESH_PAGES = 5
    }

    private fun friendly(t: Throwable) = when (t) {
        is NotSignedInException -> str(R.string.ui_signed_out_error)
        is YouTubeRefusedException -> t.localizedMessage
        else -> t.message?.takeIf { it.startsWith("YouTube") } ?: YouTube.friendlyError(t)
    }
}

/**
 * Everything the signed-in tabs show, kept above the tab switcher so it survives tab changes.
 * Subscriptions and its channel row are read ahead in the background once Home is in
 * ([warmUp]), and the row is kept on disk ([CHANNELS_PREFS]) so it's there from the first frame
 * on the next start: both used to wait for the tab, the row a few seconds after the videos.
 */
@Stable
class LibraryData(scope: CoroutineScope, context: Context) {
    val home = FeedState(scope, prefetchTop = 2, freshOnRefresh = true) { next ->
        localRecommendations(next)
    }
    private val categories = mutableMapOf<String, FeedState>()

    /** One feed per recommendation tab. The chip with no token is [home] itself. */
    fun category(chip: FeedChip): FeedState {
        val token = chip.token ?: return home
        return categories.getOrPut(token) {
            FeedState(scope, prefetchTop = 2) { next ->
                localRecommendations(next)
            }
        }
    }

    /** [home] for the plain chip. A category only after that tab has been opened, so a swipe does not create it. */
    fun feedIfOpen(chip: FeedChip): FeedState? {
        val token = chip.token ?: return home
        return categories[token]
    }

    /** The recommendation tab left on screen, so coming back opens that one, still scrolled. */
    var homePage by mutableStateOf(0)

    /** The Library column. A playlist opened from it returns to the same spot. */
    val libraryScroll = LazyListState()
    val subscriptions = FeedState(scope, prefetchTop = 2) { InnerTube.subscriptionsFeed(it) }
    val history = FeedState(scope) { continuation ->
        if (!Account.signedIn || !YouTubeHistorySync.enabled) {
            FeedPage(WatchHistory.videos, null)
        } else {
            InnerTube.history(continuation).also { WatchHistory.mergeRemote(it.videos) }
        }
    }
    private val prefs = context.getSharedPreferences(CHANNELS_PREFS, Context.MODE_PRIVATE)
    var channels by mutableStateOf(readChannels())
        private set
    var playlists by mutableStateOf<List<PlaylistRef>>(emptyList())
        private set
    private val scope = scope
    private var channelsJob: Job? = null
    /** Subscriptions has been on screen since it was last (re)loaded. */
    private var subscriptionsShown = false

    /**
     * Home candidates are subscription uploads or uploads from locally watched channels;
     * ranking uses only on-device history. The generic guest search is only a cold-start fallback.
     */
    private suspend fun localRecommendations(continuation: String?): FeedPage {
        val history = WatchHistory.videos
        if (Account.signedIn) {
            val subscriptions = InnerTube.subscriptionsFeed(continuation)
            if (subscriptions.videos.isNotEmpty() || continuation != null) {
                return subscriptions.copy(videos = LocalRecommendationRanker.rank(subscriptions.videos, history))
            }
        }
        if (continuation == null && history.isNotEmpty()) {
            val channelIds = LocalRecommendationRanker.channelIds(history).take(4)
            val uploads = coroutineScope {
                channelIds.map { id ->
                    async { runCatching { InnerTube.channelVideos(id).videos }.getOrDefault(emptyList()) }
                }.awaitAll().flatten()
            }
            if (uploads.isNotEmpty()) {
                return FeedPage(LocalRecommendationRanker.rank(uploads, history), null)
            }
        }
        val fallback = InnerTube.guestHome(continuation)
        return fallback.copy(videos = LocalRecommendationRanker.rank(fallback.videos, history))
    }

    /** Once per session (the kept row shows meanwhile); again only after [reset]. */
    fun ensureChannels() {
        if (channelsJob != null) return
        channelsJob = scope.launch {
            runCatching { InnerTube.channels() }
                .onSuccess { channels = it; writeChannels(it) }
                .onFailure { channelsJob = null } // the next look at the tab tries again
        }
    }

    fun loadChannels() = ensureChannels()
    fun loadPlaylists() = scope.launch { runCatching { InnerTube.playlists() }.onSuccess { playlists = it } }

    /**
     * Signed in: reads Subscriptions and its channel row ahead, once Home's first page is in (so
     * it never competes with what's on screen), or after [WARM_UP_WAIT_MS] if Home isn't asked for.
     */
    suspend fun warmUp() {
        withTimeoutOrNull(WARM_UP_WAIT_MS) { snapshotFlow { home.waiting || home.loading }.first { !it } }
        if (!Account.signedIn) return
        subscriptions.ensureLoaded()
        ensureChannels()
    }

    /**
     * The Subscriptions tab is on screen. A page read ahead long ago is reloaded before it's seen,
     * and so is one whose read-ahead failed (a blip at start shouldn't greet the tab with an error).
     */
    fun showSubscriptions() {
        val failedAhead = subscriptions.error != null && subscriptions.videos.isEmpty() && !subscriptions.loading
        if (!subscriptionsShown && (failedAhead || subscriptions.olderThan(STALE_AHEAD_MS))) subscriptions.refresh()
        else subscriptions.ensureLoaded()
        subscriptionsShown = true
        ensureChannels()
    }

    fun playlistFeed(id: String) = FeedState(scope) { InnerTube.playlist(id, it) }

    fun reset() {
        home.reset(); subscriptions.reset(); history.reset()
        categories.values.forEach { it.reset() }
        categories.clear()
        homePage = 0
        libraryScroll.requestScrollToItem(0)
        channelsJob?.cancel(); channelsJob = null; subscriptionsShown = false
        channels = emptyList(); playlists = emptyList()
        prefs.edit().remove(KEY_CHANNELS).apply()
    }

    private fun readChannels(): List<ChannelRef> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_CHANNELS, null) ?: return emptyList())
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            ChannelRef(o.getString("id"), o.optString("name"), o.optString("avatar").ifBlank { null })
        }
    }.getOrElse { prefs.edit().remove(KEY_CHANNELS).apply(); emptyList() }

    private fun writeChannels(list: List<ChannelRef>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("avatar", it.avatar ?: "")) }
        prefs.edit().putString(KEY_CHANNELS, arr.toString()).apply()
    }

    private companion object {
        const val CHANNELS_PREFS = "library"
        const val KEY_CHANNELS = "channels"
        const val WARM_UP_WAIT_MS = 6_000L
        /** A Subscriptions page read ahead this long before the tab is first opened is read again. */
        const val STALE_AHEAD_MS = 10 * 60_000L
    }
}

/**
 * A list state that animates back to the top whenever [signal] changes (tapping the
 * already-selected tab). The value it was created with is ignored, so merely showing a
 * tab never scrolls it.
 */
@Composable
fun rememberScrollToTop(signal: Int, state: LazyListState = rememberLazyListState()): LazyListState {
    val initial = remember { signal }
    LaunchedEffect(signal) { if (signal != initial) state.animateScrollToItem(0) }
    return state
}

/** The narrowest a card gets in a grid: one a row on a phone, two on an open Fold, four on a landscape tablet. */
private val GridCardMin = 280.dp

/**
 * Cards a row on this window (Rail 3 grids): the page's width (right of the rail) over [GridCardMin], at most four.
 * A wide window always gets two: an upright 600–643 dp tablet (Galaxy Tab A, Lenovo Tab M8) has under 560 dp
 * right of the rail and showed one phone card stretched across it (a Threads report, 2026-11-04).
 */
@Composable
fun gridColumns(): Int {
    val wide = LocalWindowLayout.current.wide
    val width = LocalConfiguration.current.screenWidthDp.dp - if (wide) RailWidth else 0.dp
    return (width / GridCardMin).toInt().coerceIn(if (wide) 2 else 1, 4)
}

/**
 * Video cards, [columns] a row: a grid kept inside the page's LazyColumn, so headers and the
 * trailing loader stay ordinary items. One column is exactly the phone's list.
 */
fun LazyListScope.videoCards(
    videos: List<VideoItem>,
    columns: Int,
    onOpen: (VideoItem) -> Unit,
    /** A card of its own in the grid's second spot (Home's Shorts card); grids only. */
    extra: (@Composable (Modifier) -> Unit)? = null,
    /** The line under the title. Channel pages pass the artist-line secondary. */
    metaColor: Color? = null,
) {
    val videos = videos.filterNot(Dismissed::hides)
    if (columns <= 1) {
        items(videos, key = { it.id }) { video -> VideoCard(video, onClick = { onOpen(video) }, metaColor = metaColor) }
        return
    }
    val cells: List<Any> = if (extra != null && videos.isNotEmpty()) videos.take(1) + ExtraCell + videos.drop(1) else videos
    // A row keeps its first video's key (always a video), so rows already shown stay put as more load.
    items(cells.chunked(columns), key = { row -> "row-" + (row.first() as VideoItem).id }) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp)) {
            row.forEach { cell ->
                if (cell is VideoItem) VideoCard(cell, onClick = { onOpen(cell) }, modifier = Modifier.weight(1f), metaColor = metaColor)
                else extra?.invoke(Modifier.weight(1f))
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** Where [videoCards]' extra card goes among the videos. */
private object ExtraCell

/**
 * Cards taken out with "Not interested" / "Don't recommend channel" (#16), gone from every feed at once.
 * Kept for this run of the app only: the account remembers, so the next load leaves them out itself.
 */
object Dismissed {
    private val videos = mutableStateMapOf<String, Unit>()
    private val channels = mutableStateMapOf<String, Unit>()

    fun hides(video: VideoItem) = video.id in videos || (video.channelUrl?.let { it in channels } == true)

    fun hide(video: VideoItem, channel: Boolean) {
        if (channel) video.channelUrl?.let { channels[it] = Unit } else videos[video.id] = Unit
    }

    fun restore(video: VideoItem, channel: Boolean) {
        if (channel) video.channelUrl?.let(channels::remove) else videos.remove(video.id)
    }
}

/** A feed as a column of video cards with infinite scroll and designed loading/error states. */
@Composable
fun FeedList(
    feed: FeedState,
    contentPadding: PaddingValues,
    onOpen: (VideoItem) -> Unit,
    header: LazyListScope.() -> Unit = {},
    scrollToTop: Int = 0,
    pullToRefresh: Boolean = true,
    /** Collapsing header height: the refresh spinner appears just below it. */
    indicatorTop: Dp = 0.dp,
    /** A card of its own in a grid's second spot (wide windows only). */
    gridExtra: (@Composable (Modifier) -> Unit)? = null,
    /** Shared with the page so a fade can follow this list. [FeedState.scroll] when omitted. */
    listState: LazyListState? = null,
    /** When set, shown instead of [FeedState.videos] (e.g. subscriptions channel filter). */
    videos: List<VideoItem>? = null,
    /** Scrolls the list to the top when this changes (e.g. subscriptions channel pick). */
    filterScrollKey: Any? = null,
    /** Subscription channel avatars to avoid extra lookups on playlist rows. */
    channelAvatarSeed: Map<String, String?> = emptyMap(),
) {
    val listVideos = videos ?: feed.videos
    val scope = rememberCoroutineScope()
    LaunchedEffect(listVideos, channelAvatarSeed) {
        ChannelAvatars.resolve(scope, listVideos, channelAvatarSeed)
    }
    val list = rememberScrollToTop(scrollToTop, listState ?: feed.scroll)
    // A refresh or a new chip starts at the top. The first page landing does not,
    // so scrolling the skeletons is kept when the videos arrive.
    val openedAt = remember { feed.generation to filterScrollKey }
    LaunchedEffect(feed.generation, filterScrollKey) {
        if (feed.generation to filterScrollKey == openedAt) return@LaunchedEffect
        list.scrollToItem(0)
    }
    val nearEnd by remember {
        derivedStateOf {
            val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= list.layoutInfo.totalItemsCount - 4
        }
    }
    LaunchedEffect(nearEnd, listVideos.size) { if (nearEnd && listVideos.isNotEmpty()) feed.loadMore() }
    val columns = gridColumns()
    PullToRefresh(enabled = pullToRefresh, refreshing = feed.refreshing, onRefresh = feed::refresh, topPadding = indicatorTop) {
    LazyColumn(state = list, contentPadding = contentPadding) {
        header()
        videoCards(listVideos, columns, onOpen, extra = gridExtra)
        when {
            // No keys on these trailing items: a keyed loader at index 0 makes LazyColumn
            // hold it in view when videos arrive above it, landing at the bottom of the page.
            feed.error != null && listVideos.isEmpty() -> item {
                EmptyState(
                    icon = Icons.Rounded.CloudOff,
                    title = stringResource(R.string.ui_feed_error_title),
                    body = feed.error.orEmpty(),
                    action = { PillButton(stringResource(R.string.ui_try_again), { feed.refresh() }) },
                )
            }
            // One item per card, so a scroll through the placeholders stays at that spot
            // when the videos take their place. One tall item would clamp back to the top.
            feed.loading && listVideos.isEmpty() -> items(4) { FeedSkeletons(1) }
            feed.loading || feed.hasMore -> item { FeedSkeletons(1) }
        }
    }
    }
}

/**
 * Swipe down at the top to reload (replaces the old refresh button). The indicator uses
 * the theme's colors and sits just under the screen header.
 * Home does not use this — it stretches the top bar via [BarPullRefresh].
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PullToRefresh(enabled: Boolean, refreshing: Boolean, onRefresh: () -> Unit, topPadding: Dp = 0.dp, content: @Composable () -> Unit) {
    if (!enabled) { content(); return }
    val c = MaterialTheme.colorScheme
    val pull = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        state = pull,
        indicator = {
            androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(
                state = pull, isRefreshing = refreshing,
                containerColor = c.primaryContainer, color = c.onPrimaryContainer,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = topPadding),
            )
        },
    ) { content() }
}