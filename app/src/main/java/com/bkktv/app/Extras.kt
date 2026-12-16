package com.bkktv.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Material Icons "Timer" (Apache 2.0); relative moves after z rewritten as absolute (see SkipPreviousIcon).
internal val TimerIcon = vectorIcon(
    "Timer",
    "M15 1H9v2h6V1zM11 14h2V8h-2v6zM19.03 7.39l1.42-1.42c-.43-.51-.9-.99-1.41-1.41l-1.42 1.42C16.07 4.74 14.12 4 12 4c-4.97 0-9 4.03-9 9s4.02 9 9 9 9-4.03 9-9c0-2.12-.74-4.07-1.97-5.61zM12 20c-3.87 0-7-3.13-7-7s3.13-7 7-7 7 3.13 7 7-3.13 7-7 7z",
)

/** Four digits from the remote's number keys or the on-screen pad (for remotes without numbers, or a mouse). */
@Composable
internal fun PinDialog(s: TvState) {
    var entered by remember(s.pinMode) { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    fun add(d: Int) {
        if (entered.length >= 4) return
        entered += d
        if (entered.length == 4) { val pin = entered; entered = ""; error = s.submitPin(pin) }
    }
    val title = when (s.pinMode) { PinMode.Verify -> R.string.pin_enter; PinMode.New -> R.string.pin_new; PinMode.Confirm -> R.string.pin_confirm }
    Dialog(stringResource(title), Icons.Filled.Lock) {
        Column(
            Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                val d = e.digit()
                when {
                    d != null -> { if (e.type == KeyEventType.KeyDown) add(d); true }
                    e.key == Key.Backspace || e.key == Key.Delete -> { if (e.type == KeyEventType.KeyDown) entered = entered.dropLast(1); true }
                    else -> false
                }
            },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("●".repeat(entered.length) + "○".repeat(4 - entered.length), color = Color.White, fontSize = 34.sp, letterSpacing = 12.sp)
            error?.let { Text(stringResource(it), color = Color(0xFFFFC107), fontSize = 15.sp) }
            val keys = listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9), listOf(-1, 0, -2))
            for (row in keys) CompositionLocalProvider(LocalIdleFill provides ButtonFill) { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (k in row) Focusable(
                    {
                        when (k) { -1 -> entered = entered.dropLast(1); -2 -> s.back(); else -> add(k) }
                    },
                    Modifier.width(96.dp).then(if (k == 1) Modifier.focusRequester(first) else Modifier),
                ) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text(when (k) { -1 -> "⌫"; -2 -> "✕"; else -> "$k" }, color = fg(), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }
            } }
        }
    }
}

@Composable
internal fun SleepDialog(s: TvState) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Dialog(stringResource(R.string.sleep_timer), TimerIcon) {
        if (s.sleepAt > 0) {
            val left = ((s.sleepAt - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1).toInt()
            Text(stringResource(R.string.sleep_left, left), color = Accent, fontSize = 16.sp)
        }
        for (m in listOf(0, 15, 30, 60, 90, 120)) {
            Focusable({ s.setSleep(m); s.overlay = Overlay.None }, Modifier.fillMaxWidth().then(if (m == 0) Modifier.focusRequester(first) else Modifier)) {
                Label(if (m == 0) stringResource(R.string.off) else stringResource(R.string.sleep_minutes, m))
            }
        }
    }
}

/** The saved playlists: OK switches, Delete (pressed twice) removes one; the one in use cannot be deleted. */
@Composable
internal fun PlaylistsDialog(s: TvState) {
    val first = remember { FocusRequester() }
    var confirm by remember { mutableStateOf<Int?>(null) } // the playlist whose Delete was pressed once
    val add = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val active = s.store.active
    Dialog(stringResource(R.string.playlists_title), Icons.AutoMirrored.Filled.List) {
        LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(s.profiles, key = { it.id }) { pr ->
                val i = s.profiles.indexOf(pr)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val last = pr == s.profiles.last() // DOWN from the last one goes to Add, not to the nearer Close
                    Focusable({ s.openProfile(pr.id) }, Modifier.weight(1f).then(if (pr.id == active) Modifier.focusRequester(first) else Modifier)
                        .then(if (last) Modifier.focusProperties { down = add } else Modifier)) {
                        val url = s.store.playlistUrlOf(pr.id)
                        val name = pr.name.ifEmpty { hostOf(url) }.ifEmpty { stringResource(R.string.playlist_n, i + 1) }
                        OptionRow(name, if (url.isEmpty()) stringResource(R.string.no_link_yet) else null, selected = pr.id == active)
                    }
                    if (pr.id != active) Focusable({ if (confirm == pr.id) { confirm = null; s.deleteProfile(pr.id) } else confirm = pr.id }) {
                        Label(stringResource(if (confirm == pr.id) R.string.delete_confirm else R.string.delete), Icons.Filled.Delete)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Focusable({ s.addProfile() }, Modifier.focusRequester(add)) { Label(stringResource(R.string.add_playlist), Icons.Filled.Add) }
            Focusable({ s.overlay = Overlay.Settings }) { Label(stringResource(R.string.close), Icons.Filled.Close) }
        }
    }
}

/** "news.example.com" from a playlist URL, without any login in it. */
internal fun hostOf(url: String) = maskUrl(url).substringAfter("://").removeSuffix("/…")

/** A reminder that has come due: watch the channel or dismiss. Closes itself after a minute. */
@Composable
internal fun ReminderDialog(s: TvState) {
    val r = s.dueReminder ?: return
    val first = remember { FocusRequester() }
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    LaunchedEffect(r) { runCatching { first.requestFocus() }; delay(60_000); s.dismissReminder() }
    Dialog(stringResource(R.string.reminder_title), Icons.Filled.Notifications) {
        Text(r.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(fmt.format(Date(r.start)) + "   ·   " + r.channel, color = Color.White.copy(alpha = 0.8f), fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Focusable({ s.watchReminder() }, Modifier.focusRequester(first)) { Label(stringResource(R.string.watch), Icons.Filled.PlayArrow) }
            Focusable({ s.dismissReminder() }) { Label(stringResource(R.string.close), Icons.Filled.Close) }
        }
    }
}
