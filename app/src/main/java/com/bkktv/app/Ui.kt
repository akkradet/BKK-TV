@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.bkktv.app

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val Accent = Color(0xFF00D1FF)
internal val Panel = Color(0xEE0B1426)

internal fun KeyEvent.down(a: Key, b: Key = a, c: Key = a, d: Key = a) = type == KeyEventType.KeyDown && (key == a || key == b || key == c || key == d)
/** A text field keeps UP/DOWN for itself on a TV, so a remote could never leave it; move focus by hand. */
internal fun Modifier.upDownLeaves(fm: FocusManager) = onPreviewKeyEvent { e ->
    when {
        e.down(Key.DirectionDown) -> fm.moveFocus(FocusDirection.Down)
        e.down(Key.DirectionUp) -> fm.moveFocus(FocusDirection.Up)
        else -> false
    }
}

/**
 * On a TV a focused text field pops the keyboard up at once and the keyboard then takes every arrow key, so the remote
 * could not pass the field. Here the keyboard opens only when OK is pressed; UP/DOWN move on (see [upDownLeaves]).
 */
@Composable
internal fun Modifier.tvTextField(isTv: Boolean, fm: FocusManager): Modifier {
    if (!isTv) return upDownLeaves(fm)
    val kb = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused) { if (focused) { delay(80); kb?.hide() } } // after the field's own show() on focus
    return onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { e -> if (e.isOk()) { if (e.type == KeyEventType.KeyUp) kb?.show(); true } else false }
        .upDownLeaves(fm)
}

internal fun KeyEvent.isOk() = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter
private val DIGITS = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
private val NUMPAD = listOf(Key.NumPad0, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9)
internal fun KeyEvent.digit(): Int? = DIGITS.indexOf(key).takeIf { it >= 0 } ?: NUMPAD.indexOf(key).takeIf { it >= 0 }

@Composable
fun TvApp(s: TvState) {
    val root = remember { FocusRequester() }
    LaunchedEffect(s.overlay) { if (s.overlay == Overlay.None) runCatching { root.requestFocus() } }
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
            Overlay.StreamInfo -> StreamInfo(s)
            Overlay.Guide -> GuideScreen(s)
            Overlay.Search -> SearchScreen(s)
            Overlay.ChannelMenu -> ChannelMenu(s)
            Overlay.Hidden -> HiddenList(s)
            Overlay.Pin -> PinDialog(s)
            Overlay.Sleep -> SleepDialog(s)
            Overlay.Playlists -> PlaylistsDialog(s)
            Overlay.Reminder -> ReminderDialog(s)
            Overlay.More -> MoreDialog(s)
            Overlay.Aspect -> AspectDialog(s)
            Overlay.None -> {}
        }
        // drawn after the overlay so the sidebar cannot hide it; not over Settings or the centred dialogs
        s.message?.takeIf { s.overlay == Overlay.None || s.overlay == Overlay.Info || s.overlay == Overlay.Sidebar }?.let {
            Text(it, color = Color.White, fontSize = 20.sp, modifier = Modifier.align(Alignment.Center).background(Panel, RoundedCornerShape(8.dp)).padding(16.dp))
        }
    }
}

/** Focusable control with glowing focus; OK key = click, held OK = long click (DPAD remotes have no long-press events otherwise). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onKey: (KeyEvent) -> Boolean = { false },
    content: @Composable BoxScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var longDone by remember { mutableStateOf(false) }
    var downSeen by remember { mutableStateOf(false) } // H3: a key-up whose key-down went elsewhere is ignored
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .drawBehind {
                val step = GLOW.toPx() / 4 // Q6-13: in dp, so the button row's bleed (GLOW) covers it at every density
                if (focused) for (i in 4 downTo 1) drawRoundRect(
                    Accent.copy(alpha = 0.09f),
                    topLeft = Offset(-i * step, -i * step),
                    size = Size(size.width + i * 2 * step, size.height + i * 2 * step),
                    cornerRadius = CornerRadius(8.dp.toPx() + i * step),
                )
            }
            .background(if (focused) Accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f), shape)
            .border(if (focused) 2.dp else 0.dp, if (focused) Accent else Color.Transparent, shape)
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
        content = content,
    )
}

private val GLOW = 12.dp // how far Focusable's focus glow reaches past the button

/** Lays the content out [d] wider on each side, so a clipping scroll container does not cut the focus glow. */
private fun Modifier.bleedX(d: Dp) = layout { m, c ->
    val e = d.roundToPx()
    val p = m.measure(c.offset(horizontal = 2 * e))
    layout(maxOf(p.width - 2 * e, 0), p.height) { p.place(-e, 0) }
}

