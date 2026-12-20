package com.evdeman.flip2calendar

import android.graphics.Typeface
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.*
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.Executors

class IcsFeedManagerActivity : AppCompatActivity() {
    companion object {
        private val googleSettingsExecutor = Executors.newSingleThreadExecutor()
        private const val GOOGLE_EXPANDED = "google_expanded"
        private const val ICLOUD_EXPANDED = "icloud_expanded"
        private const val DEVICE_EXPANDED = "device_expanded"
        private const val ICAL_EXPANDED = "ical_expanded"
    }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var repository: IcsFeedRepository
    private lateinit var list: ListView
    private lateinit var status: TextView
    private lateinit var exporter: IcsExportController
    private lateinit var softKeys: SoftKeyBar
    private lateinit var iCloudManager: ICloudManagerUi
    private var googleCalendars: List<CalendarInfo> = emptyList()
    private var googleLoad: Job? = null
    private var rows: List<CalendarRow> = emptyList()
    private var googleExpanded = false
    private var iCloudExpanded = false
    private var deviceExpanded = false
    private var icalExpanded = false
    private var iCloudState: ICloudAccountState? = null
    private var iCloudLoad: Job? = null
    private var syncJob: Job? = null

    private sealed class CalendarRow {
        object DeviceGroup : CalendarRow()
        data class Device(val calendar: LocalCalendar) : CalendarRow()
        object AddDevice : CalendarRow()
        object FeedGroup : CalendarRow()
        data class Feed(val feed: IcsFeed) : CalendarRow()
        object AddFeed : CalendarRow()
        object GoogleAccount : CalendarRow()
        object GoogleSetup : CalendarRow()
        data class Google(val calendar: CalendarInfo) : CalendarRow()
        object ICloudAccount : CalendarRow()
        object ICloudSetup : CalendarRow()
        object ChooseICloud : CalendarRow()
        data class ICloud(val calendar: DavCalendar) : CalendarRow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        CalendarSettings.applyTheme(this)
        super.onCreate(savedInstanceState)
        googleExpanded = savedInstanceState?.getBoolean(GOOGLE_EXPANDED) ?: false
        iCloudExpanded = savedInstanceState?.getBoolean(ICLOUD_EXPANDED) ?: false
        deviceExpanded = savedInstanceState?.getBoolean(DEVICE_EXPANDED) ?: false
        icalExpanded = savedInstanceState?.getBoolean(ICAL_EXPANDED) ?: false
        exporter = IcsExportController(this)
        setContentView(R.layout.activity_ics_feeds)
        installDpadFocusHighlight()
        repository = IcsFeedRepository(this)
        list = findViewById(R.id.lvFeeds)
        status = findViewById(R.id.tvFeedStatus)
        softKeys = SoftKeyBar(this)
        iCloudManager = ICloudManagerUi(this, scope, ICloudAccount.get(this)) {
            status.text = it
            setResult(RESULT_OK)
            loadICloudState()
        }
        softKeys.set("Back", { finish() }, "Add", { findViewById<Button>(R.id.btnAddFeed).performClick() })

        findViewById<Button>(R.id.btnAddFeed).setOnClickListener { showAddMenu() }
        findViewById<Button>(R.id.btnRefreshFeeds).setOnClickListener { refreshAll() }
        list.setOnItemClickListener { _, _, position, _ ->
            when (val row = rows.getOrNull(position)) {
                CalendarRow.DeviceGroup -> { deviceExpanded = !deviceExpanded; refreshList(position) }
                is CalendarRow.Device -> showLocalCalendarActions(row.calendar)
                CalendarRow.AddDevice -> editLocalCalendar(null)
                CalendarRow.FeedGroup -> { icalExpanded = !icalExpanded; refreshList(position) }
                is CalendarRow.Feed -> showFeedActions(row.feed)
                CalendarRow.AddFeed -> showFeedDialog(null)
                CalendarRow.GoogleAccount -> {
                    googleExpanded = !googleExpanded
                    refreshList(position)
                }
                CalendarRow.GoogleSetup, CalendarRow.ICloudSetup ->
                    startActivity(Intent(this, OptionsActivity::class.java).putExtra(OptionsActivity.EXTRA_OPEN_ACCOUNTS, true))
                is CalendarRow.Google -> showGoogleCalendarActions(row.calendar)
                CalendarRow.ICloudAccount -> {
                    iCloudExpanded = !iCloudExpanded
                    refreshList(position)
                }
                CalendarRow.ChooseICloud -> iCloudManager.openCalendar()
                is CalendarRow.ICloud -> iCloudManager.openCalendar()
                null -> Unit
            }
        }
        refreshList(0)
    }

