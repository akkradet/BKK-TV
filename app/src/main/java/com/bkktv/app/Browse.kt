package com.bkktv.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Path data from Material Icons (Apache 2.0); relative moves after z rewritten as absolute (see SkipPreviousIcon).
internal val HistoryIcon = vectorIcon(
    "History",
    "M13 3c-4.97 0-9 4.03-9 9H1l3.89 3.89.07.14L9 12H6c0-3.87 3.13-7 7-7s7 3.13 7 7-3.13 7-7 7c-1.93 0-3.68-.79-4.94-2.06l-1.42 1.42C8.27 19.99 10.51 21 13 21c4.97 0 9-4.03 9-9s-4.03-9-9-9zM12 8v5l4.28 2.54.72-1.21-3.5-2.08V8H12z",
)
internal val VisibilityOffIcon = vectorIcon(
    "VisibilityOff",
    "M12 7c2.76 0 5 2.24 5 5 0 .65-.13 1.26-.36 1.83l2.92 2.92c1.51-1.26 2.7-2.89 3.43-4.75-1.73-4.39-6-7.5-11-7.5-1.4 0-2.74.25-3.98.7l2.16 2.16C10.74 7.13 11.35 7 12 7zM2 4.27l2.28 2.28.46.46C3.08 8.3 1.78 10.02 1 12c1.73 4.39 6 7.5 11 7.5 1.55 0 3.03-.3 4.38-.84l.42.42L19.73 22 21 20.73 3.27 3 2 4.27zM7.53 9.8l1.55 1.55c-.05.21-.08.43-.08.65 0 1.66 1.34 3 3 3 .22 0 .44-.03.65-.08l1.55 1.55c-.67.33-1.41.53-2.2.53-2.76 0-5-2.24-5-5 0-.79.2-1.53.53-2.2zM11.84 9.02l3.15 3.15.02-.16c0-1.66-1.34-3-3-3l-.17.01z",
)

private const val HOUR = 3_600_000L
private const val GUIDE_WINDOW_MS = 3 * HOUR // the hours shown across the screen at once
private const val NO_DATA = Long.MIN_VALUE // the focus id of a row's "no guide data" cell
private val GUIDE_LABEL = 220.dp
private val GUIDE_ROW = 56.dp

/**
 * TV guide: channels down, time across. LEFT/RIGHT past the edge moves the 3-hour window by an hour, UP/DOWN goes to
 * the programme above or below, OK plays the channel. The window reaches back 2 h and ahead 30 h (what the EPG keeps).
 */