/** Text button content; the icon is decorative because the text already labels the control. */
@Composable
internal fun Label(text: String, icon: ImageVector? = null, color: Color = Color.White) =
    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, color = color, fontSize = 16.sp, maxLines = 1)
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
        Focusable({ s.overlay = Overlay.Sidebar }, Modifier.align(Alignment.CenterStart).padding(start = 8.dp)) {
            Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.channels), tint = Color.White, modifier = Modifier.padding(12.dp).size(24.dp))
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF0000000))))
                .padding(horizontal = 32.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AsyncImage(ch?.logo, null, s.images, Modifier.size(72.dp), contentScale = ContentScale.Fit)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${ch?.number ?: ""}  ${ch?.name ?: ""}", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        QualityBadge(ch?.let(s::quality))
                        if (s.sleepAt > 0) IconText(stringResource(R.string.sleep_left, ((s.sleepAt - now) / 60_000 + 1).toInt()), TimerIcon, Color.White.copy(alpha = 0.8f), 14.sp, iconSize = 16.dp)
                    }
                    Text(prog?.title ?: stringResource(R.string.no_program), color = Color(0xFFCCE9FF), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (prog != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(fmt.format(Date(prog.start)), color = Color.White, fontSize = 14.sp)
                        LinearProgressIndicator(
                            progress = { ((now - prog.start).toFloat() / (prog.stop - prog.start)).coerceIn(0f, 1f) },
                            modifier = Modifier.weight(1f).height(6.dp), color = Accent, trackColor = Color.White.copy(alpha = 0.25f),
                        )
                        Text(fmt.format(Date(prog.stop)), color = Color.White, fontSize = 14.sp)
                    }
                    if (next != null) Text(
                        stringResource(R.string.next_program, fmt.format(Date(next.start)), next.title),
                        color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // Six buttons for what is used while watching; previous channel, sleep timer, audio, subtitles and stream info
            // are under More. The row still scrolls if a narrow screen cannot fit them.
            Row(Modifier.bleedX(GLOW).horizontalScroll(rememberScrollState()).padding(horizontal = GLOW), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Focusable(s::togglePlay, Modifier.focusRequester(firstFocus)) {
                    if (s.paused || s.failed) Label(stringResource(R.string.play), Icons.Filled.PlayArrow) else Label(stringResource(R.string.pause), PauseIcon)
                }
                Focusable({ s.overlay = Overlay.Guide }) { Label(stringResource(R.string.guide), Icons.Filled.DateRange) }
                Focusable({ s.overlay = Overlay.Search }) { Label(stringResource(R.string.search), Icons.Filled.Search) }
                Focusable({ ch?.let(s::toggleFavorite) }) {
                    val fav = ch != null && ch.key in s.favorites
                    Label(stringResource(if (fav) R.string.unfavorite else R.string.favorite), if (fav) Icons.Filled.Star else StarBorderIcon)
                }
                Focusable({ s.overlay = Overlay.More }) { Label(stringResource(R.string.more), Icons.Filled.MoreVert) }
                Focusable({ s.openSettings() }) { Label(stringResource(R.string.settings), Icons.Filled.Settings) }
            }
        }
    }
}

