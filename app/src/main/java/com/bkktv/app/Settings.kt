package com.bkktv.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter


internal val LockOpenIcon = vectorIcon( // Material "LockOpen"
    "LockOpen",
    "M12 17c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zM18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6h1.9c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zM18 20H6V10h12v10z",
)
internal val PowerIcon = vectorIcon( // Material "PowerSettingsNew"
    "PowerSettingsNew",
    "M13 3h-2v10h2V3zM17.83 5.17l-1.42 1.42C17.99 7.86 19 9.81 19 12c0 3.87-3.13 7-7 7s-7-3.13-7-7c0-2.19 1.01-4.14 2.58-5.42L6.17 5.17C4.23 6.82 3 9.26 3 12c0 4.97 4.03 9 9 9s9-4.03 9-9c0-2.74-1.23-5.18-3.17-6.83z",
)
internal val PhoneIcon = vectorIcon( // Material "PhoneAndroid"; relative moves after z made absolute
    "PhoneAndroid",
    "M16 1H8C6.34 1 5 2.34 5 4v16c0 1.66 1.34 3 3 3h8c1.66 0 3-1.34 3-3V4c0-1.66-1.34-3-3-3zM14 21h-4v-1h4v1zM17.25 18H6.75V4h10.5v14z",
)

/**
 * Settings in sections: the list on the left picks one (by focus, as on TV settings screens), its options are on the
 * right. OK or RIGHT on a section steps into it; BACK closes Settings. The section is kept while a sub-screen
 * (Playlists, Hidden, PIN, URL) is open, so BACK from there lands where the user was.
 */
