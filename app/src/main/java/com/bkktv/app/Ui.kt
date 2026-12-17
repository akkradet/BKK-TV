@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.bkktv.app

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.layout.IntrinsicSize

internal fun KeyEvent.down(a: Key, b: Key = a, c: Key = a, d: Key = a) = type == KeyEventType.KeyDown && (key == a || key == b || key == c || key == d)
/** A text field keeps UP/DOWN for itself on a TV, so a remote could never leave it; move focus by hand. */
internal fun Modifier.upDownLeaves(fm: FocusManager) = onPreviewKeyEvent { e ->
    when {
        e.down(Key.DirectionDown) -> fm.moveFocus(FocusDirection.Down)
        e.down(Key.DirectionUp) -> fm.moveFocus(FocusDirection.Up)
        else -> false
    }
}

/** UP/DOWN at the end of this column stays there, instead of jumping to the column beside it. */
internal fun Modifier.upDownStays() = focusProperties {
    onExit = { if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) cancelFocusChange() }
}

internal fun KeyEvent.isOk() = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter
private val DIGITS = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
private val NUMPAD = listOf(Key.NumPad0, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9)
internal fun KeyEvent.digit(): Int? = DIGITS.indexOf(key).takeIf { it >= 0 } ?: NUMPAD.indexOf(key).takeIf { it >= 0 }

