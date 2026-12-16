@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.bkktv.app

import android.content.Context
import android.view.Window
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import kotlin.math.abs
import kotlin.math.roundToInt

/** [Store.decoder]: the device's hardware decoders first (software only as a fallback), or its software decoders first. */
const val DECODER_HW = 0
const val DECODER_SW = 1

/** [Store.buffer]: how much of the stream is held ahead. Short starts and zaps faster, long rides out a weak network. */
const val BUFFER_SHORT = 0
const val BUFFER_NORMAL = 1
const val BUFFER_LONG = 2

/** min, max, before first play, after a stall (ms) per [Store.buffer]; Normal is Media3's own default. */
internal fun bufferMs(mode: Int): IntArray = when (mode) {
    BUFFER_SHORT -> intArrayOf(10_000, 20_000, 1_000, 1_500)
    BUFFER_LONG -> intArrayOf(60_000, 120_000, 2_500, 5_000)
    else -> intArrayOf(
        DefaultLoadControl.DEFAULT_MIN_BUFFER_MS, DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
        DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    )
}

fun buildPlayer(ctx: Context, decoder: Int, buffer: Int): ExoPlayer {
    val renderers = DefaultRenderersFactory(ctx).setEnableDecoderFallback(true) // a decoder that fails to start tries the next one
    if (decoder == DECODER_SW) renderers.setMediaCodecSelector { mime, secure, tunneling ->
        // stable sort: software decoders first, hardware ones kept after them for formats software cannot play
        MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling).sortedBy { !it.softwareOnly }
    }
    val (min, max, start, rebuffer) = bufferMs(buffer).toList()
    val load = DefaultLoadControl.Builder().setBufferDurationsMs(min, max, start, rebuffer).build()
    return ExoPlayer.Builder(ctx, renderers).setLoadControl(load).build()
}

/** A display mode as [pickDisplayMode] sees it. */
data class Mode(val id: Int, val width: Int, val height: Int, val hz: Float)

/**
 * The mode to switch to for video at [fps], or null to stay: same resolution as [current], a refresh rate that is a
 * whole multiple of the frame rate (25 fps -> 50 Hz, 23.976 -> 23.976 Hz, 29.97 -> 59.94 Hz). Rates of 48 Hz and up are
 * preferred so 25 fps does not pick a 25 Hz mode where 50 Hz exists; 60 Hz is not taken for 59.94 fps.
 */
fun pickDisplayMode(modes: List<Mode>, current: Mode, fps: Float): Mode? {
    if (fps < 10f || fps > 121f) return null // unknown (Format.NO_VALUE) or not a real frame rate
    val fits = modes.filter { it.width == current.width && it.height == current.height }.mapNotNull { m ->
        val k = (m.hz / fps).roundToInt()
        if (k >= 1 && abs(m.hz - k * fps) / m.hz < 0.0005f) m to k else null
    }
    val best = (fits.filter { it.first.hz >= 48f }.ifEmpty { fits }).minByOrNull { it.second }?.first ?: return null
    return if (best.id == current.id) null else best
}

/** Asks the display for a mode that suits [fps]; the system drops the request by itself when the app leaves the screen. */
@Suppress("DEPRECATION") // Window.getWindowManager().defaultDisplay: Activity.display needs API 30, minSdk is 23
fun matchFrameRate(window: Window, fps: Float) {
    val d = window.windowManager.defaultDisplay
    val toMode = { m: android.view.Display.Mode -> Mode(m.modeId, m.physicalWidth, m.physicalHeight, m.refreshRate) }
    val pick = pickDisplayMode(d.supportedModes.map(toMode), toMode(d.mode), fps) ?: return
    window.attributes = window.attributes.apply { preferredDisplayModeId = pick.id }
}

/** Gives the display back its own mode (AFR turned off). */
fun resetFrameRate(window: Window) {
    if (window.attributes.preferredDisplayModeId != 0) window.attributes = window.attributes.apply { preferredDisplayModeId = 0 }
}
