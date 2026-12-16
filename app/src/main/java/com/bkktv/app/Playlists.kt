package com.bkktv.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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

/*
 * Playlists, after TV IPTV players: Settings > Playlists lists every saved playlist (a check on the ones that are on,
 * all of which show as one channel list); picking one opens its page, and "Add playlist" walks through link, check
 * and name, saving nothing until the last step.
 */

internal val PlaylistIcon = vectorIcon("PlaylistPlay", "M19 9H2v2h17V9zm0-4H2v2h17V5zM2 15h13v-2H2v2zm15-2v6l5-3-5-3z") // Material "PlaylistPlay"
internal val LinkIcon = vectorIcon( // Material "Link"
    "Link",
    "M3.9 12c0-1.71 1.39-3.1 3.1-3.1h4V7H7c-2.76 0-5 2.24-5 5s2.24 5 5 5h4v-1.9H7c-1.71 0-3.1-1.39-3.1-3.1zM8 13h8v-2H8v2zM17 7h-4v1.9h4c1.71 0 3.1 1.39 3.1 3.1s-1.39 3.1-3.1 3.1h-4V17h4c2.76 0 5-2.24 5-5s-2.24-5-5-5z",
)

/** "tv.example.com · 88 channels", "Off" or "Could not load" under a playlist's name. */
@Composable
internal fun playlistSummary(s: TvState, pr: Profile): String {
    val host = hostOf(s.store.playlistUrlOf(pr.id)).takeIf { pr.name.isNotEmpty() }.orEmpty() // an unnamed one is already called by its host
    val state = when {
        !pr.enabled -> stringResource(R.string.playlist_off)
        else -> s.playlistStatus[pr.id]?.fold({ stringResource(R.string.channels_n, it) }, { stringResource(R.string.playlist_failed) })
    }
    return listOfNotNull(host.ifEmpty { null }, state).joinToString(" · ")
}

/** A full-screen page in the Settings look: a title, a line under it, then its options. */
@Composable
private fun Page(title: String, subtitle: String?, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalIdleFill provides Color.Transparent) {
        Box(Modifier.fillMaxSize().background(ScreenColor), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 760.dp).fillMaxWidth().upDownStays().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 32.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp))
                if (subtitle != null) Text(subtitle, color = Color.White.copy(alpha = 0.65f), fontSize = 15.sp, modifier = Modifier.padding(start = 16.dp, bottom = 12.dp))
                content()
            }
        }
    }
}

/** One playlist: on or off, its name and links, reload, delete. BACK goes to Settings. */
@Composable
internal fun PlaylistPage(s: TvState) {
    val id = s.pageId
    val pr = s.profiles.firstOrNull { it.id == id } ?: run { LaunchedEffect(Unit) { s.closePlaylistPage() }; return }
    val url = s.store.playlistUrlOf(id)
    val epg = s.store.epgUrlOf(id)
    var confirm by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val rows = remember { EditField.entries.associateWith { FocusRequester() } }
    // the row the text dialog was opened from, when coming back from it; else the first one
    LaunchedEffect(Unit) { val back = s.returnField; s.returnField = null; runCatching { (back?.let(rows::getValue) ?: first).requestFocus() } }
    @Composable fun EditRow(f: EditField, title: String, value: String, icon: ImageVector) =
        Focusable({ s.edit(f) }, Modifier.fillMaxWidth().focusRequester(rows.getValue(f))) { OptionRow(title, value, icon) }
    Page(s.playlistName(id), playlistSummary(s, pr)) {
        Focusable({ s.setPlaylistOn(id, !pr.enabled) }, Modifier.fillMaxWidth().focusRequester(first)) {
            OptionRow(stringResource(R.string.playlist_on), icon = PlaylistIcon, on = pr.enabled)
        }
        EditRow(EditField.Name, stringResource(R.string.playlist_name), pr.name.ifEmpty { hostOf(url) }, Icons.Filled.Edit)
        EditRow(EditField.Url, stringResource(R.string.playlist_url), maskUrl(url), LinkIcon)
        EditRow(EditField.Epg, stringResource(R.string.epg_url), maskUrl(epg).ifEmpty { stringResource(R.string.epg_from_playlist) }, Icons.Filled.DateRange)
        if (exposesCredentials(url) || exposesCredentials(epg)) Hint(stringResource(R.string.cleartext_credentials_warning), Warn)
        s.playlistStatus[id]?.exceptionOrNull()?.let { e -> Hint(stringResource(R.string.load_error, e.message ?: e.javaClass.simpleName), Warn) }
        if (pr.enabled && id in s.epgLeftOut) Hint(stringResource(R.string.epg_left_out, EPG_MAX_URLS), Warn)
        if (pr.enabled) SettingRow(stringResource(R.string.reload_all), icon = Icons.Filled.Refresh) { s.overlay = Overlay.None; s.reload() } // reloads them all
        SettingRow(stringResource(if (confirm) R.string.delete_confirm else R.string.delete_playlist), icon = Icons.Filled.Delete) {
            if (confirm) { s.overlay = Overlay.Settings; s.returnRow = ADD_ROW; s.deletePlaylist(id) } else confirm = true
        }
        if (!s.isTv) SettingRow(stringResource(R.string.close), icon = Icons.Filled.Close) { s.closePlaylistPage() }
    }
}