@Composable
fun TvApp(s: TvState) {
    val root = remember { FocusRequester() }
    LaunchedEffect(s.overlay) { if (s.overlay == Overlay.None) runCatching { root.requestFocus() } }
    val window = androidx.activity.compose.LocalActivity.current?.window
    LaunchedEffect(s.afr, s.videoFps) { window?.let { if (s.afr) matchFrameRate(it, s.videoFps) else resetFrameRate(it) } }
    BackHandler(enabled = s.canGoBack()) { s.back() } // touch/gesture back; the BACK key is handled below

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            // Compose 1.7+ spends the first BACK key on clearing focus, so it never reaches BackHandler: take it here first.
            .onPreviewKeyEvent { e ->
                val d = e.digit()
                when {
                    e.key == Key.Back && s.canGoBack() -> { if (e.type == KeyEventType.KeyUp) s.back(); true }
                    e.key == Key.LastChannel && (s.overlay == Overlay.None || s.overlay == Overlay.Info) -> { if (e.type == KeyEventType.KeyDown) s.playPrevious(); true }
                    e.key == Key.Guide && (s.overlay == Overlay.None || s.overlay == Overlay.Info) -> { if (e.type == KeyEventType.KeyDown) s.overlay = Overlay.Guide; true }
                    e.key == Key.Search && (s.overlay == Overlay.None || s.overlay == Overlay.Info) -> { if (e.type == KeyEventType.KeyDown) s.overlay = Overlay.Search; true }
                    d != null && (s.overlay == Overlay.None || s.overlay == Overlay.Info) -> { if (e.type == KeyEventType.KeyDown) s.digit(d); true }
                    s.digits.isNotEmpty() && e.isOk() -> { if (e.type == KeyEventType.KeyUp) s.commitDigits(); true }
                    else -> false
                }
            }
            .focusRequester(root).focusable()
            .onKeyEvent { e ->
                if (s.overlay != Overlay.None) return@onKeyEvent false
                when {
                    e.down(Key.DirectionUp, Key.ChannelDown) -> { s.overlay = Overlay.Info; s.zap(-1); true } // Info first, so a PIN dialog the zap opens stays
                    e.down(Key.DirectionDown, Key.ChannelUp) -> { s.overlay = Overlay.Info; s.zap(1); true }
                    e.down(Key.DirectionLeft) -> { s.overlay = Overlay.Sidebar; true }
                    e.down(Key.DirectionRight, Key.DirectionCenter, Key.Enter, Key.NumPadEnter) -> { s.overlay = Overlay.Info; true }
                    e.down(Key.MediaPlayPause) -> { s.togglePlay(); true }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { s.overlay = if (s.overlay == Overlay.None) Overlay.Info else Overlay.None }
            }
            .pointerInput(Unit) {
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        if (total > 120 && (s.overlay == Overlay.None || s.overlay == Overlay.Info)) s.overlay = Overlay.Sidebar
                        else if (total < -120 && s.overlay == Overlay.Sidebar) s.overlay = Overlay.None
                    },
                    onHorizontalDrag = { _, d -> total += d },
                )
            },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    player = s.player
                    keepScreenOn = true
                    setKeepContentOnPlayerReset(true)
                    isFocusable = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                }
            },
            update = { v ->
                if (v.player !== s.player) v.player = s.player // rebuilt after a decoder or buffer change
                v.resizeMode = when (s.aspectOf(s.current)) {
                    ASPECT_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    ASPECT_STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
        )
        // a channel that fails before its first frame would otherwise show the previous channel's last picture
        if (!s.frameShown && s.message != null) Box(Modifier.fillMaxSize().background(Color.Black))
        if (s.digits.isNotEmpty()) Text(
            s.digits, color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopEnd).padding(32.dp).background(Panel, RoundedCornerShape(12.dp)).padding(horizontal = 24.dp, vertical = 8.dp),
        )
        when (s.overlay) {
            Overlay.Info -> InfoBar(s)
            Overlay.Sidebar -> Sidebar(s)
            Overlay.Settings -> SettingsScreen(s)
            Overlay.Audio -> TrackPicker(s, C.TRACK_TYPE_AUDIO)
            Overlay.Subtitles -> TrackPicker(s, C.TRACK_TYPE_TEXT)
            Overlay.Quality -> QualityPicker(s)
            Overlay.StreamInfo -> StreamInfo(s)
            Overlay.Guide -> GuideScreen(s)
            Overlay.Search -> SearchScreen(s)
            Overlay.ChannelMenu -> ChannelMenu(s)
            Overlay.Hidden -> HiddenList(s)
            Overlay.Pin -> PinDialog(s)
            Overlay.Sleep -> SleepDialog(s)
            Overlay.PlaylistPage -> PlaylistPage(s)
            Overlay.AddPlaylist -> AddPlaylistScreen(s)
            Overlay.Reminder -> ReminderDialog(s)
            Overlay.More -> MoreDialog(s)
            Overlay.Aspect -> AspectDialog(s)
            Overlay.Url -> PlaylistTextDialog(s)
            Overlay.None -> {}
        }
        // drawn after the overlay so the sidebar cannot hide it; not over Settings or the centred dialogs
        s.message?.takeIf { s.overlay == Overlay.None || s.overlay == Overlay.Info || s.overlay == Overlay.Sidebar }?.let {
            Text(it, color = Color.White, fontSize = 20.sp, modifier = Modifier.align(Alignment.Center).background(Panel, RoundedCornerShape(8.dp)).padding(16.dp))
        }
    }
}

/** Focusable control, a white block while focused; [selected] marks the chosen one of a list. OK key = click, held OK = long click (DPAD remotes have no long-press events otherwise). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onKey: (KeyEvent) -> Boolean = { false },
    selected: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var longDone by remember { mutableStateOf(false) }
    var downSeen by remember { mutableStateOf(false) } // H3: a key-up whose key-down went elsewhere is ignored
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .background(if (focused) FocusFill else if (selected) ButtonFill else LocalIdleFill.current, shape)
            .onPreviewKeyEvent { e ->
                when {
                    onKey(e) -> true
                    e.isOk() -> {
                        when (e.type) {
                            KeyEventType.KeyDown ->
                                if (e.nativeKeyEvent.repeatCount == 0) { downSeen = true; longDone = false }
                                else if (downSeen && !longDone && onLongClick != null) { longDone = true; onLongClick() }
                            KeyEventType.KeyUp -> { if (downSeen && !longDone) onClick(); downSeen = false; longDone = false }
                        }
                        true
                    }
                    else -> false
                }
            }
            .onFocusChanged { focused = it.isFocused; if (!it.isFocused) { downSeen = false; longDone = false } } // N4
            // clickable alone cannot take focus in touch mode (after a mouse or air-mouse click), and CHANNEL_UP/DOWN do not
            // leave touch mode, so the info bar and sidebar would get no focus and ignore the remote
            .focusProperties { canFocus = true }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) { CompositionLocalProvider(LocalContentColor provides if (focused) Ink else Color.White) { content() } }
}

/** Text button content; the icon is decorative because the text already labels the control. */
@Composable
internal fun Label(text: String, icon: ImageVector? = null) =
    Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, contentDescription = null, tint = fg(), modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, color = fg(), fontSize = 16.sp, maxLines = 1)
    }

