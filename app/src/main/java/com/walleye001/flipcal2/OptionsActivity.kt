package com.walleye001.flipcal2

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.widget.AdapterView
import android.widget.ScrollView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal const val RELEASES_API_URL = "https://api.github.com/repos/walleye001/flipcal2/releases"

internal fun installedChangelog(fetch: (String) -> JSONObject): String {
    val tag = BuildConfig.FORK_RELEASE_TAG
    val release = fetch("$RELEASES_API_URL/tags/${android.net.Uri.encode(tag)}")
    check(release.optString("tag_name") == tag) { "Installed release does not match $tag" }
    return if (release.isNull("body")) "" else release.getString("body")
}

class OptionsActivity : AppCompatActivity() {

    companion object {
        const val KEY_SHOW_HOLIDAYS = "show_holidays"
        const val KEY_HIDE_FUTURE = "hide_future"
        const val KEY_DAYS_AHEAD = "days_ahead"
        const val DEFAULT_DAYS_AHEAD = 7
        const val OPEN_AGENDA = "open_agenda"
        const val EXTRA_OPEN_ACCOUNTS = "open_accounts"
        const val EXTRA_ACCOUNT_PROVIDER = "account_provider"
        private val googleSettingsExecutor = Executors.newSingleThreadExecutor()
    }