@Composable
internal fun SettingsScreen(s: TvState) {
    val options = remember { FocusRequester() } // the right side; focusing it lands on the first option
    // the phone page lives only while Settings is open and "Phone input" is on
    DisposableEffect(s.phoneQr) { if (s.phoneQr) s.startRemote(); onDispose { s.stopRemote() } }
    DisposableEffect(Unit) { onDispose { s.phoneQr = false } }
    val sections = listOf(
        SEC_PLAYLIST to (R.string.playlists_title to Icons.AutoMirrored.Filled.List),
        SEC_CHANNELS to (R.string.section_channels to Icons.Filled.Lock),
        SEC_PLAYER to (R.string.section_player to Icons.Filled.PlayArrow),
        SEC_GENERAL to (R.string.section_general to Icons.Filled.Settings),
        SEC_BACKUP to (R.string.section_backup to BackupIcon),
        SEC_ABOUT to (R.string.section_about to Icons.Filled.Info),
    )
    val sec = s.settingsSection
    val pinSet = remember(s.pinVersion) { s.store.hasPin }
    // the current state of each section, under its name
    val summary = mapOf(
        SEC_PLAYLIST to stringResource(R.string.playlists_summary, s.profiles.size, s.channels.size),
        SEC_CHANNELS to listOfNotNull(stringResource(R.string.hidden_summary, s.hidden.size + s.hiddenGroups.size), if (pinSet) stringResource(R.string.pin_on) else null).joinToString(" · "),
        SEC_PLAYER to listOfNotNull(stringResource(if (s.decoderMode == DECODER_SW) R.string.decoder_sw else R.string.decoder_hw_short), if (s.afr) "AFR" else null).joinToString(" · "),
        SEC_GENERAL to listOfNotNull(if (s.store.autostart) stringResource(R.string.autostart_short) else null, "DNS: " + when (s.dnsMode) { DNS_CLOUDFLARE -> "Cloudflare"; DNS_GOOGLE -> "Google"; else -> stringResource(R.string.dns_system) }).joinToString(" · "),
        SEC_ABOUT to remember { s.appVersion().first },
    )
    val reqs = remember { sections.associate { it.first to FocusRequester() } }
    // on opening, and when a row inside the options switches the section (Backup > Phone input), whose row then
    // leaves the screen and would take the remote's focus with it (Q7-1)
    LaunchedEffect(sec) { runCatching { reqs.getValue(sec).requestFocus() } }

    // on a TV a panel from the right edge, the channel playing beside it; a phone screen is too small to share
    CompositionLocalProvider(LocalIdleFill provides Color.Transparent) { Row(Modifier.fillMaxSize()) {
        if (s.isTv) Spacer(Modifier.weight(0.3f))
        Row(Modifier.weight(0.7f).fillMaxHeight().background(ScreenColor.copy(alpha = 0.97f))) {
            Column(
                Modifier.width(260.dp).fillMaxHeight().background(SurfaceColor).verticalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 8.dp, top = 28.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(stringResource(R.string.settings), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, bottom = 16.dp))
                for ((id, label) in sections) {
                    val (text, icon) = label
                    Focusable(
                        // a mouse or touch click does not move focus, so it picks the section itself; OK on the
                        // focused (already shown) section steps into its options
                        { if (id == sec) options.requestFocus() else { s.settingsSection = id; runCatching { reqs.getValue(id).requestFocus() } } },
                        Modifier.fillMaxWidth().focusRequester(reqs.getValue(id)).onFocusChanged { if (it.isFocused) s.settingsSection = id },
                        // to the first option, not to whichever is level with this section
                        onKey = { e -> e.down(Key.DirectionRight) && runCatching { options.requestFocus() }.isSuccess },
                        selected = id == sec,
                    ) { OptionRow(stringResource(text), summary[id], icon = icon) }
                }
                // BACK closes Settings on a TV; a phone may have no back button in sight
                if (!s.isTv) Focusable({ s.overlay = Overlay.None }, Modifier.fillMaxWidth().padding(top = 12.dp)) { OptionRow(stringResource(R.string.close), icon = Icons.Filled.Close) }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    .focusRequester(options).upDownStays().focusGroup()
                    .verticalScroll(rememberScrollState())
                    // LEFT goes back to this section in the list, not to whichever entry lines up with the focused option
                    .onPreviewKeyEvent { e -> e.down(Key.DirectionLeft) && runCatching { reqs.getValue(sec).requestFocus() }.isSuccess }
                    .padding(start = 12.dp, end = 20.dp, top = 28.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(stringResource(sections.first { it.first == sec }.second.first), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, bottom = 12.dp))
                when (sec) {
                    SEC_PLAYLIST -> PlaylistSection(s)
                    SEC_CHANNELS -> {
                        val lockSet = remember(s.pinVersion) { s.store.lockSettings }
                        SettingRow(stringResource(R.string.hidden_title), stringResource(R.string.count_items, s.hidden.size + s.hiddenGroups.size), VisibilityOffIcon) { s.overlay = Overlay.Hidden }
                        SettingRow(stringResource(if (pinSet) R.string.pin_change else R.string.pin_set), icon = Icons.Filled.Lock) { s.startNewPin() }
                        if (pinSet) {
                            SettingRow(stringResource(R.string.lock_settings), icon = Icons.Filled.Settings, on = lockSet) { s.toggleLockSettings() }
                            SettingRow(stringResource(R.string.pin_remove), icon = LockOpenIcon) { s.removePin() }
                        }
                        Hint(stringResource(R.string.channels_hint))
                        Hint(stringResource(R.string.pin_hint))
                    }
                    SEC_GENERAL -> {
                        var auto by remember { mutableStateOf(s.store.autostart) }
                        SettingRow(stringResource(R.string.autostart), icon = PowerIcon, on = auto) { auto = !auto; s.store.autostart = auto; if (auto) s.askOverlayPermission() }
                        if (auto && s.needsOverlayPermission()) Hint(stringResource(R.string.autostart_permission), Warn)
                        Text(stringResource(R.string.section_network), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp))
                        NetworkSection(s)
                    }
                    SEC_PLAYER -> PlayerSection(s)
                    SEC_BACKUP -> BackupSection(s)
                    SEC_ABOUT -> { AboutSection(); UpdateSection(s) } // Q7-3: text after the last row cannot be scrolled to
                }
            }
        }
    } }
}