/** Decorative icon before a non-button text (titles, field labels, hints); the text carries the meaning. */
@Composable
internal fun IconText(
    text: String,
    icon: ImageVector,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    iconSize: Dp = 20.dp,
) = Row(verticalAlignment = Alignment.CenterVertically) {
    val c = color.takeOrElse { LocalContentColor.current } // unspecified = follow the text field's label color
    Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(iconSize))
    Spacer(Modifier.width(8.dp))
    Text(text, color = c, fontSize = fontSize, fontWeight = fontWeight)
}

// Icons missing from material-icons-core; path data from Material Icons (Apache 2.0), filled 24dp.
internal fun vectorIcon(name: String, path: String) =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()
private val PauseIcon = vectorIcon("Pause", "M6 19h4V5H6v14zm8-14v14h4V5h-4z")
private val BoltIcon = vectorIcon("Bolt", "M11 21h-1l1-7H7.5c-.58 0-.57-.32-.38-.66.19-.34.05-.08.07-.12C8.48 10.94 10.42 7.54 13 3h1l-1 7h3.5c.49 0 .56.33.47.51l-.07.15C12.96 17.55 11 21 11 21z")
internal val AudiotrackIcon = vectorIcon("Audiotrack", "M12 3v9.28c-.47-.17-.97-.28-1.5-.28C8.01 12 6 14.01 6 16.5S8.01 21 10.5 21c2.31 0 4.2-1.75 4.45-4H15V6h4V3h-7z")
internal val ClosedCaptionIcon = vectorIcon(
    "ClosedCaption",
    "M19 4H5c-1.11 0-2 .9-2 2v12c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm-8 7H9.5v-.5h-2v3h2V13H11v1c0 .55-.45 1-1 1H7c-.55 0-1-.45-1-1v-4c0-.55.45-1 1-1h3c.55 0 1 .45 1 1v1zm7 0h-1.5v-.5h-2v3h2V13H18v1c0 .55-.45 1-1 1h-3c-.55 0-1-.45-1-1v-4c0-.55.45-1 1-1h3c.55 0 1 .45 1 1v1z",
)
private val ClosedCaptionDisabledIcon = vectorIcon(
    "ClosedCaptionDisabled",
    "M6.83 4H19c1.1 0 2 .9 2 2v12c0 .05-.01.1-.02.16l-3.38-3.38C17.84 14.59 18 14.32 18 14v-1h-1.5v.5h-.17l-1.83-1.83V10.5h2V11H18v-1c0-.55-.45-1-1-1h-3c-.55 0-1 .45-1 1v.17L6.83 4zM19.78 22.61L17.17 20H5c-1.11 0-2-.9-2-2V6c0-.05.02-.1.02-.15L1.39 4.22l1.41-1.41 18.38 18.38-1.4 1.42zM11 13.83L10.17 13H9.5v.5h-2v-3h.17L6.4 9.22C6.16 9.41 6 9.68 6 10v4c0 .55.45 1 1 1h3c.55 0 1-.45 1-1v-.17z",
)
internal val FolderIcon = vectorIcon("Folder", "M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z")
internal val SkipPreviousIcon = vectorIcon("SkipPrevious", "M6 6h2v12H6zM9.5 12l8.5 6V6z") // absolute: Compose resolves the relative m after z from the wrong point
internal val SwapVertIcon = vectorIcon("SwapVert", "M16 17.01V10h-2v7.01h-3L15 21l4-3.99h-3zM9 3L5 6.99h3V14h2V6.99h3L9 3z")
internal val StarBorderIcon = vectorIcon(
    "StarBorder",
    "M22 9.24l-7.19-.62L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21 12 17.27 18.18 21l-1.63-7.03L22 9.24zM12 15.4l-3.76 2.27 1-4.28-3.32-2.88 4.38-.38L12 6.1l1.71 4.04 4.38.38-3.32 2.88 1 4.28L12 15.4z",
)