    override fun onResume() {
        super.onResume()
        loadGoogleCalendars()
        loadICloudState()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(GOOGLE_EXPANDED, googleExpanded)
        outState.putBoolean(ICLOUD_EXPANDED, iCloudExpanded)
        outState.putBoolean(DEVICE_EXPANDED, deviceExpanded)
        outState.putBoolean(ICAL_EXPANDED, icalExpanded)
        super.onSaveInstanceState(outState)
    }

    private fun loadICloudState() {
        iCloudLoad?.cancel()
        iCloudLoad = scope.launch {
            try {
                iCloudState = withContext(Dispatchers.IO) { ICloudAccount.get(this@IcsFeedManagerActivity).state() }
                refreshList()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status.text = "Could not load iCloud account status"
            }
        }
    }

    private fun showAddMenu() {
        AlertDialog.Builder(this).setTitle("Add calendar")
            .setItems(arrayOf("iCal feed", "Device calendar", "Google calendar", "iCloud calendar")) { _, index ->
                when (index) {
                    0 -> showFeedDialog(null)
                    1 -> editLocalCalendar(null)
                    2 -> showProviderCalendarMenu(false)
                    3 -> showProviderCalendarMenu(true)
                }
            }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun showProviderCalendarMenu(iCloud: Boolean) {
        val connected = if (iCloud) iCloudState != null else GoogleSettings.connected(this)
        if (!connected) {
            startActivity(Intent(this, OptionsActivity::class.java)
                .putExtra(OptionsActivity.EXTRA_OPEN_ACCOUNTS, true)
                .putExtra(OptionsActivity.EXTRA_ACCOUNT_PROVIDER, if (iCloud) "icloud" else "google"))
            return
        }
        if (!iCloud && !GoogleSettings.enabled(this)) {
            Toast.makeText(this, "Turn Google sync on under Settings > Accounts > Google first", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle(if (iCloud) "iCloud calendar" else "Google calendar")
            .setItems(arrayOf("Use existing calendars", "Create calendar")) { _, choice ->
                if (choice == 1) createProviderCalendar(iCloud)
                else if (iCloud) iCloudManager.openCalendar()
                else {
                    googleExpanded = true
                    refreshList()
                    loadGoogleCalendars()
                }
            }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun createProviderCalendar(iCloud: Boolean) {
        val name = EditText(this).apply { hint = "Calendar name"; setSingleLine() }
        val dialog = AlertDialog.Builder(this).setTitle(if (iCloud) "New iCloud calendar" else "New Google calendar")
            .setView(name).setMessage("Create a new calendar in your account. This requires a connection and account permission.")
            .setPositiveButton("Create", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            button.setOnClickListener {
                val value = name.text.toString().trim()
                if (value.isEmpty()) {
                    name.error = "Enter a calendar name"
                    name.requestFocus()
                    return@setOnClickListener
                }
                button.isEnabled = false
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (iCloud) ICloudAccount.get(this@IcsFeedManagerActivity).createCalendar(value)
                            else GoogleCalendarRepository(this@IcsFeedManagerActivity).createCalendar(value)
                        }
                        dialog.dismiss()
                        status.text = "Calendar created"
                        setResult(RESULT_OK)
                        if (iCloud) iCloudManager.openCalendar() else {
                            googleExpanded = true
                            loadGoogleCalendars()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        status.text = "Could not confirm calendar creation. Refresh the list before trying again."
                        Toast.makeText(this@IcsFeedManagerActivity,
                            if (iCloud) (e as? ICloudSyncFailure)?.safeDescription ?: e.message ?: status.text
                            else e.message ?: status.text, Toast.LENGTH_LONG).show()
                        dialog.dismiss()
                    }
                }
            }
        }
        dialog.showWithDpadFocusHighlight()
    }

    private fun showFeedActions(feed: IcsFeed) {
        AlertDialog.Builder(this).setTitle(feed.name)
            .setItems(arrayOf(if (feed.enabled) "Turn off" else "Turn on", "Edit / delete")) { _, index ->
                if (index == 0) {
                    repository.save(repository.feeds().map {
                        if (it.id == feed.id) it.copy(enabled = !it.enabled) else it
                    })
                    IcsFeedRefreshService.updateSchedule(this)
                    refreshList()
                    setResult(RESULT_OK)
                } else showFeedDialog(feed)
            }.setNegativeButton("Back", null).create().showWithDpadFocusHighlight()
    }

    private fun showGoogleCalendarActions(calendar: CalendarInfo) {
        val enabled = GoogleSettings.calendarEnabled(this, calendar.id)
        AlertDialog.Builder(this).setTitle(calendar.name)
            .setItems(arrayOf(if (enabled) "Turn calendar off" else "Turn calendar on")) { _, _ ->
                GoogleSettings.setCalendarEnabled(this, calendar.id, !enabled)
                refreshList()
                googleSettingsChanged(calendar.id)
            }.setNegativeButton("Back", null).create().showWithDpadFocusHighlight()
    }

    private fun loadGoogleCalendars() {
        if (syncJob?.isActive == true) return
        googleLoad?.cancel()
        googleLoad = scope.launch {
            try {
                val google = GoogleCalendarRepository(this@IcsFeedManagerActivity)
                googleCalendars = if (GoogleSettings.connected(this@IcsFeedManagerActivity)) google.cachedCalendars() else emptyList()
                refreshList()
                if (GoogleSettings.enabled(this@IcsFeedManagerActivity) && GoogleSettings.connected(this@IcsFeedManagerActivity)) {
                    status.text = "Loading Google calendars..."
                    googleCalendars = withContext(Dispatchers.IO) { google.calendars() }
                    refreshList()
                    status.text = "Expand a source to manage calendars. Sync refreshes all enabled sources."
                } else status.text = "Expand a source to manage calendars. Sync refreshes all enabled sources."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.text = googleFailureDescription(e)
            }
        }
    }

    private fun googleSettingsChanged(calendarId: String? = null) {
        IcsFeedRefreshService.updateSchedule(this)
        setResult(RESULT_OK)
        val app = applicationContext
        val screen = WeakReference(this)
        googleSettingsExecutor.execute {
            val error = try {
                if (calendarId == null) GoogleReminders.cancelAll(app)
                else GoogleReminders.cancelCalendar(app, calendarId)
                if (GoogleSettings.enabled(app) && GoogleSettings.connected(app)) {
                    GoogleReminders.reschedule(app)
                }
                null
            } catch (e: Exception) {
                android.util.Log.e("GoogleReminders", "Could not apply Google reminder settings", e)
                e.message ?: "Unknown error"
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                val activity = screen.get()
                if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                    activity.status.text = if (error == null) "Google settings saved" else "Google reminder sync failed: $error"
                } else if (error != null) {
                    Toast.makeText(app, "Google reminder sync failed: $error", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showLocalCalendarActions(calendar: LocalCalendar) {
        val actions = if (calendar.id == LocalCalendarStore.DEFAULT_ID) arrayOf("Rename", "Export .ics", "Export to Google")
            else arrayOf("Rename", "Export .ics", "Export to Google", "Delete")
        AlertDialog.Builder(this).setTitle(calendar.name)
            .setItems(actions) { _, selected ->
                if (selected == 0) editLocalCalendar(calendar)
                else if (selected == 1) exporter.calendar(calendar)
                else if (selected == 2) GoogleExportFlow(this) { setResult(RESULT_OK) }.calendar(calendar)
                else {
                    AlertDialog.Builder(this).setTitle("Delete calendar?")
                        .setMessage("Delete ${calendar.name} and all its events?")
                        .setPositiveButton("Delete") { _, _ ->
                            try {
                                LocalCalendarStore.get(this).deleteCalendar(calendar.id)
                                LocalReminders.enqueue(this)
                                setResult(RESULT_OK)
                                refreshList()
                            } catch (e: Exception) {
                                Toast.makeText(this, "Could not delete calendar: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
                }
            }.setNegativeButton("Back", null)
            .create().showWithDpadFocusHighlight()
    }

    private fun editLocalCalendar(calendar: LocalCalendar?) {
        val name = EditText(this).apply {
            hint = "Calendar name"
            setSingleLine()
            setText(calendar?.name ?: "")
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (calendar == null) "New device calendar" else "Rename calendar")
            .setView(name).setPositiveButton("Save", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = name.text.toString().trim()
                if (value.isEmpty()) {
                    name.error = "Enter a name"
                    return@setOnClickListener
                }
                try {
                    val store = LocalCalendarStore.get(this)
                    if (calendar == null) store.createCalendar(value) else store.renameCalendar(calendar.id, value)
                    LocalReminders.enqueue(this)
                    setResult(RESULT_OK)
                    dialog.dismiss()
                    refreshList()
                } catch (e: Exception) {
                    Toast.makeText(this, "Could not save calendar: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.showWithDpadFocusHighlight()
    }

    private fun hostOf(url: String) = Uri.parse(url).host ?: url

    private fun refreshList(select: Int = list.selectedItemPosition) {
        val devices = try {
            LocalCalendarStore.get(this).calendars()
        } catch (e: Exception) {
            status.text = "Could not load device calendars: ${e.message}"
            Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
            emptyList()
        }
        rows = listOf(CalendarRow.DeviceGroup) +
            (if (deviceExpanded) devices.map { CalendarRow.Device(it) } + CalendarRow.AddDevice else emptyList()) +
            listOf(CalendarRow.FeedGroup) +
            (if (icalExpanded) repository.feeds().map { CalendarRow.Feed(it) } + CalendarRow.AddFeed else emptyList()) +
            listOf(CalendarRow.GoogleAccount) +
            (if (googleExpanded) {
                if (!GoogleSettings.connected(this)) listOf(CalendarRow.GoogleSetup)
                else googleCalendars.map { CalendarRow.Google(it) }
            }
            else emptyList()) + listOf(CalendarRow.ICloudAccount) +
            (if (iCloudExpanded) {
                if (iCloudState == null) listOf(CalendarRow.ICloudSetup)
                else listOf(iCloudState?.selected?.let { CalendarRow.ICloud(it) } ?: CalendarRow.ChooseICloud)
            } else emptyList())
        list.adapter = object : BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(p: Int) = rows[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, convertView: View?, parent: ViewGroup): View {
                val item = rows[p]
                val enabled = when (item) {
                    is CalendarRow.Feed -> item.feed.enabled
                    CalendarRow.DeviceGroup, CalendarRow.FeedGroup, CalendarRow.AddDevice, CalendarRow.AddFeed -> true
                    is CalendarRow.Google -> GoogleSettings.enabled(this@IcsFeedManagerActivity) && GoogleSettings.calendarEnabled(this@IcsFeedManagerActivity, item.calendar.id)
                    CalendarRow.GoogleAccount -> GoogleSettings.enabled(this@IcsFeedManagerActivity) && GoogleSettings.connected(this@IcsFeedManagerActivity)
                    CalendarRow.GoogleSetup -> true
                    CalendarRow.ICloudAccount -> iCloudState?.selected != null
                    CalendarRow.ICloudSetup, CalendarRow.ChooseICloud -> true
                    is CalendarRow.ICloud -> true
                    is CalendarRow.Device -> true
                }
                val name = when (item) {
                    is CalendarRow.Device -> item.calendar.name
                    CalendarRow.DeviceGroup -> "${if (deviceExpanded) "▾" else "▸"} Device calendars"
                    CalendarRow.AddDevice -> "Add device calendar"
                    CalendarRow.FeedGroup -> "${if (icalExpanded) "▾" else "▸"} iCal feeds"
                    CalendarRow.AddFeed -> "Add iCal feed"
                    is CalendarRow.Feed -> item.feed.name
                    CalendarRow.GoogleAccount -> "${if (googleExpanded) "▾" else "▸"} Google calendars"
                    CalendarRow.GoogleSetup -> "Set up in Accounts"
                    is CalendarRow.Google -> item.calendar.name
                    CalendarRow.ICloudAccount -> "${if (iCloudExpanded) "▾" else "▸"} iCloud calendar"
                    CalendarRow.ICloudSetup -> "Set up in Accounts"
                    CalendarRow.ChooseICloud -> "Choose calendar"
                    is CalendarRow.ICloud -> item.calendar.name
                }
                val detail = when (item) {
                    is CalendarRow.Device -> "Device calendar"
                    CalendarRow.DeviceGroup -> "Device · ${devices.size} calendar(s)"
                    CalendarRow.AddDevice -> "Device · Add"
                    CalendarRow.FeedGroup -> "iCal · ${repository.feeds().size} feed(s)"
                    CalendarRow.AddFeed -> "iCal · Add"
                    is CalendarRow.Feed -> "iCal · ${hostOf(item.feed.url)} · ${if (enabled) "On" else "Off"}"
                    CalendarRow.GoogleAccount -> if (!GoogleSettings.connected(this@IcsFeedManagerActivity)) "Google · Not connected" else
                        "Google · ${if (GoogleSettings.enabled(this@IcsFeedManagerActivity)) "On" else "Off"}"
                    CalendarRow.GoogleSetup -> "Google · Not connected"
                    is CalendarRow.Google -> "Google calendar · ${if (GoogleSettings.calendarEnabled(this@IcsFeedManagerActivity, item.calendar.id)) "On" else "Off"}" +
                        if (!GoogleSettings.enabled(this@IcsFeedManagerActivity)) " (Google off)" else ""
                    CalendarRow.ICloudAccount -> when {
                        iCloudState == null -> "iCloud · Not connected"
                        iCloudState?.selected == null -> "iCloud · No calendar selected"
                        else -> "iCloud · On"
                    }
                    CalendarRow.ICloudSetup -> "iCloud · Not connected"
                    CalendarRow.ChooseICloud -> "iCloud · No calendar selected"
                    is CalendarRow.ICloud -> "iCloud calendar · On · ${if (item.calendar.writable) "Writable" else "Read-only"}"
                }
                val row = LinearLayout(this@IcsFeedManagerActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    val indent = if (item !in listOf(CalendarRow.DeviceGroup, CalendarRow.FeedGroup,
                            CalendarRow.GoogleAccount, CalendarRow.ICloudAccount))
                        (16 * resources.displayMetrics.density).toInt() else 0
                    setPadding(12 + indent, 10, 12, 10)
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                val iconSize = (28 * resources.displayMetrics.density).toInt()
                val icon = FrameLayout(row.context)
                if (item is CalendarRow.Feed || item == CalendarRow.FeedGroup || item == CalendarRow.AddFeed) {
                    icon.addView(TextView(row.context).apply {
                        text = "i"
                        textSize = 18f
                        gravity = android.view.Gravity.CENTER
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(themeColor(context, if (enabled) androidx.appcompat.R.attr.colorAccent else R.attr.calendarTextDisabled))
                    }, FrameLayout.LayoutParams(iconSize, iconSize))
                } else {
                    icon.addView(ImageView(row.context).apply {
                        setImageResource(when (item) {
                            is CalendarRow.Device, CalendarRow.DeviceGroup, CalendarRow.AddDevice -> R.drawable.calendar_device
                            CalendarRow.ICloudAccount, CalendarRow.ICloudSetup, CalendarRow.ChooseICloud,
                            is CalendarRow.ICloud -> R.drawable.calendar_icloud
                            else -> R.drawable.calendar_google
                        })
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        alpha = if (enabled) 1f else 0.55f
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, FrameLayout.LayoutParams(iconSize, iconSize))
                }
                row.addView(icon, LinearLayout.LayoutParams(iconSize, iconSize).apply {
                    marginEnd = (8 * resources.displayMetrics.density).toInt()
                })
                val col = LinearLayout(row.context).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(row.context).apply {
                    text = name
                    textSize = 16f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(themeColor(context, if (enabled) R.attr.calendarTextPrimary else R.attr.calendarTextDisabled))
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                col.addView(TextView(row.context).apply {
                    text = detail
                    textSize = 12f
                    setTextColor(themeColor(context, R.attr.calendarTextMuted))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                })
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                return row
            }
        }
        if (rows.isNotEmpty()) list.setSelection(select.coerceIn(0, rows.size - 1))
    }

    // Add (feed == null) or edit/remove an existing feed; URL is shown in full and wraps.
    private fun showFeedDialog(feed: IcsFeed?) {
        val pad = 12
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, 0)
        }
        val name = EditText(this).apply {
            hint = "Name"
            setText(feed?.name ?: "")
            textSize = 14f
            setSingleLine()
        }
        val url = EditText(this).apply {
            hint = "https:// or webcal://"
            setText(feed?.url ?: "")
            textSize = 12f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            maxLines = 6
            gravity = android.view.Gravity.TOP
        }
        box.addView(name)
        box.addView(url)
        if (feed == null) box.addView(TextView(this).apply {
            text = "Tip: Text yourself the link and copy it if your phone supports copying, or use a phone-to-text-field app. You can also type it once."
            textSize = 12f
            setTextColor(themeColor(context, R.attr.calendarTextSecondary))
        })
        val builder = AlertDialog.Builder(this)
            .setTitle(if (feed == null) "Add calendar" else "Edit calendar")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
        if (feed != null) {
            builder.setNeutralButton("Delete") { _, _ ->
                repository.save(repository.feeds().filterNot { it.id == feed.id })
                IcsFeedRefreshService.updateSchedule(this)
                refreshList(0)
                setResult(RESULT_OK)
            }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val normalized = try {
                    repository.normalizeUrl(url.text.toString())
                } catch (e: Exception) {
                    url.error = e.message
                    return@setOnClickListener
                }
                val label = name.text.toString().trim().ifEmpty { hostOf(normalized) }
                dialog.dismiss()
                saveFeed(feed, label, normalized)
            }
        }
        dialog.showWithDpadFocusHighlight()
    }

    private fun saveFeed(old: IcsFeed?, label: String, url: String) {
        val updated = (old ?: IcsFeed(UUID.randomUUID().toString(), label, url))
            .copy(name = label, url = url)
        scope.launch {
            try {
                status.text = "Fetching..."
                withContext(Dispatchers.IO) { repository.refresh(updated) }
                val feeds = repository.feeds()
                repository.save(if (old == null) feeds + updated else feeds.map { if (it.id == old.id) updated else it })
                IcsFeedRefreshService.updateSchedule(this@IcsFeedManagerActivity)
                status.text = if (old == null) "Calendar added" else "Saved"
                refreshList()
                setResult(RESULT_OK)
            } catch (e: Exception) {
                status.text = "Failed: ${e.message}"
            }
        }
    }

    private fun refreshAll() {
        if (syncJob?.isActive == true) return
        googleLoad?.cancel()
        iCloudLoad?.cancel()
        syncJob = scope.launch {
            status.text = "Refreshing all enabled calendars..."
            try {
                val today = java.time.LocalDate.now()
                val result = withContext(Dispatchers.IO) {
                    refreshCalendarSources(this@IcsFeedManagerActivity, today.minusDays(30), today.plusDays(60))
                }
                status.text = result.summary
                googleCalendars = if (GoogleSettings.connected(this@IcsFeedManagerActivity))
                    GoogleCalendarRepository(this@IcsFeedManagerActivity).cachedCalendars() else emptyList()
                iCloudState = withContext(Dispatchers.IO) { ICloudAccount.get(this@IcsFeedManagerActivity).state() }
                refreshList()
                setResult(RESULT_OK)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.text = "Refresh incomplete; check network or account settings"
                android.util.Log.w("CalendarSync", "Calendar management refresh failed")
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (::softKeys.isInitialized && softKeys.dispatch(event)) true else super.dispatchKeyEvent(event)
}
