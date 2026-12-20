package com.walleye001.flipcal2

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.io.IOException

internal object OnboardingState {
    private const val HANDLED = "setup_guide_handled"

    fun claimFirstLaunch(context: Context): Boolean {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(HANDLED, false)) return false
        val info = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
            throw IOException("Could not determine app installation", e)
        }
        if (info.firstInstallTime <= 0 || info.lastUpdateTime <= 0) {
            android.util.Log.w("Onboarding", "Installation timestamps unavailable; setup remains available in Settings")
        }
        val freshInstall = info.firstInstallTime > 0 && info.firstInstallTime == info.lastUpdateTime
        if (!prefs.edit().putBoolean(HANDLED, true).commit()) {
            throw IOException("Could not record first-launch setup state")
        }
        return freshInstall
    }
}

class OnboardingActivity : AppCompatActivity() {
    private lateinit var softKeys: SoftKeyBar
    private var step = 0
    private var initialTheme = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        CalendarSettings.applyTheme(this)
        super.onCreate(savedInstanceState)
        initialTheme = savedInstanceState?.getInt("initialTheme") ?: CalendarSettings.themeIndex(this)
        step = savedInstanceState?.getInt("step") ?: 0
        setContentView(R.layout.activity_onboarding)
        installDpadFocusHighlight()
        softKeys = SoftKeyBar(this)
        CalendarSettings.bindViewPreferences(this) {}
        findViewById<Button>(R.id.btnGuideNext).setOnClickListener {
            if (step == 3) complete() else showStep(step + 1)
        }
        findViewById<Button>(R.id.btnGuideSkipStep).setOnClickListener { showStep(step + 1) }
        findViewById<Button>(R.id.btnGuideSkipAll).setOnClickListener { complete() }
        findViewById<Button>(R.id.btnGuideCalendars).setOnClickListener {
            startActivity(Intent(this, IcsFeedManagerActivity::class.java))
        }
        findViewById<Button>(R.id.btnGuideAccounts).setOnClickListener {
            startActivity(Intent(this, OptionsActivity::class.java).putExtra(OptionsActivity.EXTRA_OPEN_ACCOUNTS, true))
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (step == 0) complete() else showStep(step - 1)
            }
        })
        showStep(step)
    }

    private fun showStep(value: Int) {
        step = value
        val titles = listOf("Welcome to flipcal2", "Make it yours", "Add your calendars", "You're ready")
        val messages = listOf(
            "Your calendars. Your flip phone.\n\nUse the D-pad and OK. Device calendars work offline without an account. Every setup step is optional.",
            "Choose how the calendar opens and a theme. You can change these later under Settings > View > Preferences.",
            "Use device calendars, subscribe to iCal feeds, or connect Google and experimental iCloud. Accounts are optional; enter credentials only on your device.",
            "Use +New to make plans. Settings > Calendars controls sync and notifications. Reopen this guide under Settings > About > Help."
        )
        findViewById<TextView>(R.id.tvGuideTitle).text = titles[step]
        findViewById<TextView>(R.id.tvGuideText).text = messages[step]
        findViewById<TextView>(R.id.tvGuideProgress).text = "${step + 1} / 4"
        findViewById<View>(R.id.guidePreferences).visibility = if (step == 1) View.VISIBLE else View.GONE
        findViewById<View>(R.id.guideCalendars).visibility = if (step == 2) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnGuideSkipStep).visibility = if (step in 1..2) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btnGuideNext).apply {
            text = if (step == 3) "Finish" else "Next"
            requestFocus()
        }
        softKeys.set("Skip setup", { complete() }, if (step == 3) "Finish" else "Next", {
            findViewById<Button>(R.id.btnGuideNext).performClick()
        })
        findViewById<android.widget.ScrollView>(R.id.guideScroll).scrollTo(0, 0)
    }

    private fun complete() {
        setResult(RESULT_OK, Intent().putExtra(CalendarSettings.KEY_THEME, CalendarSettings.themeIndex(this) != initialTheme))
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("step", step)
        outState.putInt("initialTheme", initialTheme)
        super.onSaveInstanceState(outState)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (::softKeys.isInitialized && softKeys.dispatch(event)) true else super.dispatchKeyEvent(event)
}