/** One option in Settings. */
@Composable
internal fun SettingRow(title: String, value: String? = null, icon: ImageVector? = null, on: Boolean? = null, selected: Boolean = false, onClick: () -> Unit) =
    Focusable(onClick, Modifier.fillMaxWidth()) { OptionRow(title, value, icon, on, selected) }

/** Explaining text between the options, in line with their titles. */
@Composable
internal fun Hint(text: String, color: Color = Color.White.copy(alpha = 0.65f)) =
    Text(text, color = color, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))

@Composable
private fun PlaylistSection(s: TvState) {
    val ctx = LocalContext.current
    val canPick = remember { hasFilePicker(ctx) }
    var status by remember { mutableStateOf<String?>(null) }
    val restore = rememberRestorePicker(s) { status = it }
    val none = s.profiles.isEmpty()
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // no playlist yet (a new install, or a reinstall that lost the settings): add one, or bring a backup back
            if (none) Hint(stringResource(when { canPick -> R.string.playlist_empty; s.isTv -> R.string.playlist_empty_phone; else -> R.string.playlist_empty_link }), Accent)
            else if (s.profiles.count { it.enabled } > 1) Hint(stringResource(R.string.playlists_merged_hint))
            // a check on each playlist that is on; OK opens its page
            // Q8-9: back from a playlist page or the add steps, focus returns to the row it was opened from
            val rows = remember { HashMap<Int, FocusRequester>() }
            fun row(id: Int) = rows.getOrPut(id) { FocusRequester() }
            LaunchedEffect(Unit) {
                val back = s.returnRow ?: return@LaunchedEffect
                s.returnRow = null
                withFrameNanos {} // after Settings has put the focus on its section
                runCatching { (rows[back] ?: rows[ADD_ROW])?.requestFocus() }
            }
            for (pr in s.profiles) Focusable({ s.openPlaylist(pr.id) }, Modifier.fillMaxWidth().focusRequester(row(pr.id))) {
                OptionRow(s.playlistName(pr.id), playlistSummary(s, pr), PlaylistIcon, selected = pr.enabled)
            }
            if (s.profiles.size < MAX_PLAYLISTS) Focusable({ s.startAddPlaylist() }, Modifier.fillMaxWidth().focusRequester(row(ADD_ROW))) {
                OptionRow(stringResource(R.string.add_playlist), icon = Icons.Filled.Add)
            } else Hint(stringResource(R.string.playlists_full, MAX_PLAYLISTS))
            if (none && canPick) SettingRow(stringResource(R.string.backup_restore), icon = Icons.Filled.Refresh, onClick = restore)
            status?.let { Hint(it, Accent) }
            if (s.profiles.any { it.enabled }) SettingRow(stringResource(R.string.reload_all), icon = Icons.Filled.Refresh) { s.overlay = Overlay.None; s.reload() }
            if (s.isTv) SettingRow(stringResource(R.string.section_phone), stringResource(R.string.phone_input_hint), icon = PhoneIcon, on = s.phoneQr) { s.phoneQr = !s.phoneQr }
        }
        if (s.isTv && s.phoneQr) PhoneInput(s.remoteUrl)
    }
}

/** QR code of the phone-input page, with its address written under it for typing by hand. */
@Composable
private fun PhoneInput(url: String?) {
    Column(
        Modifier.width(212.dp).background(ButtonFill, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (url == null) { Text(stringResource(R.string.phone_input_unavailable), color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp); return@Column }
        Text(stringResource(R.string.phone_input), color = Color.White, fontSize = 15.sp)
        QrCode(url, Modifier.size(180.dp))
        Text(url.removePrefix("http://"), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp) // Q6-11: with the token, so it works typed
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
