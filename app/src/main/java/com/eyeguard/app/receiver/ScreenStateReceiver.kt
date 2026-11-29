package com.eyeguard.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.eyeguard.app.controller.BrightnessController
import com.eyeguard.app.prefs.AppPreferences

class ScreenStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = AppPreferences(context)
        if (!prefs.isAutoProtectionEnabled) return

        when (intent.action) {
            Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                BrightnessController(context).applyOnceFromSensorOrFallback(respectGracePeriod = true)
            }
            Intent.ACTION_SCREEN_OFF -> {
            }
        }
    }
}
