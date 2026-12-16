package com.bkktv.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The app's look: dark flat surfaces, and the focused control as a white block with dark text.
internal val Accent = Color(0xFF5CC8FF)
internal val ScreenColor = Color(0xFF0F1216) // full-screen pages: opaque, so the picture behind does not disturb reading
internal val SurfaceColor = Color(0xFF161A20)
internal val Panel = SurfaceColor.copy(alpha = 0.96f) // beside or over the picture
internal val Warn = Color(0xFFFFC107)
internal val Ink = Color(0xFF12161B) // text on a focused control
internal val FocusFill = Color(0xFFF1F3F5)
internal val ButtonFill = Color.White.copy(alpha = 0.12f)

/** Fill of a [Focusable] without the focus: buttons have one, rows in lists and menus are plain. */
internal val LocalIdleFill = compositionLocalOf { ButtonFill }

/** Text and icon colour inside a [Focusable]: white, or dark while it has the focus. */
@Composable
internal fun fg(alpha: Float = 1f) = LocalContentColor.current.copy(alpha = alpha)

/** [Accent] inside a [Focusable], darkened on the white focus block so it stays readable. */
@Composable
internal fun accent() = if (LocalContentColor.current == Ink) Color(0xFF005A9E) else Accent

/** How far [p] has run. */
@Composable
internal fun ProgressLine(p: Programme, now: Long, modifier: Modifier, height: Dp = 4.dp, color: Color = Accent, track: Color = Color.White.copy(alpha = 0.25f)) {
    val shape = RoundedCornerShape(height / 2)
    Box(modifier.height(height).background(track, shape)) {
        Box(Modifier.fillMaxWidth(((now - p.start).toFloat() / (p.stop - p.start)).coerceIn(0f, 1f)).fillMaxHeight().background(color, shape))
    }
}

/** Content of a menu or settings row: a title, its current [value] under it, and a switch ([on]) or a tick ([selected]). */
@Composable
internal fun OptionRow(title: String, value: String? = null, icon: ImageVector? = null, on: Boolean? = null, selected: Boolean = false) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, contentDescription = null, tint = fg(0.8f), modifier = Modifier.size(22.dp)); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, color = fg(), fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (value != null) Text(value, color = fg(0.65f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (on != null) Switch(
            on, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp), // the row itself is the control
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF1E88D2), checkedBorderColor = Color.Transparent,
                uncheckedThumbColor = Color.White, uncheckedTrackColor = fg(0.35f), uncheckedBorderColor = Color.Transparent,
            ),
        )
        if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = accent(), modifier = Modifier.padding(start = 12.dp).size(22.dp))
    }
