@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.bkktv.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.drm.DefaultDrmSessionManagerProvider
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

/** The Settings sections, as kept in [TvState.settingsSection]. */
const val SEC_PLAYLIST = 0
const val SEC_CHANNELS = 1
const val SEC_GENERAL = 2
const val SEC_BACKUP = 3
const val SEC_ABOUT = 4
const val SEC_PLAYER = 5

/**
 * What the app opens when no playlist is on: Settings on its Playlist section, where one is added, but only over the
 * plain picture (not over a playlist page or the add steps the user is in), and never past a locked Settings (S7-2).
 * Null keeps the overlay as it is.
 */
fun overlayForEmptyPlaylist(current: Overlay, settingsLocked: Boolean): Overlay? =
    if (current != Overlay.None || settingsLocked) null else Overlay.Settings

enum class Overlay { None, Info, Sidebar, Settings, Audio, Subtitles, StreamInfo, Guide, Search, ChannelMenu, Hidden, Pin, Sleep, PlaylistPage, AddPlaylist, Reminder, More, Aspect, Url, Quality }

/** Playlists that can be saved; each one that is on is fetched and held in memory, one after another (S8-2). */
const val MAX_PLAYLISTS = 10

/** When every playlist fails to load, the next try comes after this, then twice as long each time up to the max. */
const val LOAD_RETRY_FIRST_MS = 10_000L
const val LOAD_RETRY_MAX_MS = 2 * 60_000L

/** [TvState.returnRow] for the "Add playlist" row. */
const val ADD_ROW = -1

/** What [Overlay.Url] edits on the playlist [TvState.pageId]. */
enum class EditField { Url, Epg, Name }

enum class PinMode { Verify, New, Confirm }