@Composable
private fun Sidebar(s: TvState) {
    val moving = s.moving
    val list = s.list()
    val state = rememberLazyListState()
    val target = list.firstOrNull { it.key == (moving ?: s.current?.key) } ?: list.firstOrNull() // a move started from the menu
    val targetFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        state.scrollToItem(maxOf(list.indexOf(target) - 2, 0))
        runCatching { targetFocus.requestFocus() }
    }
    val movingTab = s.tab
    DisposableEffect(Unit) { onDispose { s.moving = null } } // closing the sidebar ends move mode
    DisposableEffect(moving) { val m = moving; onDispose { if (m != null) s.persistOrder(movingTab) } } // M6: one write per move session

    fun move(d: Int) { moved(list.map { it.key }, moving, d)?.let { s.setOrder(s.tab, it) } }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    var focused by remember { mutableStateOf<Channel?>(null) } // the channel the preview beside the list shows

    Row {
    Column(Modifier.width(400.dp).fillMaxHeight().background(Panel).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val tabs = listOf(
            stringResource(R.string.tab_all) to Icons.AutoMirrored.Filled.List,
            stringResource(R.string.tab_favorites) to Icons.Filled.Star,
            stringResource(R.string.tab_recent) to HistoryIcon,
        ) + s.shownGroups().map { it to FolderIcon }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(tabs) { i, (label, icon) ->
                Focusable({ s.moving = null; s.tab = i }) {
                    val color = if (s.tab == i) Accent else Color.White
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(label, color = color, fontWeight = if (s.tab == i) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                    }
                }
            }
        }
        if (moving != null) IconText(stringResource(R.string.move_hint), SwapVertIcon, Accent, 13.sp, iconSize = 16.dp)
        if (list.isEmpty()) Text(stringResource(if (s.tab == TAB_RECENT) R.string.no_recent else R.string.no_favorites), color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(8.dp))
        LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.key }) { ch ->
                val isMoving = moving == ch.key
                Focusable(
                    onClick = { if (isMoving) s.moving = null else s.playFrom(ch) },
                    modifier = Modifier.fillMaxWidth().then(if (ch.key == target?.key) Modifier.focusRequester(targetFocus) else Modifier)
                        .onFocusChanged { if (it.isFocused) focused = ch },
                    onLongClick = { s.menuChannel = ch; s.overlay = Overlay.ChannelMenu },
                    onKey = { e ->
                        when {
                            isMoving && e.key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight) -> {
                                if (e.type == KeyEventType.KeyDown) when (e.key) { Key.DirectionUp -> move(-1); Key.DirectionDown -> move(1) }
                                true
                            }
                            e.down(Key.DirectionRight) -> { s.overlay = Overlay.None; true }
                            else -> false
                        }
                    },
                ) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AsyncImage(ch.logo, null, s.images, Modifier.size(44.dp), contentScale = ContentScale.Fit)
                        Text("${ch.number}", color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp, modifier = Modifier.width(34.dp))
                        Column(Modifier.weight(1f)) {
                            Text(ch.name, color = if (ch.key == s.current?.key) Accent else Color.White, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val prog = s.epg?.current(ch, now)
                            if (prog != null) {
                                Text(prog.title, color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                LinearProgressIndicator(
                                    progress = { ((now - prog.start).toFloat() / (prog.stop - prog.start)).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().padding(top = 3.dp).height(3.dp), color = Accent, trackColor = Color.White.copy(alpha = 0.2f),
                                )
                            }
                        }
                        QualityBadge(s.quality(ch))
                        if (s.isLocked(ch)) Icon(Icons.Filled.Lock, contentDescription = null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
                        if (isMoving) Text("↕", color = Accent, fontSize = 20.sp)
                        else if (ch.key in s.favorites) Text("★", color = Accent, fontSize = 14.sp)
                    }
                }
            }
        }
    }
    focused?.takeIf { moving == null }?.let { ChannelPreview(s, it, now, Modifier.padding(start = 24.dp, top = 80.dp).width(460.dp)) }
    }
}

private const val SEC_PLAYLIST = 0
private const val SEC_PHONE = 1
private const val SEC_CHANNELS = 2
private const val SEC_PIN = 3
private const val SEC_GENERAL = 4
private const val SEC_NETWORK = 5
private const val SEC_UPDATE = 6
private const val SEC_ABOUT = 7
private const val SEC_BACKUP = 8

internal val PhoneIcon = vectorIcon( // Material "PhoneAndroid"; relative moves after z made absolute
    "PhoneAndroid",
    "M16 1H8C6.34 1 5 2.34 5 4v16c0 1.66 1.34 3 3 3h8c1.66 0 3-1.34 3-3V4c0-1.66-1.34-3-3-3zM14 21h-4v-1h4v1zM17.25 18H6.75V4h10.5v14z",
)

/**
 * Settings in sections: the list on the left picks one (by focus, as on TV settings screens), its options are on the
 * right. OK or RIGHT on a section steps into it; BACK closes Settings. The section is kept while a sub-screen
 * (Playlists, Hidden, PIN) is open, so BACK from there lands where the user was.
 */