@Composable
private fun InfoBar(s: TvState) {
    val ch = s.current
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) } // 24-hour, as Thai TV guides show it
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var activity by remember { mutableIntStateOf(0) }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() }; while (true) { now = System.currentTimeMillis(); delay(1000) } }
    LaunchedEffect(activity) { delay(5000); if (s.overlay == Overlay.Info) s.overlay = Overlay.None }
    val prog = ch?.let { s.epg?.current(it, now) }
    val next = ch?.let { s.epg?.next(it, now) }

    val upcoming = ch?.let { c -> s.epg?.schedule(c)?.filter { it.start > now }?.take(3) }.orEmpty()
    val dateFmt = remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }
    val audio = s.tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.let { g ->
        (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).language }
    }?.let { Locale.forLanguageTag(it).displayLanguage.takeIf { n -> n.isNotBlank() && n != it } }
    val cc = s.tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSupported }

    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); activity++ } } }
            .onPreviewKeyEvent { e ->
                activity++
                when {
                    e.down(Key.DirectionUp, Key.ChannelDown) -> { s.zap(-1); true }
                    e.down(Key.DirectionDown, Key.ChannelUp) -> { s.zap(1); true }
                    else -> false
                }
            },
    ) {
        // on its own dark tile: a shadow alone is lost on a bright picture
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 28.dp, end = 44.dp).background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Text(fmt.format(Date(now)), color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Medium)
            Text(dateFmt.format(Date(now)), color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp)
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.38f to Color(0xD9000000), 1f to Color(0xF2000000)))
                .padding(start = 48.dp, end = 48.dp, top = 90.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (ch?.logo != null) AsyncImage(ch.logo, null, s.images, Modifier.size(120.dp), contentScale = ContentScale.Fit)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${ch?.number ?: ""}  ${ch?.name ?: ""}", color = Color.White.copy(alpha = 0.85f), fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        ch?.let(s::quality)?.let { InfoBadge(it, accent = true) }
                        audio?.let { InfoBadge(stringResource(R.string.audio_language, it)) }
                        if (cc) InfoBadge("CC")
                        if (ch != null && ch.key in s.favorites) Icon(Icons.Filled.Star, stringResource(R.string.tab_favorites), tint = Accent, modifier = Modifier.size(20.dp))
                        if (s.sleepAt > 0) IconText(stringResource(R.string.sleep_left, ((s.sleepAt - now) / 60_000 + 1).toInt()), TimerIcon, Color.White.copy(alpha = 0.8f), 14.sp, iconSize = 16.dp)
                    }
                    Text(prog?.title ?: stringResource(R.string.no_program), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (prog != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(fmt.format(Date(prog.start)), color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp)
                        ProgressLine(prog, now, Modifier.weight(1f), 5.dp)
                        Text(fmt.format(Date(prog.stop)), color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp)
                        Text(stringResource(R.string.time_left, ((prog.stop - now) / 60_000 + 1).toInt()), color = Color.White, fontSize = 15.sp)
                    }
                }
                if (upcoming.isNotEmpty()) Row(Modifier.width(300.dp).height(IntrinsicSize.Min)) {
                    Box(Modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = 0.15f)))
                    Column(Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.coming_up), color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        for (p in upcoming) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(fmt.format(Date(p.start)), color = Accent, fontSize = 15.sp)
                            Text(p.title, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            // Icons only on TV, the focused one also shows its name; on a phone (no focus to show it) every name is shown
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BarButton(s, stringResource(R.string.channels), Icons.Filled.Menu) { s.overlay = Overlay.Sidebar }
                    if (s.paused || s.failed) BarButton(s, stringResource(R.string.play), Icons.Filled.PlayArrow, Modifier.focusRequester(firstFocus), onClick = s::togglePlay)
                    else BarButton(s, stringResource(R.string.pause), PauseIcon, Modifier.focusRequester(firstFocus), onClick = s::togglePlay)
                    BarButton(s, stringResource(R.string.guide), Icons.Filled.DateRange) { s.overlay = Overlay.Guide }
                    BarButton(s, stringResource(R.string.search), Icons.Filled.Search) { s.overlay = Overlay.Search }
                    val fav = ch != null && ch.key in s.favorites
                    BarButton(s, stringResource(if (fav) R.string.unfavorite else R.string.favorite), if (fav) Icons.Filled.Star else StarBorderIcon, tint = if (fav) Accent else null) { ch?.let(s::toggleFavorite) }
                    BarButton(s, stringResource(R.string.more), BoltIcon) { s.overlay = Overlay.More }
                    BarButton(s, stringResource(R.string.settings), Icons.Filled.Settings) { s.openSettings() }
                }
                if (s.isTv) Text(stringResource(R.string.remote_hint), color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp, maxLines = 1)
            }
        }
    }
}

