@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.bkktv.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import coil.ImageLoader
import coil.disk.DiskCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

enum class Overlay { None, Info, Sidebar, Settings, Audio, Subtitles, StreamInfo }

class TvState(private val ctx: Context, val store: Store, private val scope: CoroutineScope) {
    val player: ExoPlayer = ExoPlayer.Builder(ctx).build().apply {
        playWhenReady = true
        addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { this@TvState.isPlaying = isPlaying; if (isPlaying) message = null }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { paused = !playWhenReady }
            override fun onTracksChanged(tracks: Tracks) { this@TvState.tracks = tracks; rememberHeight(tracks) }
            override fun onPlayerError(error: PlaybackException) {
                // M2: a live stream paused too long falls behind the window; rejoin the live edge
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) { this@apply.seekToDefaultPosition(); this@apply.prepare() }
                else message = ctx.getString(R.string.play_error, error.errorCodeName)
            }
        })
    }

    var overlay by mutableStateOf(Overlay.None)
    var channels by mutableStateOf(emptyList<Channel>())
    var epg by mutableStateOf<Epg?>(null)
    var current by mutableStateOf<Channel?>(null)
    var favorites by mutableStateOf(emptySet<String>()) // loaded off the main thread in reload()
    var orders by mutableStateOf(emptyMap<String, List<String>>())
    var groups by mutableStateOf(emptyList<String>()) // group-title tabs after All and Favorites
    var tab by mutableIntStateOf(0) // 0 = all, 1 = favorites, 2.. = groups[tab - 2]
    var moving by mutableStateOf<String?>(null) // channel key being reordered in the sidebar
    var digits by mutableStateOf("") // channel number being typed
    var heights by mutableStateOf(emptyMap<String, Int>()) // channel key -> top video height its stream offers
    var message by mutableStateOf<String?>(null)
    var isPlaying by mutableStateOf(false)
    var paused by mutableStateOf(false)
    var tracks by mutableStateOf(Tracks.EMPTY)
    private var loadJob: Job? = null
    private var wasLive = false
    private var started = false // N2: no prepare/play while the activity is stopped
    private var digitJob: Job? = null

    /** R2-2 / R2-3: the one loader for channel logos (capped client, bounded disk cache). */
    val images: ImageLoader = ImageLoader.Builder(ctx)
        .okHttpClient { logoClient } // R4-3: process-wide client
        .diskCache { logoDiskCache(ctx) }
        .build()

    private fun category(t: Int) = when (t) { 0 -> "all"; 1 -> "fav"; else -> "g:" + groups.getOrElse(t - 2) { "" } }

    fun list(t: Int = tab) = orderedChannels(channels, favorites, orders[category(t)].orEmpty(), favoritesOnly = t == 1, group = if (t >= 2) groups.getOrNull(t - 2) else null)

    /** One BACK press: clear a typed number, else leave move mode, else close the open overlay. */
    fun back() { when { digits.isNotEmpty() -> cancelDigits(); moving != null -> moving = null; else -> overlay = Overlay.None } }
    fun canGoBack() = digits.isNotEmpty() || moving != null || overlay != Overlay.None

    /** Number keys: up to 4 digits; jumps 2 s after the last key, or at once on OK. */
    fun digit(d: Int) {
        if (digits.length >= 4) digits = ""
        digits += d
        digitJob?.cancel()
        digitJob = scope.launch { delay(2000); commitDigits() }
    }

    fun commitDigits() {
        val n = digits.toIntOrNull()
        cancelDigits()
        if (n == null) return
        val ch = channelByNumber(channels, n)
        if (ch != null) { play(ch); overlay = Overlay.Info; return }
        val text = ctx.getString(R.string.no_channel, n)
        message = text
        scope.launch { delay(2000); if (message == text) message = null }
    }

    private fun cancelDigits() { digitJob?.cancel(); digits = "" }

    /** In-memory only; [persistOrder] writes it once when move mode ends (M6). */
    fun setOrder(t: Int, keys: List<String>) { orders = orders + (category(t) to keys) }
    fun persistOrder(t: Int) { store.saveOrder(category(t), orders[category(t)].orEmpty()) }

    fun toggleFavorite(ch: Channel) {
        favorites = favorites.toggled(ch.key)
        store.saveFavorites(favorites)
    }

    fun quality(ch: Channel) = qualityOf(ch, heights)

    /** The manifest's highest supported rendition, not the current adaptive one, so the badge does not change while bitrate ramps up. */
    private fun rememberHeight(tracks: Tracks) {
        val ch = current ?: return
        var top = 0
        for (g in tracks.groups) if (g.type == C.TRACK_TYPE_VIDEO) for (i in 0 until g.length) if (g.isTrackSupported(i)) top = maxOf(top, g.getTrackFormat(i).height)
        if (top <= 0 || heights[ch.key] == top) return
        heights = heights + (ch.key to top)
        val keep = channels.mapTo(HashSet()) { it.key }
        store.saveHeights(heights.filterKeys { it in keep }) // drop channels the playlist no longer has
    }

    fun zap(delta: Int) { zapTarget(list().ifEmpty { list(0) }, current?.key, delta)?.let(::play) }

    /** M3: driven by playWhenReady. M2: after an error the player is idle, so OK/Play retries. N3: ENDED restarts too. */
    fun togglePlay() {
        val state = player.playbackState
        when {
            (state == Player.STATE_IDLE || state == Player.STATE_ENDED) && player.mediaItemCount > 0 -> {
                message = null
                if (state == Player.STATE_ENDED) player.seekToDefaultPosition()
                player.prepare(); player.play()
            }
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
    }

    /** M4: stop() frees decoders and the DRM session while hidden; playWhenReady is kept, so a user pause survives (H2). */
    fun onStop() { started = false; wasLive = player.isCurrentMediaItemLive; player.stop() }
    fun onStart() {
        started = true
        if (player.mediaItemCount == 0) return
        if (wasLive) player.seekToDefaultPosition()
        player.prepare()
    }

    fun play(ch: Channel) {
        current = ch
        store.lastChannel = ch.key
        message = null
        player.setMediaSource(mediaSource(ch))
        player.play() // sets playWhenReady only; nothing plays until prepare()
        if (started) player.prepare() // N2: otherwise onStart prepares
    }

    private fun mediaSource(ch: Channel): MediaSource {
        val ua = ch.userAgent ?: USER_AGENT
        val extra = ch.headers + listOfNotNull(ch.referrer?.let { "Referer" to it }) // e.g. url|X-Forwarded-For=...
        val headers = extra + ("User-Agent" to ua) // license requests get the same headers
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(false) // S-4: no https -> http downgrade
            .setUserAgent(ua)
            .setDefaultRequestProperties(extra)
        val factory = DefaultMediaSourceFactory(http) // S-5: http(s) only, no file/content/asset data sources
        val item = MediaItem.Builder().setUri(ch.url)
        val key = ch.licenseKey
        if (ch.licenseType?.contains("clearkey", ignoreCase = true) == true && key != null) {
            val json = clearKeyJson(key)
            if (json != null) {
                factory.setDrmSessionManagerProvider {
                    DefaultDrmSessionManager.Builder()
                        .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                        .build(LocalMediaDrmCallback(json.toByteArray()))
                }
            } else if (isUrl(key)) {
                item.setDrmConfiguration(
                    MediaItem.DrmConfiguration.Builder(C.CLEARKEY_UUID).setLicenseUri(key.trim()).setLicenseRequestHeaders(headers).build(),
                )
            }
        }
        return factory.createMediaSource(item.build())
    }

    fun reload() {
        loadJob?.cancel() // M5: the newest request wins
        message = ctx.getString(R.string.loading)
        loadJob = scope.launch {
            val (url, fav, ord) = withContext(Dispatchers.IO) { // M6: first prefs read happens off the main thread
                Triple(store.playlistUrl, store.favorites(), mapOf("all" to store.order("all"), "fav" to store.order("fav")))
            }
            favorites = fav; orders = ord
            heights = withContext(Dispatchers.IO) { store.heights() }
            if (url.isEmpty()) { message = ctx.getString(R.string.no_playlist); overlay = Overlay.Settings; return@launch }
            val pl = load { fetch(url, PLAYLIST_MAX_BYTES, PLAYLIST_TIMEOUT_MS) { parseM3u(it.reader(Charsets.UTF_8).readText()) } }
            pl.onFailure { message = ctx.getString(R.string.load_error, it.message ?: it.javaClass.simpleName); return@launch }
            val playlist = pl.getOrThrow()
            val gs = groupsOf(playlist.channels)
            orders = orders + withContext(Dispatchers.IO) { gs.associate { "g:$it" to store.order("g:$it") } }
            channels = playlist.channels
            groups = gs
            if (tab >= 2 + gs.size) tab = 0 // a reloaded playlist may have fewer groups
            message = null
            val resume = playlist.channels.firstOrNull { it.key == store.lastChannel } ?: playlist.channels.firstOrNull()
            if (resume != null && current?.key != resume.key) play(resume)
            val epgUrls = store.epgUrl.takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: playlist.epgUrls
            epg = null
            // R4-2: keep only the playlist's channels, so the EPG caps count only guide data that can be shown.
            // R5-1: built on IO inside load {}, so a huge playlist neither blocks the main thread nor crashes on OOM
            val (ids, names) = load {
                withContext(Dispatchers.IO) {
                    playlist.channels.mapNotNullTo(HashSet()) { it.tvgId?.lowercase() } to playlist.channels.mapTo(HashSet()) { it.name.trim().lowercase() }
                }
            }.getOrNull() ?: return@launch
            while (true) { // L2: the guide covers 36 h, so refresh it while the app stays open; a failed refresh keeps the old guide
                for (u in epgUrls) {
                    val now = System.currentTimeMillis()
                    val e = load { fetch(u, EPG_MAX_BYTES, EPG_TIMEOUT_MS) { parseXmltv(it, now - 3 * 3600_000L, now + 36 * 3600_000L, wantedIds = ids, wantedNames = names) } }.getOrNull()
                    if (e != null) { epg = e; break }
                }
                delay(EPG_REFRESH_MS) // cancelled with loadJob on the next reload()
            }
        }
    }

    /** runCatching that still lets a real cancellation (M5) through; fetch reports a timeout as an IOException. */
    private suspend fun <T> load(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        currentCoroutineContext().ensureActive() // R4-1: a cancelled reload never reports a failure
        Result.failure(e)
    }

    fun release() { player.release(); images.shutdown() } // R3-3
}

private var logoCache: DiskCache? = null

/**
 * R3-3: one DiskCache per process for logo_cache; Coil allows a single instance per directory, and
 * ImageLoader.shutdown() (Coil 2.7) does not close it, so a recreated TvState reuses this one.
 */
@Synchronized
private fun logoDiskCache(ctx: Context): DiskCache = logoCache
    ?: DiskCache.Builder().directory(ctx.cacheDir.resolve("logo_cache")).maxSizeBytes(LOGO_DISK_CACHE_BYTES).build().also { logoCache = it }