@Composable
private fun SettingsScreen(s: TvState) {
    var playlist by remember { mutableStateOf(s.store.playlistUrl) }
    var epg by remember { mutableStateOf(s.store.epgUrl) }
    val save = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    DisposableEffect(Unit) { s.startRemote(); onDispose { s.stopRemote() } } // the phone page lives only while Settings is open
    val sections = listOfNotNull(
        SEC_PLAYLIST to (R.string.section_playlist to Icons.AutoMirrored.Filled.List),
        if (s.isTv) SEC_PHONE to (R.string.section_phone to PhoneIcon) else null,
        SEC_CHANNELS to (R.string.section_channels to VisibilityOffIcon),
        SEC_PIN to (R.string.section_pin to Icons.Filled.Lock),
        SEC_NETWORK to (R.string.section_network to WifiIcon),
        SEC_GENERAL to (R.string.section_general to Icons.Filled.Settings),
        SEC_BACKUP to (R.string.section_backup to BackupIcon),
        SEC_UPDATE to (R.string.section_update to Icons.Filled.Refresh),
        SEC_ABOUT to (R.string.section_about to Icons.Filled.Info),
    )
    val sec = s.settingsSection.takeIf { c -> sections.any { it.first == c } } ?: SEC_PLAYLIST
    val reqs = remember { sections.associate { it.first to FocusRequester() } }
    LaunchedEffect(Unit) { runCatching { reqs.getValue(sec).requestFocus() } }

    Box(Modifier.fillMaxSize().background(Color(0xF2000000))) {
        Row(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 32.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            // ten entries do not fit a 540dp-high TV screen: the list scrolls with the focus
            Column(Modifier.width(250.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                IconText(stringResource(R.string.settings), Icons.Filled.Settings, Color.White, 26.sp, FontWeight.Bold, iconSize = 28.dp)
                Spacer(Modifier.height(6.dp))
                for ((id, label) in sections) {
                    val (text, icon) = label
                    Focusable(
                        // a mouse or touch click does not move focus, so it picks the section itself; OK on the
                        // focused (already shown) section steps into its options
                        { if (id == sec) fm.moveFocus(FocusDirection.Right) else { s.settingsSection = id; runCatching { reqs.getValue(id).requestFocus() } } },
                        Modifier.fillMaxWidth().focusRequester(reqs.getValue(id)).onFocusChanged { if (it.isFocused) s.settingsSection = id },
                    ) { Label(stringResource(text), icon, color = if (id == sec) Accent else Color.White) }
                }
                Spacer(Modifier.height(10.dp))
                Focusable({ s.overlay = Overlay.None }, Modifier.fillMaxWidth()) { Label(stringResource(R.string.close), Icons.Filled.Close) }
            }
            var inPlaylist by remember { mutableStateOf(false) } // a text field keeps LEFT for its cursor
            var inEpg by remember { mutableStateOf(false) }
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    // UP/DOWN past the first or last option stays put, instead of jumping to some section in the list
                    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } }
                    .focusGroup()
                    .verticalScroll(rememberScrollState())
                    // LEFT goes back to this section in the list, not to whichever entry lines up with the focused option
                    .onPreviewKeyEvent { e -> e.down(Key.DirectionLeft) && !inPlaylist && !inEpg && runCatching { reqs.getValue(sec).requestFocus() }.isSuccess },
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val (title, icon) = sections.first { it.first == sec }.second
                IconText(stringResource(title), icon, Color.White, 22.sp, FontWeight.Bold, iconSize = 24.dp)
                when (sec) {
                    SEC_PLAYLIST -> {
                        OutlinedTextField(playlist, { playlist = it }, Modifier.fillMaxWidth().onFocusChanged { inPlaylist = it.isFocused }.tvTextField(s.isTv, fm), label = { IconText(stringResource(R.string.playlist_url), Icons.AutoMirrored.Filled.List, iconSize = 16.dp) }, singleLine = true)
                        // DOWN from the full-width field goes to Save, not to whatever button is nearest its centre
                        OutlinedTextField(epg, { epg = it }, Modifier.fillMaxWidth().onFocusChanged { inEpg = it.isFocused }.focusProperties { down = save }.tvTextField(s.isTv, fm), label = { IconText(stringResource(R.string.epg_url), Icons.Filled.DateRange, iconSize = 16.dp) }, singleLine = true)
                        if (exposesCredentials(playlist) || exposesCredentials(epg)) IconText(stringResource(R.string.cleartext_credentials_warning), Icons.Filled.Warning, Color(0xFFFFC107), 14.sp, iconSize = 18.dp)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Focusable({
                                s.store.playlistUrl = playlist; s.store.epgUrl = epg
                                s.overlay = Overlay.None
                                s.reload()
                            }, Modifier.focusRequester(save)) { Label(stringResource(R.string.reload), Icons.Filled.Refresh) }
                            Focusable({ s.overlay = Overlay.Playlists }) { Label(stringResource(R.string.playlists, s.profiles.size), Icons.AutoMirrored.Filled.List) }
                        }
                    }
                    SEC_PHONE -> PhoneInput(s.remoteUrl)
                    SEC_CHANNELS -> {
                        Text(stringResource(R.string.channels_hint), color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp)
                        Focusable({ s.overlay = Overlay.Hidden }) { Label(stringResource(R.string.hidden_items, s.hidden.size + s.hiddenGroups.size), VisibilityOffIcon) }
                    }
                    SEC_PIN -> {
                        val pinSet = remember(s.pinVersion) { s.store.hasPin }
                        val lockSet = remember(s.pinVersion) { s.store.lockSettings }
                        Text(stringResource(R.string.pin_hint), color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp)
                        Focusable({ s.startNewPin() }) { Label(stringResource(if (pinSet) R.string.pin_change else R.string.pin_set), Icons.Filled.Lock) }
                        if (pinSet) {
                            Focusable({ s.toggleLockSettings() }) { Label((if (lockSet) "● " else "○ ") + stringResource(R.string.lock_settings)) }
                            Focusable({ s.removePin() }) { Label(stringResource(R.string.pin_remove)) }
                        }
                    }
                    SEC_NETWORK -> NetworkSection(s)
                    SEC_UPDATE -> UpdateSection(s)
                    SEC_ABOUT -> AboutSection(s)
                    SEC_BACKUP -> BackupSection(s)
                    SEC_GENERAL -> {
                        var auto by remember { mutableStateOf(s.store.autostart) }
                        Focusable({ auto = !auto; s.store.autostart = auto; if (auto) s.askOverlayPermission() }) {
                            Label((if (auto) "● " else "○ ") + stringResource(R.string.autostart))
                        }
                        if (auto && s.needsOverlayPermission()) Text(stringResource(R.string.autostart_permission), color = Color(0xFFFFC107), fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

/** QR code of the phone-input page, with its address written under it for typing by hand. */
@Composable
private fun PhoneInput(url: String?) {
    Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (url == null) { Text(stringResource(R.string.phone_input_unavailable), color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp); return@Column }
        Text(stringResource(R.string.phone_input), color = Color.White, fontSize = 15.sp)
        QrCode(url, Modifier.size(200.dp))
        Text(url.removePrefix("http://"), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1, softWrap = false) // Q6-11: with the token, so it works typed
    }
}

@Composable
private fun QrCode(text: String, modifier: Modifier) {
    val m = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2)) }
    Canvas(modifier.background(Color.White)) {
        val cell = size.minDimension / m.width
        for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) {
            drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f)) // +0.5 hides seams between cells
        }
    }
}

@Composable
internal fun Dialog(title: String, icon: ImageVector, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xB0000000)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(520.dp).background(Panel, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            IconText(title, icon, Color.White, 22.sp, FontWeight.Bold, iconSize = 24.dp)
            content()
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
            }, Modifier.fillMaxWidth().focusRequester(first)) { Label((if (off) "● " else "○ ") + stringResource(R.string.off), ClosedCaptionDisabledIcon) }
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
                        }, Modifier.fillMaxWidth().then(m)) { Label((if (g.isTrackSelected(i) && !disabled) "● " else "○ ") + label) }
                    }
                }
            }
        }
        Focusable({ s.overlay = Overlay.None }) { Label(stringResource(R.string.close), Icons.Filled.Close) }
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
            Row { Text(k, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.width(220.dp)); Text(value, color = Color.White) }
        }
        Focusable({ s.overlay = Overlay.None }, Modifier.focusRequester(first)) { Label(stringResource(R.string.close), Icons.Filled.Close) }
    }
}

/** FHD / HD / SD quality tag; nothing when the quality is unknown. */
@Composable
internal fun QualityBadge(q: String?) {
    if (q == null) return
    Text(
        q, color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = Modifier.background(if (q == "SD") Color(0xFFB0BEC5) else Accent, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}