/** Adding a playlist in three steps: link, a check that it loads (with its channel count), then a name. */
@Composable
internal fun AddPlaylistScreen(s: TvState) {
    val ctx = LocalContext.current
    var step by s::addStep
    var link by remember { mutableStateOf(TextFieldValue("")) }
    var name by remember { mutableStateOf(TextFieldValue("")) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember(step) { mutableStateOf<Result<Int>?>(null) } // the check's answer; null while it runs (and on each visit)
    val url = link.text.trim()
    val field = remember { FocusRequester() }
    val button = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    LaunchedEffect(step, found) { runCatching { if (step == 1) button.requestFocus() else field.requestFocus() } }
    LaunchedEffect(step) {
        if (step != 1) return@LaunchedEffect
        found = s.probePlaylist(url).mapCatching { n -> if (n == 0) throw IllegalStateException(ctx.getString(R.string.no_channels_found)) else n }
    }
    fun next() {
        error = null
        when (step) {
            0 -> error = when {
                !isHttpUrl(url) -> ctx.getString(R.string.link_invalid)
                s.profiles.size >= MAX_PLAYLISTS -> ctx.getString(R.string.playlists_full, MAX_PLAYLISTS)
                s.profiles.any { s.store.playlistUrlOf(it.id) == url } -> ctx.getString(R.string.link_duplicate)
                else -> null
            }.also { if (it == null) step = 1 }
            1 -> if (found?.isSuccess == true) { if (name.text.isEmpty()) hostOf(url).let { name = TextFieldValue(it, TextRange(it.length)) }; step = 2 }
            2 -> {
                val first = s.profiles.none { it.enabled } // nothing was playing: go and watch it
                s.addPlaylist(url, name.text)
                if (first) s.overlay = Overlay.None else s.closeAddPlaylist()
            }
        }
    }
    val steps = listOf(R.string.add_step_link, R.string.add_step_check, R.string.add_step_name)
    Page(stringResource(R.string.add_playlist), stringResource(steps[step])) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // where the steps are: done and current in the accent colour
            Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in steps.indices) Box(Modifier.weight(1f).height(4.dp).background(if (i <= step) Accent else Color.White.copy(alpha = 0.18f), RoundedCornerShape(2.dp)))
            }
            when (step) {
                0 -> {
                    OutlinedTextField(
                        link, { link = it; error = null }, Modifier.fillMaxWidth().focusRequester(field).upDownLeaves(fm), singleLine = true,
                        label = { Text(stringResource(R.string.playlist_url)) }, placeholder = { Text("https://") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next), keyboardActions = KeyboardActions(onNext = { next() }),
                    )
                    if (exposesCredentials(url)) IconText(stringResource(R.string.cleartext_credentials_warning), Icons.Filled.Warning, Warn, 14.sp, iconSize = 18.dp)
                    if (s.isTv) Text(stringResource(R.string.add_phone_hint), color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp)
                }
                1 -> {
                    Text(maskUrl(url), color = Color.White.copy(alpha = 0.65f), fontSize = 15.sp)
                    val f = found
                    when {
                        f == null -> Text(stringResource(R.string.checking), color = Color.White, fontSize = 18.sp)
                        f.isSuccess -> Text(stringResource(R.string.found_channels, f.getOrThrow()), color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        else -> f.exceptionOrNull()?.let { e -> IconText(stringResource(R.string.link_failed, e.message ?: e.javaClass.simpleName), Icons.Filled.Warning, Warn, 16.sp, iconSize = 20.dp) }
                    }
                }
                else -> {
                    OutlinedTextField(
                        name, { name = it }, Modifier.fillMaxWidth().focusRequester(field).upDownLeaves(fm), singleLine = true,
                        label = { Text(stringResource(R.string.playlist_name)) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { next() }),
                    )
                    Text(stringResource(R.string.playlist_name_hint), color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp)
                }
            }
            error?.let { IconText(it, Icons.Filled.Warning, Warn, 15.sp, iconSize = 18.dp) }
            // buttons keep their fill; the page's transparent idle fill is for its option rows
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { CompositionLocalProvider(LocalIdleFill provides ButtonFill) {
                val ready = step != 1 || found?.isSuccess == true
                if (ready) Focusable({ next() }, Modifier.focusRequester(button)) {
                    Label(stringResource(if (step == 2) R.string.done else R.string.next), if (step == 2) Icons.Filled.Check else Icons.AutoMirrored.Filled.ArrowForward)
                }
                if (step > 0) Focusable({ step -= 1; error = null }, if (ready) Modifier else Modifier.focusRequester(button)) {
                    Label(stringResource(if (step == 1) R.string.change_link else R.string.back), if (step == 1) Icons.Filled.Edit else Icons.AutoMirrored.Filled.ArrowBack)
                }
                Focusable({ s.closeAddPlaylist() }) { Label(stringResource(R.string.cancel), Icons.Filled.Close) }
            } }
        }
    }
}