/** A round icon button on the info bar; its name shows beside the icon while it has the focus, or always on a phone. */
@Composable
private fun BarButton(s: TvState, label: String, icon: ImageVector, modifier: Modifier = Modifier, tint: Color? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Focusable(onClick, modifier.onFocusChanged { focused = it.isFocused }) {
        Box(Modifier.height(52.dp).widthIn(min = 52.dp), contentAlignment = Alignment.Center) { // same height focused or not
            if (focused || !s.isTv) Label(label, icon)
            else Icon(icon, contentDescription = label, tint = tint ?: fg(), modifier = Modifier.size(24.dp))
        }
    }
}

/** A tag on the info bar: picture quality (in the accent colour), audio language, CC. */
@Composable
private fun InfoBadge(text: String, accent: Boolean = false) = Text(
    text, color = if (accent) Ink else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
    modifier = Modifier.background(if (accent) Accent else Color.White.copy(alpha = 0.14f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
)

@Composable
private fun Sidebar(s: TvState) {
    val moving = s.moving
    val list = s.list()
    val target = list.firstOrNull { it.key == (moving ?: s.current?.key) } ?: list.firstOrNull() // a move started from the menu
    val state = rememberLazyListState(maxOf(list.indexOf(target) - 2, 0)) // opens there, so the rows above are not built for nothing
    val targetFocus = remember { FocusRequester() }
    val railState = rememberLazyListState(maxOf(s.tab - 3, 0))
    val railFocus = remember { FocusRequester() } // the selected category
    val scope = rememberCoroutineScope()
    var opened by remember { mutableStateOf(false) }
    suspend fun showTarget() = state.scrollToItem(maxOf(list.indexOf(target) - 2, 0))
    fun toList() { scope.launch { showTarget(); runCatching { targetFocus.requestFocus() } } }
    LaunchedEffect(Unit) {
        withFrameNanos {} // the rows exist after the first layout
        runCatching { (if (list.isEmpty()) railFocus else targetFocus).requestFocus() }
        opened = true
    }
    // another category's list starts at its channel, not where the last one was; not while opening, as two scrolls cancel each other
    LaunchedEffect(s.tab) { if (opened) showTarget() }
    LaunchedEffect(list.indexOf(target)) { if (opened && moving != null) showTarget() } // the list follows a channel being moved
    val movingTab = s.tab
    DisposableEffect(Unit) { onDispose { s.moving = null } } // closing the sidebar ends move mode
    DisposableEffect(moving) { val m = moving; onDispose { if (m != null) s.persistOrder(movingTab) } } // M6: one write per move session

    fun move(d: Int) { moved(list.map { it.key }, moving, d)?.let { s.setOrder(s.tab, it) } }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    var focused by remember { mutableStateOf<Channel?>(null) } // the channel the preview beside the list shows
    val guideFocus = remember { FocusRequester() } // its first coming programme
    val backFocus = remember { FocusRequester() } // the channel it is for, for LEFT out of the preview

    // a group's own name, with the playlist it comes from on a small line under it when several are on
    val tabs = listOf(
        Triple(stringResource(R.string.tab_all), null, Icons.AutoMirrored.Filled.List),
        Triple(stringResource(R.string.tab_favorites), null, Icons.Filled.Star),
        Triple(stringResource(R.string.tab_recent), null, HistoryIcon),
    ) + s.shownGroups().map { Triple(rawOf(it), s.groupCaption(it), FolderIcon) }
    CompositionLocalProvider(LocalIdleFill provides Color.Transparent) { Row {
    // categories: moving onto one shows its channels; OK or RIGHT steps into them
    LazyColumn(
        Modifier.width(200.dp).fillMaxHeight().background(ScreenColor).upDownStays().focusGroup().padding(horizontal = 10.dp), railState,
        contentPadding = PaddingValues(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        itemsIndexed(tabs) { i, (label, caption, icon) ->
            fun pick() { if (s.tab != i) { s.moving = null; s.tab = i } }
            Focusable(
                { if (s.tab == i) toList() else pick() },
                Modifier.fillMaxWidth().then(if (s.tab == i) Modifier.focusRequester(railFocus) else Modifier)
                    .onFocusChanged { if (it.isFocused) { focused = null; pick() } },
                onKey = { e -> if (e.down(Key.DirectionRight)) { toList(); true } else false },
                selected = s.tab == i,
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null, tint = fg(0.8f), modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(label, color = fg(), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (caption != null) Text(caption, color = fg(0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    Column(Modifier.width(380.dp).fillMaxHeight().background(Panel).padding(start = 12.dp, end = 12.dp, top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (moving != null) IconText(stringResource(R.string.move_hint), SwapVertIcon, Accent, 15.sp, iconSize = 18.dp)
        else Text("${s.shownGroups().getOrNull(s.tab - TAB_GROUPS)?.let(s::groupLabel) ?: tabs.getOrNull(s.tab)?.first.orEmpty()}  ·  ${list.size}", color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
        if (list.isEmpty()) Text(stringResource(if (s.tab == TAB_RECENT) R.string.no_recent else R.string.no_favorites), color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(12.dp))
        LazyColumn(Modifier.upDownStays().focusGroup(), state, contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(list, key = { it.key }) { ch ->
                val isMoving = moving == ch.key
                Focusable(
                    onClick = { if (isMoving) s.moving = null else s.playFrom(ch) },
                    modifier = Modifier.fillMaxWidth().then(if (ch.key == target?.key) Modifier.focusRequester(targetFocus) else Modifier)
                        .then(if (ch.key == focused?.key) Modifier.focusRequester(backFocus) else Modifier)
                        .onFocusChanged { if (it.isFocused) focused = ch },
                    onLongClick = { s.menuChannel = ch; s.overlay = Overlay.ChannelMenu },
                    onKey = { e ->
                        when {
                            isMoving && e.key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight) -> {
                                if (e.type == KeyEventType.KeyDown) when (e.key) { Key.DirectionUp -> move(-1); Key.DirectionDown -> move(1) }
                                true
                            }
                            // into the coming programmes beside the list, to set a reminder; with none, RIGHT closes the list
                            e.down(Key.DirectionRight) -> { if (upcomingOf(s, ch, now).isNotEmpty()) runCatching { guideFocus.requestFocus() } else s.overlay = Overlay.None; true }
                            e.down(Key.DirectionLeft) -> { // the selected category, not the one level with this row
                                // a mouse wheel or touch may have scrolled it out of the rail (Q7-8); scrollToItem lays it out again
                                scope.launch { railState.scrollToItem(maxOf(s.tab - 3, 0)); runCatching { railFocus.requestFocus() } }
                                true
                            }
                            else -> false
                        }
                    },
                ) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AsyncImage(ch.logo, null, s.images, Modifier.size(44.dp), contentScale = ContentScale.Fit)
                        Text("${ch.number}", color = fg(0.6f), fontSize = 14.sp, modifier = Modifier.width(34.dp))
                        Column(Modifier.weight(1f)) {
                            Text(ch.name, color = if (ch.key == s.current?.key) accent() else fg(), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val prog = s.epg?.current(ch, now)
                            if (prog != null) {
                                Text(prog.title, color = fg(0.7f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                ProgressLine(prog, now, Modifier.fillMaxWidth().padding(top = 4.dp), 3.dp, accent(), fg(0.2f))
                            }
                        }
                        QualityBadge(s.quality(ch))
                        if (s.isLocked(ch)) Icon(Icons.Filled.Lock, contentDescription = null, tint = fg(0.7f), modifier = Modifier.size(16.dp))
                        if (isMoving) Icon(SwapVertIcon, contentDescription = null, tint = accent(), modifier = Modifier.size(22.dp))
                        else if (ch.key in s.favorites) Icon(Icons.Filled.Star, contentDescription = null, tint = accent(), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
    focused?.takeIf { moving == null }?.let { ChannelPreview(s, it, now, guideFocus, { runCatching { backFocus.requestFocus() } }, Modifier.width(400.dp).fillMaxHeight()) }
    } }
}

/** A menu along the right edge, so the picture stays in view. */
@Composable
internal fun Dialog(title: String, icon: ImageVector, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0x66000000)), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier.width(400.dp).fillMaxHeight().background(Panel).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 32.dp, top = 32.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(Modifier.padding(start = 16.dp, bottom = 12.dp)) { IconText(title, icon, Color.White, 22.sp, FontWeight.Bold, iconSize = 24.dp) }
            CompositionLocalProvider(LocalIdleFill provides Color.Transparent) { content() }
        }
    }
}

@Composable
private fun TrackPicker(s: TvState, type: Int) {
    val groups = s.tracks.groups.filter { it.type == type && it.isSupported }
    val disabled = s.player.trackSelectionParameters.disabledTrackTypes.contains(type)
    val off = disabled || groups.none { it.isSelected } // ExoPlayer selects no text track by default, so subtitles start off
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val audio = type == C.TRACK_TYPE_AUDIO
    Dialog(stringResource(if (audio) R.string.audio else R.string.subtitles), if (audio) AudiotrackIcon else ClosedCaptionIcon) {
        Column(Modifier.height(260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (type == C.TRACK_TYPE_TEXT) Focusable({
                s.player.trackSelectionParameters = s.player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, true).build()
                s.overlay = Overlay.None
            }, Modifier.fillMaxWidth().focusRequester(first)) { OptionRow(stringResource(R.string.off), icon = ClosedCaptionDisabledIcon, selected = off) }
            if (groups.isEmpty() && type == C.TRACK_TYPE_AUDIO) Text(stringResource(R.string.no_tracks), color = Color.White)
            val focusFirstTrack = type != C.TRACK_TYPE_TEXT // text has "Off" first
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                groups.forEach { g ->
                    items((0 until g.length).toList()) { i ->
                        val f = g.getTrackFormat(i)
                        val label = listOfNotNull(
                            f.label, f.language?.let { Locale.forLanguageTag(it).displayLanguage }, f.channelCount.takeIf { it > 0 }?.let { "${it}ch" }, f.codecs,
                        ).distinct().joinToString(" · ")
                            .ifEmpty { if (f.sampleMimeType?.startsWith("application/cea-") == true) "CC" else "#${i + 1}" } // HLS exposes an unnamed CEA-608 track
                        val m = if (focusFirstTrack && g == groups.first() && i == 0) Modifier.focusRequester(first) else Modifier
                        Focusable({
                            s.player.trackSelectionParameters = s.player.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                            s.overlay = Overlay.None
                        }, Modifier.fillMaxWidth().then(m)) { OptionRow(label, selected = g.isTrackSelected(i) && !disabled) }
                    }
                }
            }
        }
        Focusable({ s.overlay = Overlay.None }) { Label(stringResource(R.string.close), Icons.Filled.Close) }
    }
}

/** The video tracks of the stream, highest first, each with its group and index for an override. */
internal fun videoTracks(s: TvState) = s.tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO && it.isSupported }
    .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g to it } }
    .sortedWith(compareByDescending<Pair<androidx.media3.common.Tracks.Group, Int>> { it.first.getTrackFormat(it.second).height }.thenByDescending { it.first.getTrackFormat(it.second).bitrate })

/** The resolution picked by hand on this stream, or null when the player picks it (auto). */
internal fun pickedVideo(s: TvState) = videoTracks(s).firstOrNull { (g, i) ->
    // HLS variants share one group, so match the override's track index, not just its group
    s.player.trackSelectionParameters.overrides[g.mediaTrackGroup]?.trackIndices?.contains(i) == true
}

internal fun trackLabel(f: androidx.media3.common.Format, i: Int) =
    listOfNotNull(f.height.takeIf { it > 0 }?.let { "${it}p" }, f.bitrate.takeIf { it > 0 }?.let { "%.1f Mbps".format(it / 1_000_000f) }).joinToString(" · ").ifEmpty { "#${i + 1}" }

/** Resolution: auto (the player follows the connection) or one of the stream's video tracks, for this stream. */
@Composable
private fun QualityPicker(s: TvState) {
    val tracks = videoTracks(s)
    val picked = pickedVideo(s)
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val playing = s.player.videoFormat?.height?.takeIf { it > 0 }
    Dialog(stringResource(R.string.quality), AspectIcon) {
        Column(Modifier.height(260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Focusable({
                        s.player.trackSelectionParameters = s.player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
                        s.overlay = Overlay.None
                    }, Modifier.fillMaxWidth().focusRequester(first)) {
                        OptionRow(stringResource(R.string.quality_auto) + (if (picked == null && playing != null) " (${playing}p)" else ""), selected = picked == null)
                    }
                }
                items(tracks) { (g, i) ->
                    Focusable({
                        s.player.trackSelectionParameters = s.player.trackSelectionParameters.buildUpon()
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                        s.overlay = Overlay.None
                    }, Modifier.fillMaxWidth()) { OptionRow(trackLabel(g.getTrackFormat(i), i), selected = picked?.first == g && picked.second == i) }
                }
            }
        }
        Hint(stringResource(R.string.quality_hint))
    }
}

@Composable
private fun StreamInfo(s: TvState) {
    val unknown = stringResource(R.string.unknown)
    val v = s.player.videoFormat
    val a = s.player.audioFormat
    fun kbps(b: Int) = if (b > 0) "${b / 1000} kbps" else unknown
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Dialog(stringResource(R.string.stream_info), Icons.Filled.Info) {
        val rows = listOf(
            stringResource(R.string.resolution) to (v?.takeIf { it.width > 0 }?.let { "${it.width}x${it.height}" } ?: unknown),
            stringResource(R.string.video) + " " + stringResource(R.string.bitrate) to kbps(v?.bitrate ?: -1),
            stringResource(R.string.video) + " " + stringResource(R.string.codecs) to (v?.codecs ?: v?.sampleMimeType ?: unknown),
            stringResource(R.string.audio_label) + " " + stringResource(R.string.bitrate) to kbps(a?.bitrate ?: -1),
            stringResource(R.string.audio_label) + " " + stringResource(R.string.codecs) to (a?.codecs ?: a?.sampleMimeType ?: unknown),
        )
        rows.forEach { (k, value) ->
            Row { Text(k, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(start = 16.dp).width(150.dp)); Text(value, color = Color.White) }
        }
        Focusable({ s.overlay = Overlay.None }, Modifier.focusRequester(first)) { Label(stringResource(R.string.close), Icons.Filled.Close) }
    }
}

/** FHD / HD / SD quality tag; nothing when the quality is unknown. */
@Composable
internal fun QualityBadge(q: String?) {
    if (q == null) return
    Text(
        q, color = fg(0.85f), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = Modifier.background(fg(0.15f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}