@Composable
internal fun GuideScreen(s: TvState) {
    val list = s.list()
    val epg = s.epg
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dayFmt = remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    val minStart = floorHalfHour(now - 2 * HOUR)
    val maxStart = floorHalfHour(now + 30 * HOUR)
    var winStart by remember { mutableLongStateOf(floorHalfHour(now) - HOUR / 2) }
    val winEnd = winStart + GUIDE_WINDOW_MS
    var focused by remember { mutableStateOf<Pair<Channel, Programme?>?>(null) }
    var note by remember { mutableStateOf<Int?>(null) } // "reminder set" after OK on a future programme
    LaunchedEffect(note) { if (note != null) { delay(2500); note = null } }
    var pending by remember { mutableStateOf<Pair<String, Long>?>(null) } // channel key and programme start to focus
    val state = rememberLazyListState()
    LaunchedEffect(Unit) {
        if (list.isEmpty()) return@LaunchedEffect
        val i = list.indexOfFirst { it.key == s.current?.key }.coerceAtLeast(0)
        state.scrollToItem(maxOf(i - 3, 0))
        pending = list[i].key to (epg?.current(list[i], now)?.start ?: NO_DATA)
    }

    /** The programme to focus in a row after the window moved to [ws]: the first from [from] on, else the first shown. */
    fun pick(all: List<Programme>, from: Long, ws: Long): Long {
        val shown = all.filter { it.stop > ws && it.start < ws + GUIDE_WINDOW_MS }
        return (shown.firstOrNull { it.start >= from } ?: shown.firstOrNull())?.start ?: NO_DATA
    }

    fun shift(ch: Channel, p: Programme?, right: Boolean) {
        val all = epg?.schedule(ch).orEmpty()
        val ws = if (right) {
            val next = p?.let { cur -> all.firstOrNull { it.start >= cur.stop } }
            var w = winStart + HOUR
            if (next != null && next.start >= w + GUIDE_WINDOW_MS) w = floorHalfHour(next.start) - HOUR / 2 // a long programme
            w.coerceAtMost(maxStart)
        } else (winStart - HOUR).coerceAtLeast(minStart)
        if (ws == winStart) return
        winStart = ws
        pending = ch.key to if (right) pick(all, p?.stop ?: ws, ws) else {
            val prev = p?.let { cur -> all.lastOrNull { it.stop <= cur.start && it.stop > ws } }
            prev?.start ?: pick(all, ws, ws)
        }
    }

    Box(Modifier.fillMaxSize().background(ScreenColor)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp)) {
            // details of the focused programme
            Column(Modifier.height(92.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    IconText(stringResource(R.string.guide), Icons.Filled.DateRange, Color.White, 22.sp, FontWeight.Bold, iconSize = 24.dp)
                    Text(note?.let { stringResource(it) } ?: stringResource(R.string.guide_hint), color = if (note != null) Accent else Color.White.copy(alpha = 0.6f), fontSize = 14.sp)
                }
                val (fch, fp) = focused ?: (null to null)
                if (fch != null) {
                    Text(
                        fp?.title ?: stringResource(R.string.no_program), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    val time = fp?.let {
                        val day = if (dayFmt.format(Date(it.start)) != dayFmt.format(Date(now))) dayFmt.format(Date(it.start)) + "  " else ""
                        day + fmt.format(Date(it.start)) + " – " + fmt.format(Date(it.stop))
                    }
                    Text(listOfNotNull("${fch.number}  ${fch.name}", time).joinToString("   ·   "), color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp, maxLines = 1)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val area = maxWidth - GUIDE_LABEL
                val perMs = area.value / GUIDE_WINDOW_MS
                fun x(t: Long) = ((t - winStart) * perMs).dp
                Column {
                    // time ruler, every 30 minutes
                    Row(Modifier.height(28.dp)) {
                        Text(dayFmt.format(Date(winStart)), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.width(GUIDE_LABEL))
                        Box(Modifier.width(area).fillMaxHeight()) {
                            var t = winStart
                            while (t < winEnd) {
                                Text(fmt.format(Date(t)), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.offset(x = x(t)))
                                t += HOUR / 2
                            }
                        }
                    }
                    if (list.isEmpty()) Text(stringResource(R.string.no_favorites), color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(8.dp))
                    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(list, key = { it.key }) { ch ->
                            Row(Modifier.height(GUIDE_ROW)) {
                                Row(
                                    Modifier.width(GUIDE_LABEL).fillMaxHeight().padding(end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    AsyncImage(ch.logo, null, s.images, Modifier.size(32.dp), contentScale = ContentScale.Fit)
                                    Text(
                                        "${ch.number}  ${ch.name}", color = if (ch.key == s.current?.key) Accent else Color.White, fontSize = 15.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Box(Modifier.width(area).fillMaxHeight()) {
                                    val shown = epg?.schedule(ch).orEmpty().filter { it.stop > winStart && it.start < winEnd }
                                    val cells: List<Programme?> = shown.ifEmpty { listOf(null) }
                                    if (now in winStart until winEnd) Box(Modifier.offset(x = x(now)).width(2.dp).fillMaxHeight().background(Accent)) // under the cells, so it does not cross their titles
                                    for (p in cells) {
                                        val start = p?.start?.coerceAtLeast(winStart) ?: winStart
                                        val stop = p?.stop?.coerceAtMost(winEnd) ?: winEnd
                                        val id = p?.start ?: NO_DATA
                                        val fr = remember { FocusRequester() }
                                        LaunchedEffect(pending) { if (pending == ch.key to id) { runCatching { fr.requestFocus() }; pending = null } }
                                        Focusable(
                                            // a programme not yet on: OK sets (or clears) a reminder instead of switching
                                            onClick = {
                                                if (p != null && p.start > now) note = if (s.toggleReminder(ch, p)) R.string.reminder_set else R.string.reminder_removed
                                                else s.playFrom(ch)
                                            },
                                            modifier = Modifier.offset(x = x(start)).width((x(stop) - x(start) - 3.dp).coerceAtLeast(4.dp)).fillMaxHeight()
                                                .focusRequester(fr).onFocusChanged { if (it.isFocused) focused = ch to p },
                                            onKey = { e ->
                                                when {
                                                    e.down(Key.DirectionRight) && (p == null || p.stop >= winEnd) -> { shift(ch, p, right = true); true }
                                                    e.down(Key.DirectionLeft) && (p == null || p.start <= winStart) -> { shift(ch, p, right = false); true }
                                                    else -> false
                                                }
                                            },
                                        ) {
                                            val live = p != null && now >= p.start && now < p.stop
                                            if (p != null && s.hasReminder(ch, p)) Icon(
                                                Icons.Filled.Notifications, contentDescription = null, tint = accent(),
                                                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(14.dp),
                                            )
                                            Text(
                                                p?.title ?: stringResource(R.string.no_program),
                                                color = fg(if (p == null) 0.6f else if (live) 1f else 0.8f),
                                                fontSize = 14.sp, fontWeight = if (live) FontWeight.Bold else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 8.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Search: channel names and numbers, and the titles of programmes not yet over. OK plays the channel. */
@Composable
internal fun SearchScreen(s: TvState) {
    var query by remember { mutableStateOf("") }
    var channels by remember { mutableStateOf(emptyList<Channel>()) }
    var programmes by remember { mutableStateOf(emptyList<Pair<Channel, Programme>>()) }
    val field = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    fun toResults() = runCatching { firstResult.requestFocus() }.isSuccess // false when there are no results
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    LaunchedEffect(query) {
        delay(250) // typing on a remote is slow; search once it pauses
        val visible = s.visible()
        val epg = s.epg
        val now = System.currentTimeMillis()
        val (c, p) = withContext(Dispatchers.Default) {
            searchChannels(visible, query).take(50) to (epg?.search(query, visible, now).orEmpty())
        }
        channels = c; programmes = p
    }
    Box(Modifier.fillMaxSize().background(ScreenColor), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.width(760.dp).padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IconText(stringResource(R.string.search), Icons.Filled.Search, Color.White, 22.sp, FontWeight.Bold, iconSize = 24.dp)
            OutlinedTextField(
                query, { query = it },
                // a text field keeps DOWN for itself, so step into the results by hand
                Modifier.fillMaxWidth().focusRequester(field).onPreviewKeyEvent { e -> e.down(Key.DirectionDown) && toResults() },
                placeholder = { Text(stringResource(R.string.search_hint)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { toResults() }),
            )
            if (query.isNotBlank() && channels.isEmpty() && programmes.isEmpty()) Text(stringResource(R.string.no_results), color = Color.White.copy(alpha = 0.7f))
            val nowLabel = stringResource(R.string.now_on)
            CompositionLocalProvider(LocalIdleFill provides Color.Transparent) { LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(channels, key = { "c" + it.key }) { ch ->
                    Focusable({ s.playFrom(ch) }, Modifier.fillMaxWidth().then(if (ch == channels.first()) Modifier.focusRequester(firstResult) else Modifier)) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AsyncImage(ch.logo, null, s.images, Modifier.size(32.dp), contentScale = ContentScale.Fit)
                            Text("${ch.number}", color = fg(0.6f), fontSize = 14.sp, modifier = Modifier.width(40.dp))
                            Text(ch.name, color = fg(), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            ch.group?.let { Text(s.groupLabel(it), color = fg(0.6f), fontSize = 13.sp, maxLines = 1) }
                        }
                    }
                }
                items(programmes, key = { (ch, p) -> "p" + ch.key + p.start }) { (ch, p) ->
                    val first = channels.isEmpty() && p == programmes.first().second && ch == programmes.first().first
                    Focusable({ s.playFrom(ch) }, Modifier.fillMaxWidth().then(if (first) Modifier.focusRequester(firstResult) else Modifier)) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val live = System.currentTimeMillis() >= p.start
                            Text(if (live) nowLabel else fmt.format(Date(p.start)), color = if (live) accent() else fg(0.7f), fontSize = 14.sp, modifier = Modifier.width(82.dp))
                            Text(p.title, color = fg(), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("${ch.number}  ${ch.name}", color = fg(0.6f), fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            } }
        }
    }
}

/** Held OK on a channel in the list: move, favourite, hide the channel or its group. */
@Composable
internal fun ChannelMenu(s: TvState) {
    val ch = s.menuChannel ?: return
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val canMove = s.tab != TAB_RECENT // the recent tab is ordered by time
    Dialog("${ch.number}  ${ch.name}", HistoryIcon.takeIf { s.tab == TAB_RECENT } ?: Icons.Filled.Star) {
        if (canMove) Focusable({ s.overlay = Overlay.Sidebar; s.moving = ch.key }, Modifier.fillMaxWidth().focusRequester(first)) {
            Label(stringResource(R.string.move_channel), SwapVertIcon)
        }
        val fav = ch.key in s.favorites
        Focusable({ s.toggleFavorite(ch); s.overlay = Overlay.Sidebar }, Modifier.fillMaxWidth().then(if (canMove) Modifier else Modifier.focusRequester(first))) {
            Label(stringResource(if (fav) R.string.unfavorite else R.string.favorite), if (fav) Icons.Filled.Star else StarBorderIcon)
        }
        Focusable({ s.hide(ch); s.overlay = Overlay.Sidebar }, Modifier.fillMaxWidth()) { Label(stringResource(R.string.hide_channel), VisibilityOffIcon) }
        ch.group?.let { g ->
            Focusable({ s.hideGroup(g); s.overlay = Overlay.Sidebar }, Modifier.fillMaxWidth()) { Label(stringResource(R.string.hide_group, s.groupLabel(g)), FolderIcon) }
            Focusable({ s.toggleGroupLock(g) }, Modifier.fillMaxWidth()) {
                Label(stringResource(if (g in s.lockedGroups) R.string.unlock_group else R.string.lock_group, s.groupLabel(g)), Icons.Filled.Lock)
            }
        }
        Focusable({ s.overlay = Overlay.Sidebar }) { Label(stringResource(R.string.close), Icons.Filled.Close) }
    }
}

/** Hidden channels and groups; OK shows one again. Opened from Settings. */
@Composable
internal fun HiddenList(s: TvState) {
    val groups = s.hiddenGroups.sorted()
    val chs = s.channels.filter { it.key in s.hidden }
    val first = remember { FocusRequester() }
    LaunchedEffect(groups.size + chs.size) { runCatching { first.requestFocus() } } // again after one is shown, as it leaves the list
    Dialog(stringResource(R.string.hidden_title), VisibilityOffIcon) {
        if (groups.isEmpty() && chs.isEmpty()) Text(stringResource(R.string.hidden_empty), color = Color.White.copy(alpha = 0.7f))
        else Text(stringResource(R.string.unhide_hint), color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp)
        LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(groups, key = { "g$it" }) { g ->
                Focusable({ s.unhideGroup(g) }, Modifier.fillMaxWidth().then(if (g == groups.first()) Modifier.focusRequester(first) else Modifier)) {
                    Label(stringResource(R.string.group_label, s.groupLabel(g)), FolderIcon)
                }
            }
            items(chs, key = { "c" + it.key }) { ch ->
                Focusable({ s.unhide(ch.key) }, Modifier.fillMaxWidth().then(if (groups.isEmpty() && ch == chs.first()) Modifier.focusRequester(first) else Modifier)) {
                    Label("${ch.number}  ${ch.name}" + (s.keyCaption(ch.key)?.let { "  ·  $it" } ?: ""))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Focusable({ s.overlay = Overlay.Settings }, if (groups.isEmpty() && chs.isEmpty()) Modifier.focusRequester(first) else Modifier) {
            Label(stringResource(R.string.close), Icons.Filled.Close)
        }
    }
}
