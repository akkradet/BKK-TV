package com.bkktv.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val WifiIcon = vectorIcon( // Material "Wifi"; relative moves after z made absolute
    "Wifi",
    "M1 9l2 2c4.97-4.97 13.03-4.97 18 0l2-2C16.93 2.93 7.08 2.93 1 9zM9 17l3 3 3-3c-1.65-1.66-4.34-1.66-6 0zM5 13l2 2c2.76-2.76 7.24-2.76 10 0l2-2C15.14 9.14 8.87 9.14 5 13z",
)

/** The less used playback controls, out of the info bar: previous channel, sleep timer, audio, subtitles, stream info. */
@Composable
internal fun MoreDialog(s: TvState) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val audio = s.tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
    val text = s.tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSupported }
    val left = ((s.sleepAt - System.currentTimeMillis()) / 60_000 + 1).toInt()
    val sleepText = if (s.sleepAt > 0) stringResource(R.string.sleep_left, left) else stringResource(R.string.sleep_timer)
    val rows = buildList {
        if (s.previous != null) add(Triple(stringResource(R.string.previous_channel), SkipPreviousIcon) { s.overlay = Overlay.None; s.playPrevious(); Unit })
        add(Triple(sleepText, TimerIcon) { s.overlay = Overlay.Sleep })
        if (audio) add(Triple(stringResource(R.string.audio), AudiotrackIcon) { s.overlay = Overlay.Audio })
        if (text) add(Triple(stringResource(R.string.subtitles), ClosedCaptionIcon) { s.overlay = Overlay.Subtitles })
        if (s.current != null) add(Triple(stringResource(R.string.aspect), AspectIcon) { s.overlay = Overlay.Aspect })
        add(Triple(stringResource(R.string.stream_info), Icons.Filled.Info) { s.overlay = Overlay.StreamInfo })
    }
    Dialog(stringResource(R.string.more), Icons.Filled.MoreVert) {
        rows.forEachIndexed { i, (label, icon, action) ->
            Focusable(action, Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier)) { Label(label, icon) }
        }
    }
}

@Composable
internal fun NetworkSection(s: TvState) {
    Text(stringResource(R.string.dns_hint), color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp)
    for ((mode, label) in listOf(DNS_SYSTEM to R.string.dns_system, DNS_CLOUDFLARE to R.string.dns_cloudflare, DNS_GOOGLE to R.string.dns_google)) {
        val on = s.dnsMode == mode
        Focusable({ s.setDns(mode) }, Modifier.fillMaxWidth()) { Label((if (on) "● " else "○ ") + stringResource(label), color = if (on) Accent else Color.White) }
    }
    if (s.dnsMode != DNS_SYSTEM) Text(stringResource(R.string.dns_note), color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
}

@Composable
internal fun UpdateSection(s: TvState) {
    val (name, code) = remember { s.appVersion() }
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val res = LocalContext.current.resources
    fun error(e: Exception) = res.getString(R.string.update_error, e.message ?: e.javaClass.simpleName)
    Text(stringResource(R.string.version_current, name, code), color = Color.White, fontSize = 17.sp)
    Focusable({
        if (!busy) {
            busy = true; info = null; status = res.getString(R.string.update_checking)
            scope.launch {
                status = try {
                    val u = checkUpdate()
                    if (u.versionCode > code) { info = u; res.getString(R.string.update_available, u.versionName) } else res.getString(R.string.update_none)
                } catch (e: CancellationException) { throw e } catch (e: NoReleaseException) {
                    res.getString(R.string.update_none)
                } catch (e: Exception) { error(e) }
                busy = false
            }
        }
    }) { Label(stringResource(R.string.update_check), Icons.Filled.Refresh) }
    status?.let { Text(it, color = if (info != null) Accent else Color.White.copy(alpha = 0.8f), fontSize = 16.sp) }
    info?.let { u ->
        if (u.notes.isNotBlank()) Text(u.notes, color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp, maxLines = 6)
        Focusable({
            if (!busy) {
                busy = true; status = res.getString(R.string.update_downloading)
                scope.launch {
                    status = try {
                        val f = s.updateFile()
                        downloadApk(u, f)
                        if (s.installApk(f)) null else res.getString(R.string.update_allow)
                    } catch (e: CancellationException) { throw e } catch (e: ChecksumException) {
                        res.getString(R.string.update_bad_file)
                    } catch (e: Exception) { error(e) }
                    busy = false
                }
            }
        }) { Label(stringResource(R.string.update_install), Icons.Filled.PlayArrow) }
    }
}

@Composable
internal fun AboutSection(s: TvState) {
    val (name, code) = remember { s.appVersion() }
    Text(stringResource(R.string.app_name) + "   " + stringResource(R.string.version_current, name, code), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    Text(stringResource(R.string.about_text), color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp)
    Text(
        stringResource(R.string.about_device, android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL, android.os.Build.VERSION.RELEASE),
        color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp,
    )
    Text(stringResource(R.string.about_libs), color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
}
