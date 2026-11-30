package com.eyeguard.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ScreenStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == Intent.ACTION_SCREEN_OFF) {
            // با خاموش شدن صفحه، جلسه فعال در صورت باز بودن فعالیت متوقف می‌شود
        }
    }
}
