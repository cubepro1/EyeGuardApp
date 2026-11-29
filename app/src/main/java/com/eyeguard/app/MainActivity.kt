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
    private lateinit var warmthOverlay: View
    private val mainHandler = Handler(Looper.getMainLooper())
    private var brightnessObserver: ContentObserver? = null
    private var screenReceiver: ScreenStateReceiver? = null

    private var isActiveInCurrentPhoneSession = false
    private var isInternalUpdate = false

    private val runAutomaticAdaptation = Runnable {
        if (isActiveInCurrentPhoneSession && controller.hasWriteSettingsPermission()) {
            applyAutomaticBrightnessNow()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = AppPreferences(this)
        applyAppLanguage(prefs.languageCode)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        controller = BrightnessController(this)
        warmthOverlay = findViewById(R.id.warmthOverlay)

        val tvStatus = findViewById<TextView>(R.id.tvStatus)
        val tvInitialHint = findViewById<TextView>(R.id.tvInitialHint)
        val btnApproveInitial = findViewById<Button>(R.id.btnApproveInitial)
        val cardInitial = findViewById<View>(R.id.cardInitial)
        val switchAuto = findViewById<SwitchMaterial>(R.id.switchAutoProtection)
        val btnToggleLang = findViewById<Button>(R.id.btnToggleLanguage)
        val btnPermission = findViewById<Button>(R.id.btnGrantPermission)

        fun activateAndApplyAutomatically() {
            prefs.isInitialApproved = true
            prefs.isAutoProtectionEnabled = true
            isActiveInCurrentPhoneSession = true

            mainHandler.removeCallbacks(runAutomaticAdaptation)
            mainHandler.post(runAutomaticAdaptation)

            registerBrightnessObserverIfNeeded()
            registerScreenOffReceiverIfNeeded()
        }

        fun refreshUi() {
            val hasPerm = controller.hasWriteSettingsPermission()
            btnPermission.visibility = if (hasPerm) View.GONE else View.VISIBLE

            cardInitial.visibility = if (!prefs.isInitialApproved) View.VISIBLE else View.GONE

            val activeNow = isActiveInCurrentPhoneSession && prefs.isAutoProtectionEnabled
            switchAuto.isChecked = activeNow
            tvStatus.text = if (activeNow) {
                getString(R.string.status_active)
            } else {
                getString(R.string.status_manual)
            }
            if (!activeNow) {
                warmthOverlay.alpha = 0f
            }
        }

        btnApproveInitial.setOnClickListener {
            if (!controller.hasWriteSettingsPermission()) {
                startActivity(controller.requestWriteSettingsIntent())
                return@setOnClickListener
            }
            activateAndApplyAutomatically()
            refreshUi()
        }

        switchAuto.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked && !controller.hasWriteSettingsPermission()) {
                switchAuto.isChecked = false
                startActivity(controller.requestWriteSettingsIntent())
                return@setOnCheckedChangeListener
            }
            if (isChecked) {
                activateAndApplyAutomatically()
            } else {
                deactivateCompletely()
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

        isActiveInCurrentPhoneSession = false
        refreshUi()
    }

    override fun onStop() {
        deactivateCompletely()
        super.onStop()
    }

    override fun onDestroy() {
        deactivateCompletely()
        super.onDestroy()
    }

    private fun applyAutomaticBrightnessNow() {
        isInternalUpdate = true
        controller.applyFastFromAmbientLight { profile ->
            if (isActiveInCurrentPhoneSession) {
                warmthOverlay.alpha = profile.warmthAlpha
            }
            mainHandler.postDelayed({
                isInternalUpdate = false
            }, 1200L)
        }
    }

    private fun deactivateCompletely() {
        isActiveInCurrentPhoneSession = false
        warmthOverlay.alpha = 0f
        mainHandler.removeCallbacks(runAutomaticAdaptation)
        unregisterBrightnessObserverSafely()
        unregisterScreenReceiverSafely()
    }

    private fun registerBrightnessObserverIfNeeded() {
        if (brightnessObserver != null) return
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                super.onChange(selfChange)
                if (isActiveInCurrentPhoneSession && !isInternalUpdate) {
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

    private fun registerScreenOffReceiverIfNeeded() {
        if (screenReceiver != null) return
        val receiver = ScreenStateReceiver()
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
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