    private lateinit var switchHolidays: Switch
    private lateinit var switchHideFuture: Switch
    private lateinit var tvDaysCount: TextView
    private lateinit var btnDaysDown: Button
    private lateinit var btnDaysUp: Button
    private lateinit var btnConfigureGoogle: Button
    private lateinit var tvUpdateStatus: TextView
    private lateinit var btnCheckUpdates: Button
    private lateinit var softKeys: SoftKeyBar
    private lateinit var importer: IcsImportController
    private var currentPage = R.id.settingsHome
    private var initialTheme = 0
    private var availableTag: String? = null
    private var releaseNotes: String? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val guideLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            updateResult()
            if (result.data?.getBooleanExtra(CalendarSettings.KEY_THEME, false) == true) recreate()
        }
    }

    private var daysAhead = DEFAULT_DAYS_AHEAD
    private var historyDays = CalendarSettings.DEFAULT_HISTORY_DAYS

    override fun onCreate(savedInstanceState: Bundle?) {
        CalendarSettings.applyTheme(this)
        super.onCreate(savedInstanceState)
        importer = IcsImportController(this) { updateResult() }
        setContentView(R.layout.activity_options)
        installDpadFocusHighlight()

        switchHolidays = findViewById(R.id.switchHolidays)
        switchHideFuture = findViewById(R.id.switchHideFuture)
        tvDaysCount = findViewById(R.id.tvDaysCount)
        btnDaysDown = findViewById(R.id.btnDaysDown)
        btnDaysUp = findViewById(R.id.btnDaysUp)
        btnConfigureGoogle = findViewById(R.id.btnConfigureGoogle)
        tvUpdateStatus = findViewById(R.id.tvUpdateStatus)
        btnCheckUpdates = findViewById(R.id.btnCheckUpdates)
        softKeys = SoftKeyBar(this)
        availableTag = savedInstanceState?.getString("availableTag")
        releaseNotes = savedInstanceState?.getString("releaseNotes")
        tvUpdateStatus.text = savedInstanceState?.getString("updateStatus").orEmpty()
        updateSoftKeys()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        findViewById<Button>(R.id.btnAgenda).setOnClickListener {
            updateResult(openAgenda = true)
            finish()
        }
        findViewById<Button>(R.id.btnViewSettings).setOnClickListener { showPage(R.id.settingsView, "View") }
        findViewById<Button>(R.id.btnViewPreferences).setOnClickListener { showPage(R.id.settingsPreferences, "Preferences") }
        findViewById<Button>(R.id.btnAgendaSettings).setOnClickListener { showPage(R.id.settingsAgenda, "Agenda view") }
        findViewById<Button>(R.id.btnGoogleView).setOnClickListener { showPage(R.id.settingsGoogleView, "Google Calendar") }
        findViewById<Button>(R.id.btnIcalView).setOnClickListener { showPage(R.id.settingsIcalView, "iCal feeds") }
        findViewById<Button>(R.id.btnICloudView).setOnClickListener { showPage(R.id.settingsICloudView, "iCloud calendar") }
        findViewById<Button>(R.id.btnDeviceView).setOnClickListener { showPage(R.id.settingsDeviceView, "Device calendars") }
        findViewById<Button>(R.id.btnFeedSettings).setOnClickListener { showPage(R.id.settingsFeeds, "Calendars") }
        findViewById<Button>(R.id.btnNotificationSettings).setOnClickListener { showPage(R.id.settingsNotifications, "Notifications") }
        findViewById<Button>(R.id.btnAccounts).setOnClickListener { showPage(R.id.settingsAccounts, "Accounts") }
        findViewById<Button>(R.id.btnConnectionSettings).setOnClickListener { showPage(R.id.settingsConnections, "Google") }
        findViewById<Button>(R.id.btnICloudAccount).setOnClickListener {
            ICloudManagerUi(this, scope, ICloudAccount.get(this)) {
                Toast.makeText(this, it, Toast.LENGTH_LONG).show()
                updateResult()
            }.open()
        }
        findViewById<Button>(R.id.btnUpdateSettings).setOnClickListener { showPage(R.id.settingsUpdates, "Updates") }
        findViewById<Button>(R.id.btnImportExportSettings).setOnClickListener { showPage(R.id.settingsImportExport, "Import / Export") }
        findViewById<Button>(R.id.btnWriteIcal).setOnClickListener { showPage(R.id.settingsWriteIcal, "iCal workaround") }
        findViewById<Button>(R.id.btnAbout).setOnClickListener { showPage(R.id.settingsAbout, "About") }
        findViewById<Button>(R.id.btnCalendarHelp).setOnClickListener {
            val topics = arrayOf("Accounts & calendars", "Editing & transfers", "Sync & diagnostics", "Setup guide")
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Calendar help")
                .setItems(topics) { _, index ->
                    if (index == 3) guideLauncher.launch(Intent(this, OnboardingActivity::class.java))
                    else {
                        val text = listOf(R.string.calendar_account_help, R.string.calendar_edit_help, R.string.calendar_sync_help)[index]
                        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(topics[index])
                            .setMessage(text).setPositiveButton("Close", null).create().showWithDpadFocusHighlight()
                    }
                }.setNegativeButton("Close", null).create().showWithDpadFocusHighlight()
        }
        findViewById<Button>(R.id.btnImportFile).setOnClickListener { importer.file() }
        findViewById<Button>(R.id.btnReceiveLocalSend).setOnClickListener {
            importer.chooseCalendar { LocalSendReceiveFlow(this) { updateResult() }.receive(it) }
        }
        findViewById<Button>(R.id.btnManageFeeds).setOnClickListener {
            startActivity(Intent(this, IcsFeedManagerActivity::class.java))
        }
        btnConfigureGoogle.setOnClickListener {
            SetupActivity.start(this)
        }

        btnCheckUpdates.setOnClickListener { checkForUpdate(beta = false) }
        btnCheckUpdates.setOnLongClickListener {
            checkForUpdate(beta = true)
            true
        }
        findViewById<Button>(R.id.btnUpdateChangelog).setOnClickListener { showAvailableChangelog() }
        findViewById<Button>(R.id.btnInstalledChangelog).setOnClickListener { showInstalledChangelog() }
        val history = findViewById<TextView>(R.id.tvHistoryCount)
        val sync = findViewById<Spinner>(R.id.spinnerSync)
        fun setChoices(spinner: Spinner, values: List<String>) {
            spinner.adapter = ArrayAdapter(this, R.layout.spinner_item, values).apply {
                setDropDownViewResource(R.layout.spinner_item)
            }
        }
        setChoices(sync, listOf("Off", "15 minutes", "1 hour", "6 hours", "12 hours", "24 hours"))
        findViewById<Button>(R.id.btnFeedAlerts).setOnClickListener { chooseFeedAlerts() }
        findViewById<Button>(R.id.btnSystemNotifications).setOnClickListener {
            val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
            try {
                startActivity(intent)
            } catch (e: android.content.ActivityNotFoundException) {
                Toast.makeText(this, "Notification settings are unavailable", Toast.LENGTH_LONG).show()
            }
        }

        // Load current settings
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        initialTheme = savedInstanceState?.getInt("initialTheme") ?: CalendarSettings.themeIndex(this)
        if (CalendarSettings.themeIndex(this) != initialTheme) updateResult()
        switchHolidays.isChecked = prefs.getBoolean(KEY_SHOW_HOLIDAYS, false)
        switchHideFuture.isChecked = prefs.getBoolean(KEY_HIDE_FUTURE, false)
        val googleEvents = findViewById<Switch>(R.id.switchGoogleEvents)
        val icalEvents = findViewById<Switch>(R.id.switchIcalEvents)
        val iCloudEvents = findViewById<Switch>(R.id.switchICloudEvents)
        val iCloudDiagnostics = findViewById<Switch>(R.id.switchICloudDiagnostics)
        val iCloudAlerts = findViewById<Switch>(R.id.switchICloudAlerts)
        val googleEnabled = findViewById<Switch>(R.id.switchGoogleEnabled)
        googleEvents.isChecked = prefs.getBoolean(CalendarSettings.KEY_SHOW_GOOGLE_EVENTS, true)
        icalEvents.isChecked = prefs.getBoolean(CalendarSettings.KEY_SHOW_ICAL_EVENTS, true)
        iCloudEvents.isChecked = prefs.getBoolean(CalendarSettings.KEY_SHOW_ICLOUD_EVENTS, true)
        iCloudDiagnostics.isChecked = prefs.getBoolean(CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS, false)
        iCloudAlerts.isChecked = ICloudReminders.enabled(this)
        googleEnabled.isChecked = GoogleSettings.enabled(this)
        daysAhead = prefs.getInt(KEY_DAYS_AHEAD, DEFAULT_DAYS_AHEAD)
        tvDaysCount.text = daysAhead.toString()
        historyDays = CalendarSettings.historyDays(this)
        history.text = historyDays.toString()
        val syncIndex = CalendarSettings.syncIntervals.indexOf(CalendarSettings.syncMinutes(this))
        if (syncIndex < 0) {
            Toast.makeText(this, "Invalid saved sync interval; select a new one", Toast.LENGTH_LONG).show()
        } else sync.setSelection(syncIndex)
        CalendarSettings.bindViewPreferences(this) { updateResult() }
        switchHolidays.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(KEY_SHOW_HOLIDAYS, checked).apply()
            updateResult()
        }
        switchHideFuture.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(KEY_HIDE_FUTURE, checked).apply()
            updateResult()
        }
        googleEvents.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(CalendarSettings.KEY_SHOW_GOOGLE_EVENTS, checked).apply()
            updateResult()
        }
        icalEvents.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(CalendarSettings.KEY_SHOW_ICAL_EVENTS, checked).apply()
            updateResult()
        }
        iCloudEvents.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(CalendarSettings.KEY_SHOW_ICLOUD_EVENTS, checked).apply()
            updateResult()
        }
        iCloudDiagnostics.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS, checked).apply()
            updateResult()
        }
        listOf(
            R.id.switchGoogleDiagnostics to CalendarSettings.KEY_SHOW_GOOGLE_DIAGNOSTICS,
            R.id.switchIcalDiagnostics to CalendarSettings.KEY_SHOW_ICAL_DIAGNOSTICS,
            R.id.switchDeviceDiagnostics to CalendarSettings.KEY_SHOW_DEVICE_DIAGNOSTICS
        ).forEach { (id, key) ->
            findViewById<Switch>(id).apply {
                isChecked = prefs.getBoolean(key, false)
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean(key, checked).apply()
                    updateResult()
                }
            }
        }
        iCloudAlerts.setOnCheckedChangeListener { _, checked ->
            ICloudReminders.setEnabled(this, checked)
            updateResult()
        }
        googleEnabled.setOnCheckedChangeListener { _, checked ->
            GoogleSettings.setEnabled(this, checked)
            googleSettingsChanged()
        }
        findViewById<Button>(R.id.btnForgetGoogle).setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Forget Google credentials?")
                .setMessage("Remove credentials from this phone? Google account access must be revoked separately.")
                .setPositiveButton("Forget") { _, _ ->
                    try {
                        GoogleSettings.forget(this)
                        googleEnabled.isChecked = GoogleSettings.enabled(this)
                        googleSettingsChanged()
                    } catch (e: java.io.IOException) {
                        Toast.makeText(this, "Could not forget Google credentials: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
        }
        var ignoreInvalidSyncSelection = syncIndex < 0
        sync.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                if (ignoreInvalidSyncSelection) {
                    ignoreInvalidSyncSelection = false
                    return
                }
                val value = CalendarSettings.syncIntervals[position]
                if (value != CalendarSettings.syncMinutes(this@OptionsActivity)) {
                    prefs.edit().putInt(CalendarSettings.KEY_SYNC_MINUTES, value).apply()
                    IcsFeedRefreshService.updateSchedule(this@OptionsActivity)
                    updateResult()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>) = Unit
        }

        btnDaysDown.setOnClickListener {
            if (daysAhead > 1) {
                daysAhead--
                tvDaysCount.text = daysAhead.toString()
                prefs.edit().putInt(KEY_DAYS_AHEAD, daysAhead).apply()
                updateResult()
            }
        }

        btnDaysUp.setOnClickListener {
            if (daysAhead < 60) {
                daysAhead++
                tvDaysCount.text = daysAhead.toString()
                prefs.edit().putInt(KEY_DAYS_AHEAD, daysAhead).apply()
                updateResult()
            }
        }
        findViewById<Button>(R.id.btnHistoryDown).setOnClickListener {
            if (historyDays > 0) {
                history.text = (--historyDays).toString()
                prefs.edit().putInt(CalendarSettings.KEY_HISTORY_DAYS, historyDays).apply()
                updateResult()
            }
        }
        findViewById<Button>(R.id.btnHistoryUp).setOnClickListener {
            if (historyDays < CalendarSettings.MAX_HISTORY_DAYS) {
                history.text = (++historyDays).toString()
                prefs.edit().putInt(CalendarSettings.KEY_HISTORY_DAYS, historyDays).apply()
                updateResult()
            }
        }
        savedInstanceState?.getInt("settingsPage")?.let { page ->
            val title = when (page) {
                R.id.settingsView -> "View"
                R.id.settingsPreferences -> "Preferences"
                R.id.settingsAgenda -> "Agenda view"
                R.id.settingsGoogleView -> "Google Calendar"
                R.id.settingsIcalView -> "iCal feeds"
                R.id.settingsICloudView -> "iCloud calendar"
                R.id.settingsDeviceView -> "Device calendars"
                R.id.settingsFeeds -> "Calendars"
                R.id.settingsNotifications -> "Notifications"
                R.id.settingsAccounts -> "Accounts"
                R.id.settingsConnections -> "Google"
                R.id.settingsUpdates -> "Updates"
                R.id.settingsImportExport -> "Import / Export"
                R.id.settingsWriteIcal -> "iCal workaround"
                R.id.settingsAbout -> "About"
                else -> "Settings"
            }
            showPage(page, title)
        } ?: if (intent.getBooleanExtra(EXTRA_OPEN_ACCOUNTS, false)) {
            showPage(R.id.settingsAccounts, "Accounts")
            when (intent.getStringExtra(EXTRA_ACCOUNT_PROVIDER)) {
                "google" -> showPage(R.id.settingsConnections, "Google")
                "icloud" -> findViewById<Button>(R.id.btnICloudAccount).performClick()
                else -> Unit
            }
        } else Unit
    }

    private fun updateResult(openAgenda: Boolean = false) {
        setResult(RESULT_OK, Intent().putExtra(OPEN_AGENDA, openAgenda)
            .putExtra(CalendarSettings.KEY_THEME, CalendarSettings.themeIndex(this) != initialTheme))
    }

    override fun onResume() {
        super.onResume()
        updateFeedAlertsVisibility()
    }

    private fun updateFeedAlertsVisibility() {
        findViewById<View>(R.id.btnFeedAlerts).visibility =
            if (IcsFeedRepository(this).feeds().isEmpty()) View.GONE else View.VISIBLE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("settingsPage", currentPage)
        outState.putInt("initialTheme", initialTheme)
        outState.putString("availableTag", availableTag)
        outState.putString("releaseNotes", releaseNotes)
        val status = tvUpdateStatus.text.toString()
        outState.putString("updateStatus", if (!btnCheckUpdates.isEnabled || status == "Downloading...") {
            availableTag?.let { "$it available" } ?: "Check for updates again"
        } else status)
        super.onSaveInstanceState(outState)
    }

    private fun showPage(id: Int, title: String) {
        if (id == R.id.settingsNotifications) updateFeedAlertsVisibility()
        currentPage = id
        listOf(R.id.settingsHome, R.id.settingsView, R.id.settingsPreferences, R.id.settingsAgenda, R.id.settingsGoogleView, R.id.settingsIcalView, R.id.settingsICloudView, R.id.settingsDeviceView,
            R.id.settingsFeeds, R.id.settingsNotifications, R.id.settingsAccounts, R.id.settingsConnections, R.id.settingsUpdates,
            R.id.settingsImportExport, R.id.settingsWriteIcal, R.id.settingsAbout).forEach {
            findViewById<View>(it).visibility = if (it == id) View.VISIBLE else View.GONE
        }
        findViewById<TextView>(R.id.tvSettingsTitle).text = title
        findViewById<ScrollView>(R.id.settingsScroll).scrollTo(0, 0)
        findViewById<View>(id).requestFocus()
        updateSoftKeys()
    }

    private fun goBack() {
        when (currentPage) {
            R.id.settingsHome -> finish()
            R.id.settingsAgenda -> showPage(R.id.settingsPreferences, "Preferences")
            R.id.settingsPreferences, R.id.settingsGoogleView, R.id.settingsIcalView, R.id.settingsICloudView, R.id.settingsDeviceView -> showPage(R.id.settingsView, "View")
            R.id.settingsConnections -> showPage(R.id.settingsAccounts, "Accounts")
            R.id.settingsNotifications, R.id.settingsImportExport -> showPage(R.id.settingsFeeds, "Calendars")
            R.id.settingsWriteIcal -> showPage(R.id.settingsImportExport, "Import / Export")
            else -> showPage(R.id.settingsHome, "Settings")
        }
    }

    private fun googleSettingsChanged() {
        IcsFeedRefreshService.updateSchedule(this)
        updateResult()
        val app = applicationContext
        googleSettingsExecutor.execute {
            val error = try {
                GoogleReminders.cancelAll(app)
                if (GoogleSettings.enabled(app) && GoogleSettings.connected(app)) GoogleReminders.reschedule(app)
                null
            } catch (e: Exception) {
                e.message ?: "Unknown error"
            }
            if (error != null) android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(app, "Google reminder sync failed: $error", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (::softKeys.isInitialized && softKeys.dispatch(event)) true else super.dispatchKeyEvent(event)

    private fun updateSoftKeys() {
        val hasNotes = currentPage == R.id.settingsUpdates && availableTag != null
        findViewById<View>(R.id.btnUpdateChangelog).visibility = if (availableTag != null) View.VISIBLE else View.GONE
        softKeys.set(if (hasNotes) "Changelog" else "", { if (hasNotes) showAvailableChangelog() }, "Back", { goBack() })
    }

    private fun showAvailableChangelog() {
        val tag = availableTag ?: return
        showChangelog(tag, releaseNotes)
    }

    private fun showInstalledChangelog() {
        val button = findViewById<Button>(R.id.btnInstalledChangelog)
        button.isEnabled = false
        button.text = "Loading changelog..."
        scope.launch {
            try {
                val notes = withContext(Dispatchers.IO) { installedChangelog(::fetchRelease) }
                showChangelog(BuildConfig.FORK_RELEASE_TAG, notes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@OptionsActivity, "Changelog unavailable: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                button.isEnabled = true
                button.text = "Installed changelog  ›"
            }
        }
    }

    private fun showChangelog(tag: String, notes: String?) {
        val scroll = ScrollView(this).apply {
            isFocusable = true
            addView(TextView(context).apply {
                text = notes?.takeIf { it.isNotBlank() } ?: "No release notes provided."
                textSize = 16f
                val padding = (16 * resources.displayMetrics.density).toInt()
                setPadding(padding, padding, padding, padding)
            })
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("$tag changelog")
            .setView(scroll).setPositiveButton("Close", null)
            .create().showWithDpadFocusHighlight()
        scroll.requestFocus()
    }

    private fun chooseFeedAlerts() {
            val feeds = IcsFeedRepository(this).feeds()
            if (feeds.isEmpty()) {
                Toast.makeText(this, "Add a feed first", Toast.LENGTH_SHORT).show()
                return
            }
            val checked = BooleanArray(feeds.size) { feeds[it].alertsEnabled }
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Feed alerts")
                .setMultiChoiceItems(feeds.map { it.name }.toTypedArray(), checked) { _, which, enabled ->
                    checked[which] = enabled
                    val repository = IcsFeedRepository(this)
                    repository.save(repository.feeds().map {
                        if (it.id == feeds[which].id) it.copy(alertsEnabled = enabled) else it
                    })
                    IcsFeedReminderScheduler.enqueueFeed(this, feeds[which].id)
                    updateResult()
                }
                .setPositiveButton("Done", null)
                .create().showWithDpadFocusHighlight()
        }

    private fun checkForUpdate(beta: Boolean) {
        availableTag = null
        releaseNotes = null
        updateSoftKeys()
        tvUpdateStatus.text = if (beta) "Checking for beta updates..." else "Checking for updates..."
        btnCheckUpdates.isEnabled = false
        scope.launch {
            try {
                val release = withContext(Dispatchers.IO) {
                    if (beta) latestBetaRelease() else fetchRelease(
                        "$RELEASES_API_URL/latest"
                    )
                }
                if (release == null) {
                    tvUpdateStatus.text = "No beta releases available"
                    return@launch
                }
                val tag = release.optString("tag_name")
                val apk = release.optJSONArray("assets")?.let { assets ->
                    (0 until assets.length()).asSequence()
                        .map { assets.getJSONObject(it) }
                        .firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }
                }
                val url = apk?.optString("browser_download_url")
                if (tag.isEmpty() || url.isNullOrEmpty()) throw Exception("Latest release has no APK asset")
                val current = ReleaseVersion.parse(BuildConfig.FORK_RELEASE_TAG)
                    ?: throw IllegalStateException("Cannot compare this app's version")
                val candidate = ReleaseVersion.parse(tag)
                    ?: throw IllegalStateException("Cannot compare release version $tag")
                if (candidate <= current) {
                    tvUpdateStatus.text = if (beta) "No newer beta available" else "Already up to date"
                    return@launch
                }
                presentAvailableUpdate(tag, url, release.optString("body", ""), beta)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tvUpdateStatus.text = "Update check failed: ${e.message}"
            } finally {
                btnCheckUpdates.isEnabled = true
            }
        }
    }

    internal fun presentAvailableUpdate(tag: String, url: String, notes: String, beta: Boolean) {
        availableTag = tag
        releaseNotes = notes
        tvUpdateStatus.text = "$tag available"
        updateSoftKeys()
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(if (beta) "Beta update available" else "Update available")
            .setMessage("$tag is available. Press the left soft key for the changelog.")
            .setPositiveButton("Download") { _, _ -> downloadAndInstall(url) }
            .setNegativeButton("Not now", null)
            .create()
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_SOFT_LEFT) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) showAvailableChangelog()
                true
            } else false
        }
        dialog.showWithDpadFocusHighlight()
    }

    private fun fetchRelease(url: String): JSONObject {
        val request = Request.Builder().url(url).header("Accept", "application/vnd.github+json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("GitHub returned HTTP ${response.code}")
            return JSONObject(response.body?.string() ?: throw IllegalStateException("Empty GitHub response"))
        }
    }

    private fun latestBetaRelease(): JSONObject? {
        var page = 1
        var latest: JSONObject? = null
        var latestVersion: ReleaseVersion? = null
        do {
            val request = Request.Builder()
                .url("$RELEASES_API_URL?per_page=100&page=$page")
                .header("Accept", "application/vnd.github+json").build()
            val releases = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException("GitHub returned HTTP ${response.code}")
                org.json.JSONArray(response.body?.string() ?: throw IllegalStateException("Empty GitHub response"))
            }
            for (index in 0 until releases.length()) {
                val candidate = releases.getJSONObject(index)
                if (!candidate.optBoolean("prerelease") || candidate.optBoolean("draft")) continue
                val tag = candidate.optString("tag_name")
                val version = ReleaseVersion.parse(tag)
                    ?: throw IllegalStateException("Cannot compare beta release version $tag")
                if (latestVersion == null || version > latestVersion) {
                    latest = candidate
                    latestVersion = version
                }
            }
            page++
        } while (releases.length() == 100)
        return latest
    }

    private fun downloadAndInstall(url: String) {
        tvUpdateStatus.text = "Downloading..."
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val dir = File(cacheDir, "updates").apply { mkdirs() }
                    val apk = File(dir, "flipcal2-update.apk")
                    val request = Request.Builder().url(url).build()
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw Exception("Download failed: HTTP ${response.code}")
                        response.body?.byteStream()?.use { input ->
                            apk.outputStream().use { output -> input.copyTo(output) }
                        } ?: throw Exception("Empty APK response")
                    }
                    apk
                }
                tvUpdateStatus.text = "${availableTag.orEmpty()} available"
                installApk(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tvUpdateStatus.text = "Download failed: ${e.message}"
            }
        }
    }

    private fun validateUpdateApk(file: File) {
        val archive = packageManager.getPackageArchiveInfo(file.absolutePath, 0)
            ?: throw IllegalStateException("Downloaded file is not a valid APK")
        check(archive.packageName == packageName) {
            "Downloaded APK belongs to ${archive.packageName}, not $packageName"
        }
    }

    internal fun installApk(file: File) {
        validateUpdateApk(file)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Allow APK installation")
                .setMessage("Android requires permission for this app to install updates. Enable installs from unknown apps, then return and download again.")
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Cancel", null)
                .create().showWithDpadFocusHighlight()
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(Intent.createChooser(intent, "Install update"))
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}