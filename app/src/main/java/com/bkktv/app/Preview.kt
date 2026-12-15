package com.bkktv.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val AspectIcon = vectorIcon( // Material "AspectRatio"
    "AspectRatio",
    "M19 12h-2v3h-3v2h5v-5zM7 9h3V7H5v5h2V9zM21 3H3c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h18c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zM21 19.01H3V4.99h18v14.02z",
)

internal val BackupIcon = vectorIcon( // Material "SaveAlt"
    "SaveAlt",
    "M19 12v7H5v-7H3v7c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2v-7h-2zM13 12.67l2.59-2.58L17 11.5l-5 5-5-5 1.41-1.41L11 12.67V3h2z",
)

/** Picture fit for the current channel; remembered per channel. */
@Composable
internal fun AspectDialog(s: TvState) {
    val ch = s.current
    if (ch == null) { s.overlay = Overlay.None; return }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val cur = s.aspectOf(ch)
    Dialog(stringResource(R.string.aspect), AspectIcon) {
        for ((mode, label) in listOf(ASPECT_FIT to R.string.aspect_fit, ASPECT_ZOOM to R.string.aspect_zoom, ASPECT_STRETCH to R.string.aspect_stretch)) {
            Focusable({ s.setAspect(ch, mode); s.overlay = Overlay.None }, Modifier.fillMaxWidth().then(if (mode == cur) Modifier.focusRequester(first) else Modifier)) {
                Label((if (mode == cur) "● " else "○ ") + stringResource(label), color = if (mode == cur) Accent else Color.White)
            }
        }
        Text(stringResource(R.string.aspect_hint), color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
    }
}

/** Settings > Backup: save every setting to a file and load it back (Android's file picker), or from a phone on TVs. */
@Composable
internal fun BackupSection(s: TvState) {
    val ctx = LocalContext.current
    val res = ctx.resources
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    fun failed(e: Exception) = res.getString(R.string.backup_error, e.message ?: e.javaClass.simpleName)
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            val text = s.backupText()
            scope.launch {
                status = try {
                    withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) } }
                    res.getString(R.string.backup_saved)
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) }
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = try {
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)!!.use { CappedInputStream(it, REMOTE_MAX_UPLOAD.toLong()).readBytes().toString(Charsets.UTF_8) }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { status = failed(e); null }
            if (text != null) { if (s.restoreBackup(text)) s.overlay = Overlay.None else status = res.getString(R.string.backup_not_ours) }
        }
    }
    val canPick = remember { hasFilePicker(ctx) }
    Text(stringResource(R.string.backup_hint), color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp)
    if (canPick) {
        Focusable({ save.launch("bkktv-backup.txt") }) { Label(stringResource(R.string.backup_save), BackupIcon) }
        Focusable({ open.launch(arrayOf("text/plain", "application/octet-stream", "*/*")) }) { Label(stringResource(R.string.backup_restore), Icons.Filled.Refresh) }
    } else if (!s.isTv) Text(stringResource(R.string.backup_no_picker), color = Color(0xFFFFC107), fontSize = 15.sp)
    if (s.isTv) {
        Text(stringResource(if (canPick) R.string.backup_phone else R.string.backup_phone_only), color = Color.White.copy(alpha = if (canPick) 0.6f else 0.9f), fontSize = if (canPick) 13.sp else 15.sp)
        if (!canPick) Focusable({ s.settingsSection = 1 }) { Label(stringResource(R.string.section_phone), PhoneIcon) }
    }
    status?.let { Text(it, color = Accent, fontSize = 15.sp) }
}

/**
 * True when a real document picker answers OPEN_DOCUMENT. Android TV ships a stub (framework package stubs) that
 * only cancels, so a picker there would silently do nothing.
 */
internal fun hasFilePicker(ctx: android.content.Context): Boolean {
    val i = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("*/*")
    val pkg = ctx.packageManager.resolveActivity(i, 0)?.activityInfo?.packageName ?: return false
    return !pkg.contains("stubs", ignoreCase = true)
}

/** What is on the channel focused in the channel list, shown beside the list. */
@Composable
internal fun ChannelPreview(s: TvState, ch: Channel, now: Long, modifier: Modifier) {
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val prog = s.epg?.current(ch, now)
    val next = s.epg?.next(ch, now)
    Column(modifier.background(Panel, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AsyncImage(ch.logo, null, s.images, Modifier.size(64.dp), contentScale = ContentScale.Fit)
            Column {
                Text("${ch.number}  ${ch.name}", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                ch.group?.let { Text(it, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp) }
            }
        }
        if (prog == null) Text(stringResource(R.string.no_program), color = Color.White.copy(alpha = 0.6f), fontSize = 15.sp)
        else {
            Text(prog.title, color = Color(0xFFCCE9FF), fontSize = 17.sp, maxLines = 2)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(fmt.format(Date(prog.start)), color = Color.White, fontSize = 13.sp)
                LinearProgressIndicator(
                    progress = { ((now - prog.start).toFloat() / (prog.stop - prog.start)).coerceIn(0f, 1f) },
                    modifier = Modifier.weight(1f).height(5.dp), color = Accent, trackColor = Color.White.copy(alpha = 0.25f),
                )
                Text(fmt.format(Date(prog.stop)), color = Color.White, fontSize = 13.sp)
            }
        }
        next?.let { Text(stringResource(R.string.next_program, fmt.format(Date(it.start)), it.title), color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp, maxLines = 2) }
        Text(stringResource(R.string.preview_hint), color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
    }
}
