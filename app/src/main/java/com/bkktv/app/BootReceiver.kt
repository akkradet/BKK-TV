package com.bkktv.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Opens the app when the TV starts, if "Open when the TV turns on" is set in Settings. MainActivity then resumes the
 * last channel by itself. Android 10+ lets a background app start an activity only with "Display over other apps".
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action !in BOOT_ACTIONS || !Store(ctx).autostart) return
        runCatching { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private companion object {
        // QUICKBOOT_POWERON: boxes that resume from a fast-boot image instead of booting
        val BOOT_ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, "android.intent.action.QUICKBOOT_POWERON")
    }
}