/** Typing a playlist's link, guide link or name. The keyboard's Done key saves; BACK or Cancel keeps it as it was. */
@Composable
internal fun PlaylistTextDialog(s: TvState) {
    val id = s.pageId
    val f = s.editField
    val saved = when (f) {
        EditField.Url -> s.store.playlistUrlOf(id)
        EditField.Epg -> s.store.epgUrlOf(id)
        EditField.Name -> s.profiles.firstOrNull { it.id == id }?.name.orEmpty()
    }
    var value by remember { mutableStateOf(TextFieldValue(saved, TextRange(saved.length))) } // cursor at the end
    var error by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val text = value.text.trim()
    val field = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    fun save() {
        if (text == saved) { s.closeEdit(); return }
        when (f) {
            EditField.Name -> s.renamePlaylist(id, text)
            EditField.Url -> { if (!isHttpUrl(text)) { error = ctx.getString(R.string.link_invalid); return }; s.setPlaylistUrl(id, text) }
            EditField.Epg -> { if (text.isNotEmpty() && !isHttpUrl(text)) { error = ctx.getString(R.string.link_invalid); return }; s.setEpgUrl(id, text) }
        }
        s.closeEdit()
    }
    val title = stringResource(when (f) { EditField.Url -> R.string.playlist_url; EditField.Epg -> R.string.epg_url; EditField.Name -> R.string.playlist_name })
    // at the top, clear of the on-screen keyboard
    Box(Modifier.fillMaxSize().background(ScreenColor), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value, { value = it; error = null }, Modifier.fillMaxWidth().focusRequester(field).upDownLeaves(fm), singleLine = true,
                placeholder = { Text(if (f == EditField.Name) hostOf(s.store.playlistUrlOf(id)) else "https://") },
                keyboardOptions = KeyboardOptions(keyboardType = if (f == EditField.Name) KeyboardType.Text else KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
            )
            if (f == EditField.Epg) Text(stringResource(R.string.epg_blank_hint), color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp)
            if (f != EditField.Name && exposesCredentials(text)) IconText(stringResource(R.string.cleartext_credentials_warning), Icons.Filled.Warning, Warn, 14.sp, iconSize = 18.dp)
            error?.let { IconText(it, Icons.Filled.Warning, Warn, 15.sp, iconSize = 18.dp) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Focusable({ save() }) { Label(stringResource(R.string.save), Icons.Filled.Check) }
                Focusable({ s.closeEdit() }) { Label(stringResource(R.string.cancel), Icons.Filled.Close) }
            }
        }
    }
}
