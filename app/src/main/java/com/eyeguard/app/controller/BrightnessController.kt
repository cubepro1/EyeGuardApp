package com.eyeguard.app.controller

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.eyeguard.app.prefs.AppPreferences
import java.util.Calendar
import kotlin.math.abs

class BrightnessController(private val context: Context) {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val lightSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)
    private val prefs = AppPreferences(context)

    fun hasWriteSettingsPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.System.canWrite(context)
        } else {
            true
        }
    }

    fun requestWriteSettingsIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_DISPLAY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun calculateSafeBaseBrightness(ambientLux: Float?): Int {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isNightHours = hour >= 22 || hour < 6

        val baseBrightness = when {
            ambientLux == null -> if (isNightHours) 45 else 135
            ambientLux < 15f -> 35
            ambientLux < 80f -> 85
            ambientLux < 350f -> 140
            ambientLux < 1000f -> 190
            else -> 235
        }

        return if (isNightHours) {
            (baseBrightness * 0.65f).toInt().coerceIn(20, 140)
        } else {
            baseBrightness.coerceIn(30, 255)
        }
    }

    fun calculatePersonalizedTarget(ambientLux: Float?): Int {
        val base = calculateSafeBaseBrightness(ambientLux)
        val learned = prefs.getLearnedPreference(ambientLux) ?: return base
        val weight = (learned.count * 0.15f).coerceAtMost(0.60f)
        val combined = (base * (1f - weight)) + (learned.brightness * weight)
        return combined.toInt().coerceIn(25, 245)
    }

    fun isInManualGracePeriod(): Boolean {
        val elapsed = System.currentTimeMillis() - prefs.lastManualOverrideTimeMs
        return elapsed in 0..30_000L
    }

    fun applyExclusiveBrightness(targetBrightness: Int, respectGracePeriod: Boolean = true): Boolean {
        if (!hasWriteSettingsPermission()) return false
        if (respectGracePeriod && isInManualGracePeriod()) return true

        return try {
            val resolver = context.contentResolver
            Settings.System.putInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val current = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, targetBrightness)
            if (abs(current - targetBrightness) >= 4) {
                Settings.System.putInt(
                    resolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    targetBrightness.coerceIn(1, 255)
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun applyOnceFromSensorOrFallback(respectGracePeriod: Boolean = true) {
        if (!hasWriteSettingsPermission()) return
        if (respectGracePeriod && isInManualGracePeriod()) return

        if (lightSensor == null) {
            applyExclusiveBrightness(calculatePersonalizedTarget(null), respectGracePeriod)
            return
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val lux = event?.values?.firstOrNull()
                applyExclusiveBrightness(calculatePersonalizedTarget(lux), respectGracePeriod)
                sensorManager.unregisterListener(this)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        val registered = sensorManager.registerListener(
            listener,
            lightSensor,
            SensorManager.SENSOR_DELAY_NORMAL
        )
        if (!registered) {
            applyExclusiveBrightness(calculatePersonalizedTarget(null), respectGracePeriod)
        }
    }

    fun learnCurrentSystemBrightnessOnce() {
        val current = try {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (_: Exception) {
            return
        }

        if (lightSensor == null) {
            prefs.recordUserBrightness(current, null)
            return
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val lux = event?.values?.firstOrNull()
                prefs.recordUserBrightness(current, lux)
                sensorManager.unregisterListener(this)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        val registered = sensorManager.registerListener(
            listener,
            lightSensor,
            SensorManager.SENSOR_DELAY_NORMAL
        )
        if (!registered) {
            prefs.recordUserBrightness(current, null)
        }
    }
}