class TvState(private val ctx: Context, val store: Store, private val scope: CoroutineScope) {
    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            this@TvState.isPlaying = isPlaying
            val now = SystemClock.elapsedRealtime()
            if (isPlaying) { message = null; failed = false; playingSince = now } // Q6-5: also a recovery via onStart
            else if (playingSince > 0) { lastRunMs = now - playingSince; playingSince = 0 } // Q6-7: a stall ends the run
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { paused = !playWhenReady }
        override fun onRenderedFirstFrame() { frameShown = true }
        override fun onTracksChanged(tracks: Tracks) { this@TvState.tracks = tracks; rememberHeight(tracks); videoFps = selectedFps(tracks) }
        override fun onPlayerError(error: PlaybackException) {
            // M2: a live stream paused too long falls behind the window; rejoin the live edge
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) { player.seekToDefaultPosition(); player.prepare() }
            else onError(error)
        }
    }

    private fun newPlayer() = buildPlayer(ctx, store.decoder, store.buffer).apply { playWhenReady = true; addListener(listener) }

    /** Swapped for a new one when the decoder or buffer setting changes ([rebuildPlayer]); the video view follows it. */
    var player: ExoPlayer by mutableStateOf(newPlayer())
        private set
    var videoFps by mutableStateOf(0f) // frame rate of the playing video, 0 when the stream does not say (for AFR)
    var decoderMode by mutableIntStateOf(store.decoder)
        private set
    var bufferMode by mutableIntStateOf(store.buffer)
        private set
    var afr by mutableStateOf(store.afr)

    fun setDecoder(mode: Int) { if (mode != decoderMode) { decoderMode = mode; store.decoder = mode; rebuildPlayer() } }
    fun setBuffer(mode: Int) { if (mode != bufferMode) { bufferMode = mode; store.buffer = mode; rebuildPlayer() } }
    fun toggleAfr() { afr = !afr; store.afr = afr }

    /** A new player with the current settings, carrying on with the channel, the track choices and a user pause. */
    private fun rebuildPlayer() {
        val old = player
        val params = old.trackSelectionParameters
        val playOn = old.playWhenReady
        old.release()
        tracks = Tracks.EMPTY
        player = newPlayer().apply { trackSelectionParameters = params; playWhenReady = playOn }
        current?.let { retryJob?.cancel(); attempts = 0; startPlayback(it) }
    }

    var overlay by mutableStateOf(Overlay.None)
    var channels by mutableStateOf(emptyList<Channel>())
    var epg by mutableStateOf<Epg?>(null)
    var current by mutableStateOf<Channel?>(null)
    var previous by mutableStateOf<Channel?>(null) // the channel before [current], for the last-channel key
    var favorites by mutableStateOf(emptySet<String>()) // loaded off the main thread in reload()
    var orders by mutableStateOf(emptyMap<String, List<String>>())
    var groups by mutableStateOf(emptyList<String>()) // group-title tabs after All, Favorites and Recent
    var tab by mutableIntStateOf(TAB_ALL) // TAB_ALL, TAB_FAV, TAB_RECENT, then shownGroups()[tab - TAB_GROUPS]
    var recent by mutableStateOf(emptyList<String>()) // channel keys, newest first
    var hidden by mutableStateOf(emptySet<String>()) // channel keys left out of every list
    var hiddenGroups by mutableStateOf(emptySet<String>())
    var menuChannel by mutableStateOf<Channel?>(null) // the channel the long-press menu is for
    var settingsSection by mutableIntStateOf(0) // the Settings section last open, kept across its sub-screens
    // S7-3: the phone page and its QR code (which holds the token) are up only after "Phone input" is picked, so a
    // guest looking at an open Settings screen does not get the playlist logins; cleared when Settings closes
    var phoneQr by mutableStateOf(false)
    var aspects by mutableStateOf(emptyMap<String, Int>()) // channel key -> picture fit, when not ASPECT_FIT

    fun aspectOf(ch: Channel?) = ch?.let { aspects[it.key] } ?: ASPECT_FIT

    fun setAspect(ch: Channel, mode: Int) {
        aspects = if (mode == ASPECT_FIT) aspects - ch.key else aspects + (ch.key to mode)
        store.saveAspects(aspects)
        recordIds()
    }

    fun backupText() = encodeBackup(store.exportAll())

    /**
     * Applies a backup: every preference but the PIN is replaced, then the app reloads as if just started. With a PIN
     * set it is asked for first (S7-1: a backup can unlock groups and unhide channels). False if not a backup.
     */
    fun restoreBackup(text: String): Boolean {
        val m = decodeBackup(text) ?: return false
        requirePin {
            store.importAll(m)
            dnsMode = store.dnsMode; AppDns.mode = dnsMode
            afr = store.afr
            if (store.decoder != decoderMode || store.buffer != bufferMode) { decoderMode = store.decoder; bufferMode = store.buffer; rebuildPlayer() }
            unlocked = false; pinVersion++
            resetState() // closes Settings
            reload()
        }
        return true
    }
    var dnsMode by mutableIntStateOf(store.dnsMode.also { AppDns.mode = it })

    /** versionName and versionCode of the installed app. */
    fun appVersion(): Pair<String, Long> {
        val i = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        @Suppress("DEPRECATION") val code = if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong()
        return i.versionName.orEmpty() to code
    }

    fun updateFile() = java.io.File(java.io.File(ctx.cacheDir, "update"), "bkktv-update.apk")

    /** Hands [apk] to the system installer; false (and the permission screen opened) when installs are not allowed yet. */
    fun installApk(apk: java.io.File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            val i = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
            runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return false
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".updates", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return true
    }

    fun setDns(mode: Int) {
        dnsMode = mode; store.dnsMode = mode; AppDns.mode = mode
        scope.launch(Dispatchers.IO) { dropConnections() }
    }
    var profiles by mutableStateOf(emptyList<Profile>()) // saved playlists that have a link, on or off
    var playlistStatus by mutableStateOf(emptyMap<Int, Result<Int>>()) // last load of each playlist that is on: channels, or the error
    var epgLeftOut by mutableStateOf(emptySet<Int>()) // playlists whose guide links did not fit in EPG_MAX_URLS
    private var parts by mutableStateOf(emptyMap<Int, Playlist>()) // the playlists on screen, in order, keys from fromSource
    private var playlistGen = 0 // bumped by reload(), so a background refresh from before it is dropped
    var lockedGroups by mutableStateOf(emptySet<String>()) // groups that need the PIN
    var unlocked by mutableStateOf(false) // the PIN was given since the app was last in the foreground
    var pinMode by mutableStateOf(PinMode.Verify)
    var pinVersion by mutableIntStateOf(0) // bumped when the PIN or the Settings lock changes, so Settings re-reads them
    private var pinAction: (() -> Unit)? = null
    private var newPin = ""
    private var pinFails = 0
    private var pinBlockedUntil = 0L
    var sleepAt by mutableLongStateOf(0L) // wall-clock time the sleep timer stops playback; 0 = off
    private var sleepJob: Job? = null
    var reminders by mutableStateOf(emptyList<Reminder>())
    var dueReminder by mutableStateOf<Reminder?>(null)
    private var reminderJob: Job? = null
    var moving by mutableStateOf<String?>(null) // channel key being reordered in the sidebar
    var digits by mutableStateOf("") // channel number being typed
    private var channelIds = emptyMap<String, ChannelId>() // tvg-id and name of each saved key, see carryOverKeys
    var heights by mutableStateOf(emptyMap<String, Int>()) // channel key -> top video height its stream offers
    var message by mutableStateOf<String?>(null)
    var isPlaying by mutableStateOf(false)
    var paused by mutableStateOf(false)
    var frameShown by mutableStateOf(false) // the current channel has drawn a picture since it was picked
    var failed by mutableStateOf(false) // gave up after an error: the Play/Pause button shows Play, as the error message says
    var tracks by mutableStateOf(Tracks.EMPTY)
    private var loadJob: Job? = null
    private var epgJob: Job? = null
    private var epgKey: Triple<List<String>, Set<String>, Set<String>>? = null // urls and filter sets the EPG loop uses
    private var epgGen = 0 // bumped by reload(), so a startEpg() from before it cannot install a stale loop
    private var wasLive = false
    private var started = false // N2: no prepare/play while the activity is stopped
    private var digitJob: Job? = null
    private var retryJob: Job? = null
    private var attempts = 0 // automatic reconnects since the stream last played for a while
    private var playingSince = 0L // when the current unbroken run of playing started; 0 while not playing
    private var lastRunMs = 0L // how long the last run lasted, for an error that follows a stall
    private var refreshJob: Job? = null
    private var playlistAt = 0L // elapsedRealtime of the last good playlist fetch; counts deep sleep too

    /** Phone input (QR code) is offered only on TVs, where typing a URL with the remote is the problem. */
    val isTv = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    var remoteUrl by mutableStateOf<String?>(null)
    private var remote: RemoteInput? = null

    /** R2-2 / R2-3: the one loader for channel logos (capped client, bounded disk cache). */
    val images: ImageLoader = ImageLoader.Builder(ctx)
        .okHttpClient { logoClient } // R4-3: process-wide client
        .diskCache { logoDiskCache(ctx) }
        .build()

    private fun category(t: Int) = when (t) {
        TAB_ALL -> "all"; TAB_FAV -> "fav"; TAB_RECENT -> "recent"; else -> "g:" + shownGroups().getOrElse(t - TAB_GROUPS) { "" }
    }

    /** Group tabs: the playlist's groups less the hidden ones. */
    fun shownGroups() = groups.filter { it !in hiddenGroups }

    /** Every channel that is not hidden, in playlist order. */
    fun visible() = visibleChannels(channels, hidden, hiddenGroups)

    fun list(t: Int = tab): List<Channel> {
        val v = visible()
        return if (t == TAB_RECENT) recentChannels(v, recent)
        else orderedChannels(v, favorites, orders[category(t)].orEmpty(), favoritesOnly = t == TAB_FAV, group = if (t >= TAB_GROUPS) shownGroups().getOrNull(t - TAB_GROUPS) else null)
    }

    /** One BACK press: clear a typed number, else leave move mode, else close the open overlay (a sub-screen goes back to its parent). */
    fun back() {
        when {
            digits.isNotEmpty() -> cancelDigits()
            moving != null -> moving = null
            overlay == Overlay.ChannelMenu -> overlay = Overlay.Sidebar
            overlay == Overlay.Url -> closeEdit()
            overlay == Overlay.PlaylistPage -> closePlaylistPage()
            overlay == Overlay.AddPlaylist -> if (addStep > 0) addStep -= 1 else closeAddPlaylist()
            overlay == Overlay.Hidden -> overlay = Overlay.Settings
            overlay == Overlay.Pin -> { pinAction = null; newPin = ""; overlay = if (pinMode == PinMode.Verify) Overlay.None else Overlay.Settings }
            overlay == Overlay.Reminder -> dismissReminder()
            else -> overlay = Overlay.None
        }
    }

    fun hide(ch: Channel) { hidden = hidden + ch.key; store.saveHidden(hidden); recordIds() }
    fun unhide(key: String) { hidden = hidden - key; store.saveHidden(hidden); recordIds() }
    // group tab indices shift when a group is hidden or shown, so go back to All
    fun hideGroup(g: String) { hiddenGroups = hiddenGroups + g; store.saveHiddenGroups(hiddenGroups); if (tab >= TAB_GROUPS) tab = TAB_ALL }
    fun unhideGroup(g: String) { hiddenGroups = hiddenGroups - g; store.saveHiddenGroups(hiddenGroups); if (tab >= TAB_GROUPS) tab = TAB_ALL }

    fun isLocked(ch: Channel) = ch.group != null && ch.group in lockedGroups && store.hasPin

    /** Runs [action] now if no PIN is set or it was given already, else after the PIN dialog. */
    fun requirePin(action: () -> Unit) {
        if (!store.hasPin || unlocked) { action(); return }
        pinMode = PinMode.Verify; pinAction = action; overlay = Overlay.Pin
    }

    var pageId by mutableIntStateOf(-1) // the playlist Overlay.PlaylistPage shows
        private set
    var editField = EditField.Url // what Overlay.Url edits on that playlist
        private set
    var addStep by mutableIntStateOf(0) // 0 link, 1 check, 2 name, in Overlay.AddPlaylist
    var returnRow: Int? = null // the playlist row (or ADD_ROW) Settings focuses when it comes back from a sub-screen
    var returnField: EditField? = null // the row the playlist page focuses when it comes back from the text dialog
    fun openPlaylist(id: Int) { pageId = id; overlay = Overlay.PlaylistPage }
    fun startAddPlaylist() { addStep = 0; overlay = Overlay.AddPlaylist }
    fun edit(field: EditField) { editField = field; overlay = Overlay.Url }
    fun closeEdit() { returnField = editField; overlay = Overlay.PlaylistPage }
    fun closePlaylistPage() { returnRow = pageId; overlay = Overlay.Settings }
    fun closeAddPlaylist() { returnRow = ADD_ROW; overlay = Overlay.Settings }

    fun openSettings() { if (store.lockSettings) requirePin { overlay = Overlay.Settings } else overlay = Overlay.Settings }

    /** Set or change the PIN; changing needs the current one first. */
    fun startNewPin() { requirePin { newPin = ""; pinMode = PinMode.New; overlay = Overlay.Pin } }
    fun removePin() { requirePin { store.setPin(null); pinVersion++; overlay = Overlay.Settings } }
    fun toggleLockSettings() { requirePin { store.lockSettings = !store.lockSettings; pinVersion++; overlay = Overlay.Settings } }

    /** A finished 4-digit entry; returns an error message id, or null when the dialog moves on. */
    fun submitPin(pin: String): Int? {
        val now = SystemClock.elapsedRealtime()
        return when (pinMode) {
            PinMode.Verify -> when {
                now < pinBlockedUntil -> R.string.pin_wait
                store.checkPin(pin) -> {
                    pinFails = 0; unlocked = true
                    val a = pinAction; pinAction = null
                    overlay = Overlay.None
                    a?.invoke()
                    null
                }
                else -> { if (++pinFails >= 5) { pinFails = 0; pinBlockedUntil = now + 30_000 }; R.string.pin_wrong } // a guessing child waits
            }
            PinMode.New -> { newPin = pin; pinMode = PinMode.Confirm; null }
            PinMode.Confirm -> if (pin == newPin) {
                store.setPin(pin); newPin = ""; unlocked = true; pinVersion++; overlay = Overlay.Settings; null
            } else { newPin = ""; pinMode = PinMode.New; R.string.pin_mismatch }
        }
    }

    fun toggleGroupLock(g: String) {
        if (!store.hasPin) { overlay = Overlay.Sidebar; message = ctx.getString(R.string.pin_first); scope.launch { delay(3000); message = null }; return }
        requirePin {
            lockedGroups = if (g in lockedGroups) lockedGroups - g else lockedGroups + g
            store.saveLockedGroups(lockedGroups)
            overlay = Overlay.Sidebar
        }
    }

    /** Stops playback after [minutes]; 0 turns the timer off. */
    fun setSleep(minutes: Int) {
        sleepJob?.cancel()
        if (minutes <= 0) { sleepAt = 0; return }
        sleepAt = System.currentTimeMillis() + minutes * 60_000L
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            sleepAt = 0
            player.pause()
            message = ctx.getString(R.string.sleep_done)
        }
    }

    fun hasReminder(ch: Channel, p: Programme) = reminders.any { it.key == ch.key && it.start == p.start }

    /** Adds or removes a reminder for [p]; true when there is one now. */
    fun toggleReminder(ch: Channel, p: Programme): Boolean {
        reminders = toggledReminder(reminders, Reminder(ch.key, p.start, p.title, "${ch.number}  ${ch.name}"))
        store.saveReminders(reminders)
        recordIds()
        return hasReminder(ch, p)
    }

    /** Checks every 15 s while the app runs; a reminder that comes due opens [Overlay.Reminder] over whatever is on. */
    private fun startReminders() {
        if (reminderJob?.isActive == true) return
        reminderJob = scope.launch { while (true) { checkReminders(); delay(15_000) } }
    }

    private fun checkReminders() {
        val now = System.currentTimeMillis()
        val live = liveReminders(reminders, now)
        if (live.size != reminders.size) { reminders = live; store.saveReminders(live) }
        if (!started || dueReminder != null || overlay == Overlay.Pin) return
        val r = dueReminders(reminders, now).firstOrNull() ?: return
        reminders = reminders - r
        store.saveReminders(reminders)
        dueReminder = r
        overlay = Overlay.Reminder
    }

    fun watchReminder() {
        val r = dueReminder ?: return
        dueReminder = null
        overlay = Overlay.None
        channels.firstOrNull { it.key == r.key }?.let { play(it) }
    }

    fun dismissReminder() { dueReminder = null; if (overlay == Overlay.Reminder) overlay = Overlay.None }

    /** Plays [ch] from a list or a dialog: the overlay closes first, so a PIN dialog [play] may open stays up. */
    fun playFrom(ch: Channel) { overlay = Overlay.None; play(ch) }

    /**
     * A playlist's name on screen: the one given, else its host, else "Playlist n"; two unnamed playlists on the same
     * host read "Playlist 2 · host", so they can be told apart.
     */
    fun playlistName(id: Int): String {
        val i = profiles.indexOfFirst { it.id == id }
        profiles.getOrNull(i)?.name?.takeIf { it.isNotEmpty() }?.let { return it }
        val numbered = ctx.getString(R.string.playlist_n, maxOf(i, 0) + 1)
        val host = hostOf(store.playlistUrlOf(id)).ifEmpty { return numbered }
        val shared = profiles.count { it.name.isEmpty() && hostOf(store.playlistUrlOf(it.id)) == host } > 1
        return if (shared) "$numbered · $host" else host
    }

    /** A group's name on screen; with several playlists on, the playlist's name comes first. */
    fun groupLabel(g: String) = formatGroupLabel(g, parts.size > 1, ::playlistName)

    /** The playlist a channel key comes from, for lists that mix playlists; null with one playlist on. */
    fun keyCaption(key: String): String? = if (parts.size > 1) playlistName(sourceOf(key)) else null

    /** The playlist a group comes from, as a small line under its name in the rail; null with one playlist on. */
    fun groupCaption(g: String): String? = if (parts.size > 1) playlistName(sourceOf(g)) else null

    private fun saveProfile(pr: Profile) { profiles = profiles.map { if (it.id == pr.id) pr else it }; store.saveProfiles(profiles) }

    fun setPlaylistOn(id: Int, on: Boolean) { profiles.firstOrNull { it.id == id }?.let { saveProfile(it.copy(enabled = on)); reload() } }
    fun renamePlaylist(id: Int, name: String) { profiles.firstOrNull { it.id == id }?.let { saveProfile(it.copy(name = name.trim())) } }
    fun setPlaylistUrl(id: Int, url: String) { store.setPlaylistUrl(id, url); reload() }
    fun setEpgUrl(id: Int, url: String) { store.setEpgUrl(id, url); reload() }

    /** Saves a new playlist (already checked by the add steps), on, and loads it with the others. */
    fun addPlaylist(url: String, name: String, epg: String = "") {
        if (profiles.size >= MAX_PLAYLISTS || profiles.any { store.playlistUrlOf(it.id) == url.trim() }) return
        val id = nextProfileId(store.profiles() + profiles)
        store.setPlaylistUrl(id, url)
        if (epg.isNotBlank()) store.setEpgUrl(id, epg)
        profiles = profiles + Profile(id, name.trim())
        store.saveProfiles(profiles)
        reload()
    }

    /** Removes a playlist with its urls and its channels' favorites, order, hidden entries and group locks. */
    fun deletePlaylist(id: Int) {
        profiles = profiles.filter { it.id != id }
        store.saveProfiles(profiles)
        store.deleteProfileData(id)
        val mine: (String) -> Boolean = { sourceOf(it) == id }
        favorites = favorites.filterNotTo(HashSet(), mine); store.saveFavorites(favorites)
        recent = recent.filterNot(mine); store.saveRecent(recent)
        hidden = hidden.filterNotTo(HashSet(), mine); store.saveHidden(hidden)
        hiddenGroups = hiddenGroups.filterNotTo(HashSet(), mine); store.saveHiddenGroups(hiddenGroups)
        lockedGroups = lockedGroups.filterNotTo(HashSet(), mine); store.saveLockedGroups(lockedGroups)
        orders.keys.filter { it.startsWith("g:") && mine(it.removePrefix("g:")) }.forEach { store.saveOrder(it, emptyList()) }
        orders = orders.filterKeys { !(it.startsWith("g:") && mine(it.removePrefix("g:"))) }
            .mapValues { (c, l) -> l.filterNot(mine).also { if (it != l) store.saveOrder(c, it) } }
        // Q8-5: a playlist added later may get this id again, so nothing of this one may be left for it
        heights = heights.filterKeys { !mine(it) }; store.saveHeights(heights)
        aspects = aspects.filterKeys { !mine(it) }; store.saveAspects(aspects)
        reminders = reminders.filterNot { mine(it.key) }; store.saveReminders(reminders)
        channelIds = channelIds.filterKeys { !mine(it) }; store.saveChannelIds(channelIds)
        if (mine(store.lastChannel)) store.lastChannel = ""
        reload()
    }

    /** Fetches [url] as the add steps' check: the number of channels in it, or why it cannot be used. */
    suspend fun probePlaylist(url: String): Result<Int> = load { fetchPlaylist(url).channels.size }

    /** Back to nothing playing, as on a fresh start (a restore, or the last playlist turned off). */
    private fun resetState() {
        retryJob?.cancel(); attempts = 0
        current = null; previous = null; epg = null
        channels = emptyList(); groups = emptyList(); tab = TAB_ALL
        player.stop(); player.clearMediaItems()
        message = null; failed = false; frameShown = false
        overlay = Overlay.None
    }

    /** Android 10+ starts an activity from the boot broadcast only with "Display over other apps". */
    fun needsOverlayPermission() = Build.VERSION.SDK_INT >= 29 && !android.provider.Settings.canDrawOverlays(ctx)

    fun askOverlayPermission() {
        if (!needsOverlayPermission()) return
        val i = Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) } // many TVs have no such screen; the hint under the switch stays then
    }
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
        if (ch != null) { overlay = Overlay.Info; play(ch); return } // Info first: a locked channel replaces it with the PIN dialog
        if (n == 0 && playPrevious()) return // a lone 0 is "last channel" unless the playlist has a channel 0
        val text = ctx.getString(R.string.no_channel, n)
        message = text
        scope.launch { delay(2000); if (message == text) message = null }
    }

    private fun cancelDigits() { digitJob?.cancel(); digits = "" }

    /** Swaps to the channel watched before this one; false when there is none yet. */
    fun playPrevious(): Boolean {
        val p = previous ?: return false
        overlay = Overlay.Info; play(p)
        return true
    }

    /** In-memory only; [persistOrder] writes it once when move mode ends (M6). */
    fun setOrder(t: Int, keys: List<String>) { orders = orders + (category(t) to keys) }
    fun persistOrder(t: Int) { store.saveOrder(category(t), orders[category(t)].orEmpty()); recordIds() }

    fun toggleFavorite(ch: Channel) {
        favorites = favorites.toggled(ch.key)
        store.saveFavorites(favorites)
        recordIds()
    }

    fun quality(ch: Channel) = qualityOf(ch, heights)

    /** Frame rate of the selected video track, 0 when the stream does not give one (most plain TS streams). */
    private fun selectedFps(tracks: Tracks): Float {
        for (g in tracks.groups) if (g.type == C.TRACK_TYPE_VIDEO && g.isSelected) for (i in 0 until g.length) {
            if (g.isTrackSelected(i)) return g.getTrackFormat(i).frameRate.coerceAtLeast(0f)
        }
        return 0f
    }

    /** The manifest's highest supported rendition, not the current adaptive one, so the badge does not change while bitrate ramps up. */
    private fun rememberHeight(tracks: Tracks) {
        val ch = current ?: return
        var top = 0
        for (g in tracks.groups) if (g.type == C.TRACK_TYPE_VIDEO) for (i in 0 until g.length) if (g.isTrackSupported(i)) top = maxOf(top, g.getTrackFormat(i).height)
        if (top <= 0 || heights[ch.key] == top) return
        heights = heights + (ch.key to top)
        val keep = channels.mapTo(HashSet()) { it.key }
        store.saveHeights(heights.filterKeys { it in keep }) // drop channels the playlist no longer has
        recordIds()
    }

    // the Recent tab reorders on every zap, so up/down there walks the full list instead
    fun zap(delta: Int) { zapTarget((if (tab == TAB_RECENT) list(TAB_ALL) else list()).ifEmpty { list(TAB_ALL) }, current?.key, delta)?.let { play(it) } }

    /** M3: driven by playWhenReady. M2: after an error the player is idle, so OK/Play retries. N3: ENDED restarts too. */
    fun togglePlay() {
        val state = player.playbackState
        when {
            (state == Player.STATE_IDLE || state == Player.STATE_ENDED) && player.mediaItemCount > 0 -> {
                message = null; failed = false
                retryJob?.cancel(); attempts = 0
                if (state == Player.STATE_ENDED) player.seekToDefaultPosition()
                player.prepare(); player.play()
            }
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
    }

    /** M4: stop() frees decoders and the DRM session while hidden; playWhenReady is kept, so a user pause survives (H2). */
    fun onStop() { unlocked = false; started = false; retryJob?.cancel(); stopRemote(); wasLive = player.isCurrentMediaItemLive; player.stop() }
    fun onStart() {
        started = true
        if (overlay == Overlay.Settings && phoneQr) startRemote()
        if (playlistStale()) refreshPlaylist() // e.g. the TV slept overnight and the stream tokens expired
        if (player.mediaItemCount == 0) return
        if (wasLive) player.seekToDefaultPosition()
        player.prepare()
    }

    fun play(ch: Channel, keepPrevious: Boolean = false) {
        if (isLocked(ch) && !unlocked) { requirePin { play(ch, keepPrevious) }; return }
        if (!keepPrevious) current?.let { if (it.key != ch.key) previous = it }
        retryJob?.cancel(); attempts = 0
        message = null
        recent = pushRecent(recent, ch.key); store.saveRecent(recent)
        startPlayback(ch)
    }

    private fun startPlayback(ch: Channel) {
        failed = false
        if (ch.key != current?.key) {
            frameShown = false // a retry of the same channel keeps its last picture
            // a resolution picked by hand lasts only for its channel
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
        }
        current = ch
        store.lastChannel = ch.key
        recordIds()
        player.setMediaSource(mediaSource(ch))
        player.play() // sets playWhenReady only; nothing plays until prepare()
        if (started) player.prepare() // N2: otherwise onStart prepares
    }

    /**
     * A dropped stream reconnects by itself, waiting longer each time (retryDelayMs). An HTTP error status often means
     * the token in the url expired, so the playlist is fetched again first and the retry uses the channel's new url.
     */
    private fun onError(error: PlaybackException) {
        retryJob?.cancel()
        val now = SystemClock.elapsedRealtime()
        // it played a while without a break: a new outage, not the same one
        attempts = attemptsAfterError(attempts, if (playingSince > 0) now - playingSince else lastRunMs)
        playingSince = 0; lastRunMs = 0
        val wait = if (started && isRetryable(error.errorCode)) retryDelayMs(attempts + 1) else null
        if (wait == null) { failed = true; message = ctx.getString(R.string.play_error, error.errorCodeName); return }
        attempts++
        message = ctx.getString(R.string.reconnecting, attempts, RETRY_ATTEMPTS)
        val badStatus = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        retryJob = scope.launch {
            delay(wait)
            if (badStatus && SystemClock.elapsedRealtime() - playlistAt > 60_000) refreshPlaylist()?.join() // at most once a minute
            current?.let(::startPlayback)
        }
    }

    private fun mediaSource(ch: Channel): MediaSource {
        val ua = ch.userAgent ?: USER_AGENT
        val extra = ch.headers + listOfNotNull(ch.referrer?.let { "Referer" to it }) // e.g. url|X-Forwarded-For=...
        val headers = extra + ("User-Agent" to ua)
        // S6-8: url|Header= values are meant for the stream host; another license host gets only User-Agent and Referer
        val licenseHeaders = if (sameHost(ch.licenseKey.orEmpty(), ch.url)) headers
            else listOfNotNull(ch.referrer?.let { "Referer" to it }).toMap() + ("User-Agent" to ua)
        // netClient: AppDns, and no cross-protocol redirects (S-4: no https -> http downgrade)
        val http = OkHttpDataSource.Factory(netClient)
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
                factory.setDrmSessionManagerProvider(DefaultDrmSessionManagerProvider().apply { setDrmHttpDataSourceFactory(http) }) // license over the same DNS
                item.setDrmConfiguration(
                    MediaItem.DrmConfiguration.Builder(C.CLEARKEY_UUID).setLicenseUri(key.trim()).setLicenseRequestHeaders(licenseHeaders).build(),
                )
            }
        }
        return factory.createMediaSource(item.build())
    }

    fun reload() {
        loadJob?.cancel() // M5: the newest request wins
        refreshJob?.cancel()
        epgJob?.cancel(); epgKey = null; epgGen++
        retryJob?.cancel(); attempts = 0 // Q6-9: a pending retry would replay the old channel during the load
        message = ctx.getString(R.string.loading)
        val gen = ++playlistGen
        loadJob = scope.launch {
            val (fav, ord) = withContext(Dispatchers.IO) { // M6: first prefs read happens off the main thread
                store.migrateToMerged()
                store.favorites() to mapOf("all" to store.order("all"), "fav" to store.order("fav"))
            }
            favorites = fav; orders = ord
            heights = withContext(Dispatchers.IO) { store.heights() }
            channelIds = withContext(Dispatchers.IO) { store.channelIds() }
            val (rc, hd, hg) = withContext(Dispatchers.IO) { Triple(store.recent(), store.hidden(), store.hiddenGroups()) }
            recent = rc; hidden = hd; hiddenGroups = hg
            val (lg, rm, pf) = withContext(Dispatchers.IO) { Triple(store.lockedGroups(), store.reminders(), store.profiles()) }
            lockedGroups = lg; reminders = rm
            profiles = withContext(Dispatchers.IO) { pf.filter { store.playlistUrlOf(it.id).isNotEmpty() } }
            aspects = withContext(Dispatchers.IO) { store.aspects() }
            startReminders()
            val on = onPlaylists()
            if (on.isEmpty()) {
                parts = emptyMap(); playlistStatus = emptyMap()
                if (channels.isNotEmpty()) { val o = overlay; resetState(); overlay = o } // the last playlist was turned off or deleted
                message = ctx.getString(R.string.no_playlist)
                // Settings on its Playlist section, where a playlist is added; S7-2: never past a Settings lock
                overlayForEmptyPlaylist(overlay, store.lockSettings && !unlocked)?.let { settingsSection = SEC_PLAYLIST; overlay = it }
                return@launch
            }
            var ok = emptyList<Pair<Int, Playlist>>()
            var wait = LOAD_RETRY_FIRST_MS
            while (true) {
                val results = ArrayList<Pair<Int, Result<Playlist>>>() // S8-2: one at a time, so only one file is parsed at once
                for (pr in on) { results += pr.id to load { fetchPlaylist(store.playlistUrlOf(pr.id)) }; if (gen != playlistGen) return@launch }
                playlistStatus = results.associate { (id, r) -> id to r.map { it.channels.size } }
                ok = results.mapNotNull { (id, r) -> r.getOrNull()?.let { id to fromSource(id, it) } }
                if (ok.isNotEmpty()) break
                // Q8-3: nothing of the old list stays (it may hold a playlist just turned off or deleted)
                parts = emptyMap()
                if (channels.isNotEmpty()) { val o = overlay; resetState(); overlay = o }
                // every one failed, e.g. a TV that opens the app as it starts, before its network is up: try again by
                // itself, a little later each time; a reload() (Settings, a restore) cancels this
                val e = results.first().second.exceptionOrNull()
                message = ctx.getString(R.string.load_error_retry, e?.message ?: e?.javaClass?.simpleName.orEmpty(), (wait / 1000).toInt())
                delay(wait)
                wait = minOf(wait * 2, LOAD_RETRY_MAX_MS)
                message = ctx.getString(R.string.loading)
            }
            parts = LinkedHashMap(ok.toMap())
            val playlist = mergePlaylists(ok.map { it.second })
            playlistAt = SystemClock.elapsedRealtime()
            applyPlaylist(playlist, remap = false)
            message = null
            val last = store.lastChannel
            val resume = playlist.channels.firstOrNull { it.key == last } ?: playlist.channels.firstOrNull()
            // != also catches a changed url or header on the same key; Q6-4: the same channel under a new url is not a zap
            if (resume != null && current != resume) play(resume, keepPrevious = current?.let { sameChannel(playlist.channels, it) } == resume)
            // Q8-4: the last channel's playlist did not load this time (e.g. no network yet at boot): keep it for next time
            if (last.isNotEmpty() && sourceOf(last) !in parts && resume?.key != last) store.lastChannel = last
            launch { // cancelled with loadJob; checks often so a refresh due during deep sleep runs soon after waking
                while (true) {
                    // Q8-4: a playlist that failed is tried again within minutes, not at the next 2-hour refresh
                    delay(if (missingPlaylists()) 2 * 60_000L else 10 * 60_000L)
                    if (playlistStale() || missingPlaylists()) refreshPlaylist()?.join()
                }
            }
            epg = null
            startEpg(playlist)
        }
    }

    /**
     * Runs the EPG loop for [playlist], or keeps the running one when neither the EPG urls nor the channels it filters
     * by have changed. Q6-10: a playlist refresh calls it too, so added channels get a guide.
     */
    private fun startEpg(playlist: Playlist) {
        // each playlist's own guide link, else the ones its file names (url-tvg); every playlist gets its first link
        // before any gets a second, and one that gets none says so on its page
        val per = parts.map { (id, pl) -> id to (store.epgUrlOf(id).takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: pl.epgUrls) }
        val urls = epgUrlsFor(per.map { it.second }, EPG_MAX_URLS)
        epgLeftOut = per.filter { (_, l) -> l.isNotEmpty() && l.none { it in urls } }.mapTo(HashSet()) { it.first }
        val gen = epgGen
        scope.launch {
            // R4-2: keep only the playlist's channels, so the EPG caps count only guide data that can be shown.
            // R5-1: built on IO inside load {}, so a huge playlist neither blocks the main thread nor crashes on OOM
            val (ids, names) = load {
                withContext(Dispatchers.IO) {
                    playlist.channels.mapNotNullTo(HashSet()) { it.tvgId?.lowercase() } to playlist.channels.mapTo(HashSet()) { it.name.trim().lowercase() }
                }
            }.getOrNull() ?: return@launch
            val key = Triple(urls, ids, names)
            if (gen != epgGen || (key == epgKey && epgJob?.isActive == true)) return@launch
            epgJob?.cancel()
            epgKey = key
            epgJob = scope.launch { epgLoop(urls, ids, names) }
        }
    }

    private suspend fun epgLoop(urls: List<String>, ids: Set<String>, names: Set<String>) {
        val last = HashMap<String, Epg>() // Q6-3: the last good guide per url, kept when that url fails a refresh
        while (true) { // L2: the guide covers 36 h, so refresh it while the app stays open
            var merged: Epg? = null // L3: every url adds its channels; the caps cover them all
            for (u in urls) {
                val progLeft = EPG_MAX_PROGRAMMES - (merged?.programmeCount ?: 0)
                val namesLeft = EPG_MAX_NAMES - (merged?.nameCount ?: 0)
                if (progLeft <= 0) break
                val now = System.currentTimeMillis()
                val e = load {
                    fetch(u, EPG_MAX_BYTES, EPG_TIMEOUT_MS) {
                        parseXmltv(it, now - 3 * 3600_000L, now + 36 * 3600_000L, progLeft, maxOf(namesLeft, 0), wantedIds = ids, wantedNames = names)
                    }
                }.getOrNull()?.also { last[u] = it } ?: last[u] ?: continue
                merged = merged?.plus(e) ?: e
                if (epg == null) epg = merged // first load: show the first guide without waiting for the rest
            }
            if (merged != null) epg = merged // a refresh swaps in the complete guide at once
            delay(EPG_REFRESH_MS)
        }
    }

    private suspend fun fetchPlaylist(url: String) = fetch(url, PLAYLIST_MAX_BYTES, PLAYLIST_TIMEOUT_MS) { parseM3u(it.reader(Charsets.UTF_8).readText()) }

    /**
     * Shows [playlist]. [remap]: a background refresh, so the current and previous channels are swapped for their
     * entries in the new list without interrupting playback; the new url is used on the next retry or zap.
     */
    private suspend fun applyPlaylist(playlist: Playlist, remap: Boolean) {
        val gs = groupsOf(playlist.channels)
        orders = orders + withContext(Dispatchers.IO) { gs.associate { "g:$it" to store.order("g:$it") } }
        channels = playlist.channels
        groups = gs
        carryOverKeys(playlist.channels)
        if (tab >= TAB_GROUPS + shownGroups().size) tab = TAB_ALL // a reloaded playlist may have fewer groups
        previous = previous?.let { sameChannel(playlist.channels, it) } // Q6-4: never one from an old playlist or url
        if (!remap) return
        val old = current ?: return
        val now = sameChannel(playlist.channels, old) ?: return // dropped from the playlist: keep playing what we have
        if (now == old) return
        current = now
        store.lastChannel = now.key
        // the retries gave up: the fresh url may work, so try it once more
        if (started && player.playbackState == Player.STATE_IDLE && retryJob?.isActive != true) { attempts = 0; startPlayback(now) }
    }

    /** Channel keys are urls, so a rotated token would drop favorites, custom order, badges and the last channel. */
    private fun carryOverKeys(chs: List<Channel>) {
        val last = store.lastChannel
        val m = migratedKeys(favorites + orders.values.flatten() + heights.keys + recent + hidden + reminders.map { it.key } + aspects.keys + last, chs, channelIds)
        fun k(x: String) = m[x] ?: x
        if (m.isNotEmpty()) {
            favorites = favorites.mapTo(HashSet(), ::k)
            store.saveFavorites(favorites)
            orders = orders.mapValues { (c, l) -> l.map(::k).distinct().also { if (it != l) store.saveOrder(c, it) } }
            heights = heights.mapKeys { k(it.key) }
            store.saveHeights(heights)
            recent = recent.map(::k).distinct(); store.saveRecent(recent)
            hidden = hidden.mapTo(HashSet(), ::k); store.saveHidden(hidden)
            reminders = reminders.map { it.copy(key = k(it.key)) }; store.saveReminders(reminders)
            aspects = aspects.mapKeys { k(it.key) }; store.saveAspects(aspects)
            m[last]?.let { store.lastChannel = it }
        }
        recordIds()
    }

    /** Keeps the tvg-id and name of every saved key, so [carryOverKeys] can follow a token in the url path. */
    private fun recordIds() {
        val saved = favorites + orders.values.flatten() + heights.keys + recent + hidden + reminders.map { it.key } + aspects.keys + store.lastChannel
        val present = channels.associateBy { it.key }
        val ids = channelIds.filterKeys { it in saved && it !in present } + // saved keys the playlist lacks right now
            saved.mapNotNull { k -> present[k]?.let { k to ChannelId(it.tvgId, it.name) } }
        if (ids != channelIds) { channelIds = ids; store.saveChannelIds(ids) }
    }

    /** The playlists that are on, at most [MAX_PLAYLISTS], in list order. */
    private fun onPlaylists() = profiles.filter { it.enabled }.take(MAX_PLAYLISTS)

    /** A playlist that is on is not on screen (it failed to load). */
    private fun missingPlaylists() = parts.isNotEmpty() && onPlaylists().any { it.id !in parts }

    private fun playlistStale() = playlistAt > 0 && SystemClock.elapsedRealtime() - playlistAt >= PLAYLIST_REFRESH_MS

    /** Fetches the playlists again in the background; one that fails keeps its channels on screen. Returns the running job. */
    fun refreshPlaylist(): Job? {
        if (refreshJob?.isActive == true) return refreshJob
        if (parts.isEmpty()) return null
        val gen = playlistGen
        val ids = onPlaylists().map { it.id } // Q8-4: also the ones that failed last time
        refreshJob = scope.launch {
            val fresh = HashMap<Int, Playlist>()
            for (id in ids) { load { fetchPlaylist(store.playlistUrlOf(id)) }.getOrNull()?.let { fresh[id] = it }; if (gen != playlistGen) return@launch }
            if (gen != playlistGen || fresh.isEmpty()) return@launch // reload() owns a newer load
            playlistStatus = playlistStatus + fresh.mapValues { Result.success(it.value.channels.size) }
            val next = LinkedHashMap<Int, Playlist>()
            for (id in ids) (fresh[id]?.let { fromSource(id, it) } ?: parts[id])?.let { next[id] = it } // one that fails keeps its channels
            parts = next
            playlistAt = SystemClock.elapsedRealtime()
            val merged = mergePlaylists(parts.values.toList())
            applyPlaylist(merged, remap = true)
            startEpg(merged)
        }
        return refreshJob
    }

    /** Starts the phone-input page (Settings open on a TV); [remoteUrl] becomes the address in the QR code. */
    fun startRemote() {
        if (!isTv || remote != null) return
        val r = RemoteInput(
            current = { "" to "" }, // the phone page adds a playlist
            backup = { backupText() },
            onRestore = { text -> scope.launch { if (remote != null) restoreBackup(text) } }, // asks for the PIN if one is set
        ) { p, e ->
            scope.launch { // called on the server thread
                if (remote == null) return@launch // Settings closed while the phone was sending
                stopRemote(); phoneQr = false // S8-3: one playlist per visit; a burst of sends adds only the first
                overlay = Overlay.None
                addPlaylist(p, "", e) // skipped when it is already there, or the list is full
            }
        }
        remote = r
        scope.launch {
            val url = withContext(Dispatchers.IO) { r.start() }
            if (remote === r) remoteUrl = url else r.stop() // stopped before it was up
        }
    }

    fun stopRemote() { remote?.stop(); remote = null; remoteUrl = null }

    /** runCatching that still lets a real cancellation (M5) through; fetch reports a timeout as an IOException. */
    private suspend fun <T> load(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        currentCoroutineContext().ensureActive() // R4-1: a cancelled reload never reports a failure
        Result.failure(e)
    }

    fun release() { stopRemote(); player.release(); images.shutdown() } // R3-3
}

private var logoCache: DiskCache? = null

/**
 * R3-3: one DiskCache per process for logo_cache; Coil allows a single instance per directory, and
 * ImageLoader.shutdown() (Coil 2.7) does not close it, so a recreated TvState reuses this one.
 */
@Synchronized
private fun logoDiskCache(ctx: Context): DiskCache = logoCache
    ?: DiskCache.Builder().directory(ctx.cacheDir.resolve("logo_cache")).maxSizeBytes(LOGO_DISK_CACHE_BYTES).build().also { logoCache = it }
