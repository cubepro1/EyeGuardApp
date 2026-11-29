package com.eyeguard.app

import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.eyeguard.app.controller.BrightnessController
import com.eyeguard.app.prefs.AppPreferences
import com.eyeguard.app.receiver.ScreenStateReceiver
import com.google.android.material.switchmaterial.SwitchMaterial

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: AppPreferences
    private lateinit var controller: BrightnessController
    private var screenReceiver: ScreenStateReceiver? = null
    private var brightnessObserver: ContentObserver? = null
    private var isInternalUpdate = false

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = AppPreferences(this)
        applyAppLanguage(prefs.languageCode)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        controller = BrightnessController(this)

        val tvStatus = findViewById<TextView>(R.id.tvStatus)
        val tvInitialHint = findViewById<TextView>(R.id.tvInitialHint)
        val btnApproveInitial = findViewById<Button>(R.id.btnApproveInitial)
        val switchAuto = findViewById<SwitchMaterial>(R.id.switchAutoProtection)
        val btnToggleLang = findViewById<Button>(R.id.btnToggleLanguage)
        val btnPermission = findViewById<Button>(R.id.btnGrantPermission)

        fun refreshUi() {
            val hasPerm = controller.hasWriteSettingsPermission()
            btnPermission.visibility = if (hasPerm) View.GONE else View.VISIBLE

            if (!prefs.isInitialApproved) {
                tvInitialHint.visibility = View.VISIBLE
                btnApproveInitial.visibility = View.VISIBLE
            } else {
                tvInitialHint.visibility = View.GONE
                btnApproveInitial.visibility = View.GONE
            }

            switchAuto.isChecked = prefs.isAutoProtectionEnabled
            tvStatus.text = if (prefs.isAutoProtectionEnabled) {
                getString(R.string.status_active)
            } else {
                getString(R.string.status_manual)
            }
        }

        btnApproveInitial.setOnClickListener {
            if (!controller.hasWriteSettingsPermission()) {
                startActivity(controller.requestWriteSettingsIntent())
                return@setOnClickListener
            }
            prefs.isInitialApproved = true
            prefs.isAutoProtectionEnabled = true
            applyBrightnessSafely(respectGracePeriod = false)
            registerScreenReceiverIfNeeded()
            registerBrightnessObserverIfNeeded()
            refreshUi()
        }

        switchAuto.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked && !controller.hasWriteSettingsPermission()) {
                switchAuto.isChecked = false
                startActivity(controller.requestWriteSettingsIntent())
                return@setOnCheckedChangeListener
            }
            prefs.isAutoProtectionEnabled = isChecked
            if (isChecked) {
                prefs.isInitialApproved = true
                applyBrightnessSafely(respectGracePeriod = false)
                registerScreenReceiverIfNeeded()
                registerBrightnessObserverIfNeeded()
            } else {
                unregisterScreenReceiverSafely()
                unregisterBrightnessObserverSafely()
            }
            refreshUi()
        }

        btnToggleLang.setOnClickListener {
            val nextLang = if (prefs.languageCode == "fa") "en" else "fa"
            prefs.languageCode = nextLang
            applyAppLanguage(nextLang)
            recreate()
        }

        btnPermission.setOnClickListener {
            startActivity(controller.requestWriteSettingsIntent())
        }

        if (prefs.isAutoProtectionEnabled && controller.hasWriteSettingsPermission()) {
            applyBrightnessSafely(respectGracePeriod = true)
            registerScreenReceiverIfNeeded()
            registerBrightnessObserverIfNeeded()
        }

        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        if (prefs.isAutoProtectionEnabled && controller.hasWriteSettingsPermission()) {
            applyBrightnessSafely(respectGracePeriod = true)
            registerScreenReceiverIfNeeded()
            registerBrightnessObserverIfNeeded()
        }
    }

    override fun onDestroy() {
        unregisterScreenReceiverSafely()
        unregisterBrightnessObserverSafely()
        super.onDestroy()
    }

    private fun applyBrightnessSafely(respectGracePeriod: Boolean) {
        isInternalUpdate = true
        controller.applyOnceFromSensorOrFallback(respectGracePeriod)
        Handler(Looper.getMainLooper()).postDelayed({
            isInternalUpdate = false
        }, 600L)
    }

    private fun registerBrightnessObserverIfNeeded() {
        if (brightnessObserver != null) return
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                super.onChange(selfChange)
                if (!isInternalUpdate && prefs.isAutoProtectionEnabled) {
                    controller.learnCurrentSystemBrightnessOnce()
                }
            }
        }
        contentResolver.registerContentObserver(
            Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
            false,
            observer
        )
        brightnessObserver = observer
    }

    private fun unregisterBrightnessObserverSafely() {
        brightnessObserver?.let {
            try {
                contentResolver.unregisterContentObserver(it)
            } catch (_: Exception) {
            }
        }
        brightnessObserver = null
    }

    private fun registerScreenReceiverIfNeeded() {
        if (screenReceiver != null) return
        val receiver = ScreenStateReceiver()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }
        screenReceiver = receiver
    }

    private fun unregisterScreenReceiverSafely() {
        screenReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        screenReceiver = null
    }

    private fun applyAppLanguage(langCode: String) {
        val locales = LocaleListCompat.forLanguageTags(langCode)
        AppCompatDelegate.setApplicationLocales(locales)
    }
}
