package com.eyeguard.app.controller

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.eyeguard.app.prefs.AppPreferences
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.ln

data class EyeComfortProfile(
    val brightness: Int,
    val kelvin: Int,
    val warmthAlpha: Float,
    val lux: Float?
)

class BrightnessController(private val context: Context) {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val lightSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)
    private val prefs = AppPreferences(context)
    private val handler = Handler(Looper.getMainLooper())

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

    fun analyzeAndBuildProfile(ambientLux: Float?): EyeComfortProfile {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

        val (minBrightness, maxBrightness, baseKelvin, maxWarmth) = when (hour) {
            in 6..16 -> ProfileBounds(85, 250, 5200, 0.04f)
            in 17..20 -> ProfileBounds(70, 190, 3700, 0.16f)
            else -> ProfileBounds(52, 135, 2750, 0.24f)
        }

        val normalizedLuxFactor = if (ambientLux == null || ambientLux <= 0f) {
            if (hour in 6..16) 0.55f else 0.25f
        } else {
            val safeLux = ambientLux.coerceAtLeast(1f)
            ((ln(safeLux.toDouble()) / ln(2000.0)).toFloat()).coerceIn(0.05f, 1.0f)
        }

        val adaptiveBrightness = (minBrightness + (maxBrightness - minBrightness) * normalizedLuxFactor)
            .toInt()
            .coerceIn(45, 255)

        val learned = prefs.getLearnedPreference(ambientLux)
        val finalBrightness = if (learned != null) {
            val weight = (learned.count * 0.10f).coerceAtMost(0.35f)
            ((adaptiveBrightness * (1f - weight)) + (learned.brightness * weight))
                .toInt()
                .coerceIn(minBrightness, maxBrightness)
        } else {
            adaptiveBrightness
        }

        val adjustedKelvin = when {
            ambientLux != null && ambientLux < 15f && hour !in 6..16 -> (baseKelvin - 200).coerceAtLeast(2500)
            ambientLux != null && ambientLux > 600f && hour in 6..16 -> (baseKelvin + 400).coerceAtMost(5600)
            else -> baseKelvin
        }

        val adjustedWarmth = (maxWarmth * (1f - (normalizedLuxFactor * 0.45f)))
            .coerceIn(0.0f, 0.26f)

        return EyeComfortProfile(
            brightness = finalBrightness,
            kelvin = adjustedKelvin,
            warmthAlpha = adjustedWarmth,
            lux = ambientLux
        )
    }

    fun applyProfile(profile: EyeComfortProfile): Boolean {
        if (!hasWriteSettingsPermission()) return false
        return try {
            val resolver = context.contentResolver
            Settings.System.putInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val current = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, profile.brightness)
            if (abs(current - profile.brightness) >= 2) {
                Settings.System.putInt(
                    resolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    profile.brightness.coerceIn(45, 255)
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun applyFastFromAmbientLight(onResult: (EyeComfortProfile) -> Unit) {
        if (lightSensor == null) {
            val profile = analyzeAndBuildProfile(null)
            applyProfile(profile)
            onResult(profile)
            return
        }

        var delivered = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                if (delivered) return
                delivered = true
                handler.removeCallbacksAndMessages(null)
                sensorManager.unregisterListener(this)

                val lux = event?.values?.firstOrNull()
                val profile = analyzeAndBuildProfile(lux)
                applyProfile(profile)
                onResult(profile)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        val registered = sensorManager.registerListener(
            listener,
            lightSensor,
            SensorManager.SENSOR_DELAY_FASTEST
        )

        if (!registered) {
            val profile = analyzeAndBuildProfile(null)
            applyProfile(profile)
            onResult(profile)
            return
        }

        handler.postDelayed({
            if (!delivered) {
                delivered = true
                sensorManager.unregisterListener(listener)
                val profile = analyzeAndBuildProfile(null)
                applyProfile(profile)
                onResult(profile)
            }
        }, 1200L)
    }

    fun learnCurrentSystemBrightnessOnce() {
        val current = try {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (_: Exception) {
            return
        }
        if (current < 40) return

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

    private data class ProfileBounds(
        val minBrightness: Int,
        val maxBrightness: Int,
        val baseKelvin: Int,
        val maxWarmth: Float
    )
}
