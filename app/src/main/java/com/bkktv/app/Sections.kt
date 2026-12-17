@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.bkktv.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.Alignment
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background

internal val WifiIcon = vectorIcon( // Material "Wifi"; relative moves after z made absolute
    "Wifi",
    "M1 9l2 2c4.97-4.97 13.03-4.97 18 0l2-2C16.93 2.93 7.08 2.93 1 9zM9 17l3 3 3-3c-1.65-1.66-4.34-1.66-6 0zM5 13l2 2c2.76-2.76 7.24-2.76 10 0l2-2C15.14 9.14 8.87 9.14 5 13z",
)

/** Language of the selected track of [type], for a quick-menu tile; null when none is selected or it has no language. */
private fun selectedLanguage(s: TvState, type: Int): String? {
    if (s.player.trackSelectionParameters.disabledTrackTypes.contains(type)) return null
    val g = s.tracks.groups.firstOrNull { it.type == type && it.isSelected } ?: return null
    val f = (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } ?: return null
    return f.label ?: f.language?.let { Locale.forLanguageTag(it).displayLanguage.takeIf { n -> n.isNotBlank() } }
}

/**
 * The quick menu: tiles along the bottom for what is changed while watching (audio, subtitles, picture size, sleep
 * timer, previous channel, stream info), each showing its current value. Set-once options stay in Settings.
 */
@Composable
internal fun MoreDialog(s: TvState) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val ch = s.current
    val audio = s.tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
    val text = s.tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSupported }
    val off = stringResource(R.string.off)
    val left = ((s.sleepAt - System.currentTimeMillis()) / 60_000 + 1).toInt()
    val v = s.player.videoFormat
    val tiles = buildList {
        if (audio) add(Tile(stringResource(R.string.audio), selectedLanguage(s, C.TRACK_TYPE_AUDIO) ?: "-", AudiotrackIcon) { s.overlay = Overlay.Audio })
        if (text) add(Tile(stringResource(R.string.subtitles), selectedLanguage(s, C.TRACK_TYPE_TEXT) ?: off, ClosedCaptionIcon) { s.overlay = Overlay.Subtitles })
        if (videoTracks(s).size > 1) add(Tile(stringResource(R.string.quality), pickedVideo(s)?.let { (g, i) -> trackLabel(g.getTrackFormat(i), i).substringBefore(" ·") } ?: stringResource(R.string.quality_auto), Icons.Filled.Settings) { s.overlay = Overlay.Quality })
        if (ch != null) add(Tile(stringResource(R.string.aspect), stringResource(when (s.aspectOf(ch)) { ASPECT_ZOOM -> R.string.aspect_zoom; ASPECT_STRETCH -> R.string.aspect_stretch; else -> R.string.aspect_fit_short }), AspectIcon) { s.overlay = Overlay.Aspect })
        add(Tile(stringResource(R.string.sleep_timer), if (s.sleepAt > 0) stringResource(R.string.sleep_left, left) else off, TimerIcon) { s.overlay = Overlay.Sleep })
        s.previous?.let { p -> add(Tile(stringResource(R.string.previous_channel), "${p.number} · ${p.name}", SkipPreviousIcon) { s.overlay = Overlay.None; s.playPrevious() }) }
        add(Tile(stringResource(R.string.stream_info), listOfNotNull(v?.height?.takeIf { it > 0 }?.let { "${it}p" }, v?.codecs?.substringBefore('.')?.uppercase()).joinToString(" · ").ifEmpty { "-" }, Icons.Filled.Info) { s.overlay = Overlay.StreamInfo })
    }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.4f to Color(0xCC000000), 1f to Color(0xCC000000)))
                .padding(start = 48.dp, end = 48.dp, top = 80.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.more), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                if (ch != null) Text("${ch.number} · ${ch.name}", color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp, maxLines = 1)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                tiles.forEachIndexed { i, t ->
                    CompositionLocalProvider(LocalIdleFill provides SurfaceColor.copy(alpha = 0.92f)) {
                        Focusable(t.onClick, Modifier.size(150.dp, 120.dp).then(if (i == 0) Modifier.focusRequester(first) else Modifier)) {
                            Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                Icon(t.icon, contentDescription = null, tint = fg(), modifier = Modifier.size(28.dp))
                                Column {
                                    Text(t.title, color = fg(), fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(t.value, color = fg(0.7f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
            if (s.isTv) Text(stringResource(R.string.quick_hint), color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp)
        }
    }
}

private class Tile(val title: String, val value: String, val icon: ImageVector, val onClick: () -> Unit)

@Composable
internal fun PlayerSection(s: TvState) {
    Hint(stringResource(R.string.decoder_hint))
    for ((mode, label) in listOf(DECODER_HW to R.string.decoder_hw, DECODER_SW to R.string.decoder_sw)) {
        SettingRow(stringResource(label), selected = s.decoderMode == mode) { s.setDecoder(mode) }
    }
    Hint(stringResource(R.string.buffer_hint))
    for ((mode, label) in listOf(BUFFER_SHORT to R.string.buffer_short, BUFFER_NORMAL to R.string.buffer_normal, BUFFER_LONG to R.string.buffer_long)) {
        SettingRow(stringResource(label), selected = s.bufferMode == mode) { s.setBuffer(mode) }
    }
    SettingRow(stringResource(R.string.afr), stringResource(R.string.afr_hint), on = s.afr) { s.toggleAfr() }
}

@Composable
internal fun NetworkSection(s: TvState) {
    Hint(stringResource(R.string.dns_hint)) // above the rows: text after the last row cannot be scrolled to with a remote
    for ((mode, label) in listOf(DNS_SYSTEM to R.string.dns_system, DNS_CLOUDFLARE to R.string.dns_cloudflare, DNS_GOOGLE to R.string.dns_google)) {
        SettingRow(stringResource(label), selected = s.dnsMode == mode) { s.setDns(mode) }
    }
    if (s.dnsMode != DNS_SYSTEM) Hint(stringResource(R.string.dns_note))
}

@Composable
internal fun UpdateSection(s: TvState) {
    val (name, code) = remember { s.appVersion() }
    // Q7-5: a release update would install or update the release app, not this one
    if (LocalContext.current.packageName.endsWith(".debug")) { Hint(stringResource(R.string.update_debug)); return }
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val res = LocalContext.current.resources
    fun error(e: Exception) = res.getString(R.string.update_error, e.message ?: e.javaClass.simpleName)
    SettingRow(stringResource(R.string.update_check), stringResource(R.string.version_current, name, code), Icons.Filled.Refresh) {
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
    }
    status?.let { Hint(it, if (info != null) Accent else Color.White.copy(alpha = 0.8f)) }
    info?.let { u ->
        if (u.notes.isNotBlank()) Text(u.notes, color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp, maxLines = 6, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        SettingRow(stringResource(R.string.update_install), icon = Icons.Filled.PlayArrow) {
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
        }
    }
}

@Composable
internal fun AboutSection() {
    Hint(stringResource(R.string.about_text))
    Hint(stringResource(R.string.about_device, android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL, android.os.Build.VERSION.RELEASE))
    Hint(stringResource(R.string.about_libs))
}
