package com.eyeguard.app.prefs

import android.content.Context
import java.util.Calendar

data class UserPreferenceEntry(
    val brightness: Int,
    val count: Int
)

class AppPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("eye_guard_prefs", Context.MODE_PRIVATE)

    var isInitialApproved: Boolean
        get() = prefs.getBoolean("initial_approved", false)
        set(value) = prefs.edit().putBoolean("initial_approved", value).apply()

    var isAutoProtectionEnabled: Boolean
        get() = prefs.getBoolean("auto_protection_enabled", false)
        set(value) = prefs.edit().putBoolean("auto_protection_enabled", value).apply()

    var languageCode: String
        get() = prefs.getString("language_code", "fa") ?: "fa"
        set(value) = prefs.edit().putString("language_code", value).apply()

    var lastManualOverrideTimeMs: Long
        get() = prefs.getLong("last_manual_override_ms", 0L)
        set(value) = prefs.edit().putLong("last_manual_override_ms", value).apply()

    fun getLuxBucket(lux: Float?): String {
        return when {
            lux == null -> "unknown"
            lux < 15f -> "very_dark"
            lux < 80f -> "dim"
            lux < 350f -> "indoor"
            lux < 1000f -> "bright_indoor"
            else -> "outdoor"
        }
    }

    fun getCurrentHourSlot(): Int {
        return Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    }

    private fun buildKey(hourSlot: Int, luxBucket: String): String {
        return "learn_${hourSlot}_$luxBucket"
    }

    fun recordUserBrightness(brightness: Int, lux: Float?) {
        val hourSlot = getCurrentHourSlot()
        val bucket = getLuxBucket(lux)
        val key = buildKey(hourSlot, bucket)
        val raw = prefs.getString(key, null)

        val current = if (raw != null && raw.contains(":")) {
            val parts = raw.split(":")
            val oldBr = parts[0].toIntOrNull() ?: brightness
            val oldCnt = parts[1].toIntOrNull() ?: 1
            UserPreferenceEntry(oldBr, oldCnt)
        } else {
            null
        }

        val nextCount = ((current?.count ?: 0) + 1).coerceAtMost(20)
        val nextBrightness = if (current == null) {
            brightness.coerceIn(25, 245)
        } else {
            (((current.brightness * current.count) + brightness) / (current.count + 1))
                .coerceIn(25, 245)
        }

        prefs.edit()
            .putString(key, "$nextBrightness:$nextCount")
            .putLong("last_manual_override_ms", System.currentTimeMillis())
            .apply()
    }

    fun getLearnedPreference(lux: Float?): UserPreferenceEntry? {
        val key = buildKey(getCurrentHourSlot(), getLuxBucket(lux))
        val raw = prefs.getString(key, null) ?: return null
        val parts = raw.split(":")
        val br = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val cnt = parts.getOrNull(1)?.toIntOrNull() ?: return null
        return UserPreferenceEntry(br, cnt)
    }

    fun clearLearningData() {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith("learn_") }.forEach { editor.remove(it) }
        editor.remove("last_manual_override_ms")
        editor.apply()
    }
}
