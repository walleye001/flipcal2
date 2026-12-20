package com.walleye001.flipcal2

import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.time.ZonedDateTime
import java.time.LocalDate
import java.time.YearMonth
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.*

// --- HTTP helpers -----------------------------------------------------
// Centralizes connection handling so every caller gets:
//   1) a guaranteed conn.disconnect() (success or failure)
//   2) the real response body on error (conn.errorStream), not just a
//      generic IOException message
//   3) a typed HttpException carrying the real status code, so callers
//      can check `e.code == 401` instead of string-matching e.message

private class HttpException(val code: Int, val body: String) : Exception("HTTP $code: $body")

private fun HttpURLConnection.readResponseOrThrow(): String {
    try {
        val code = responseCode
        val stream = if (code in 200..299) inputStream else errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw HttpException(code, text)
        return text
    } finally {
        disconnect()
    }
}

private fun httpPostForm(url: URL, body: String): String {
    val conn = url.openConnection() as HttpURLConnection
    conn.requestMethod = "POST"
    conn.doOutput = true
    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
    return conn.readResponseOrThrow()
}

data class CalendarInfo(
    val id: String,
    val name: String,
    val color: Int?,
    val isReadOnly: Boolean
)

internal fun googleCalendarColor(item: JSONObject): Int? {
    val colorHex = if (item.isNull("backgroundColor")) null
        else item.optString("backgroundColor").takeIf { it.isNotBlank() }
    return colorHex?.let {
        try {
            Color.parseColor(it)
        } catch (e: IllegalArgumentException) {
            android.util.Log.w("Flip2Cal", "Invalid Google calendar color", e)
            null
        }
    }
}

enum class CalendarSource { GOOGLE, LOCAL, ICAL, ICLOUD, OTHER }

data class CalendarEvent(
    val title: String,
    val startTime: String,
    val endTime: String,
    val isAllDay: Boolean,
    val calendarName: String,
    val calendarColor: Int?,
    val isHoliday: Boolean,
    val dateKey: String,
    val eventId: String = "",
    val calendarId: String = "",
    val isRecurring: Boolean = false,
    val location: String = "",
    val description: String = "",
    val isReadOnly: Boolean = false,
    val startMillis: Long? = null,
    val endMillis: Long? = null,
    val allDayEndDate: String? = null,
    val reminderMillis: List<Long>? = null,
    val unsupportedAlarm: Boolean = false,
    val seriesId: String = "",
    val tag: String = "",
    val source: CalendarSource = CalendarSource.OTHER,
    val markerCalendarId: String? = null,
    val occurrenceDateKey: String = dateKey
)

internal fun calendarOccurrenceDays(event: CalendarEvent, from: LocalDate, through: LocalDate): List<CalendarEvent> {
    val first = LocalDate.parse(event.occurrenceDateKey)
    val last = if (event.isAllDay) event.allDayEndDate?.let { LocalDate.parse(it).minusDays(1) } ?: first
        else event.endMillis?.let {
            java.time.Instant.ofEpochMilli(it).minusNanos(1).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        }?.coerceAtLeast(first) ?: first
    var day = maxOf(first, from)
    val end = minOf(last, through)
    return buildList {
        while (day <= end) {
            add(event.copy(dateKey = day.toString()))
            day = day.plusDays(1)
        }
    }
}

internal fun visibleCalendarEvents(
    local: List<CalendarEvent>, remote: List<CalendarEvent>, google: List<CalendarEvent>,
    showIcal: Boolean, showGoogle: Boolean
): List<CalendarEvent> = buildList {
    addAll(local)
    if (showIcal) addAll(remote)
    if (showGoogle) addAll(google)
}

internal fun orderCalendarEvents(events: List<CalendarEvent>): List<CalendarEvent> =
    events.sortedWith(compareBy<CalendarEvent> { it.dateKey }
        .thenBy { if (it.isAllDay) 0 else 1 }
        .thenBy { if (it.isAllDay) 0L else it.startMillis ?: Long.MAX_VALUE })

sealed class ListItem {
    data class DateHeader(val label: String) : ListItem()
    data class Event(val event: CalendarEvent) : ListItem()
}

internal fun initialEventPosition(items: List<ListItem>, today: String): Int {
    val upcoming = items.indexOfFirst { it is ListItem.Event && it.event.dateKey >= today }
    return if (upcoming >= 0) upcoming else items.indexOfLast { it is ListItem.Event }
}

internal fun historyWindowStart(now: ZonedDateTime, days: Int = CalendarSettings.DEFAULT_HISTORY_DAYS) =
    now.toLocalDate().minusDays(days.toLong()).atStartOfDay(now.zone).toInstant()

internal fun monthCells(month: YearMonth, firstDay: DayOfWeek): List<LocalDate?> {
    val start = month.atDay(1)
    val offset = (start.dayOfWeek.value - firstDay.value + 7) % 7
    return List(42) { index -> (index - offset + 1).takeIf { it in 1..month.lengthOfMonth() }?.let(month::atDay) }
}

class MainActivity : AppCompatActivity() {
    companion object {
        const val REDIRECT_URI = "http://localhost"
        const val SCOPE = "https://www.googleapis.com/auth/calendar"
        const val PREFS_NAME = "flip2cal_prefs"
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_SHOW_HOLIDAYS = "show_holidays"
        const val KEY_CLIENT_ID = "client_id"
        const val KEY_CLIENT_SECRET = "client_secret"
        const val EXTRA_START_GOOGLE_SIGN_IN = "start_google_sign_in"
        const val KEY_HIDE_FUTURE = "hide_future"
        const val KEY_DAYS_AHEAD = "days_ahead"
        const val DEFAULT_DAYS_AHEAD = 7

        fun getClientId(context: android.content.Context): String {
            return GoogleCredentialStore.get(context, KEY_CLIENT_ID) ?: ""
        }

        fun getClientSecret(context: android.content.Context): String {
            return GoogleCredentialStore.get(context, KEY_CLIENT_SECRET) ?: ""
        }
    }

    private lateinit var listView: ListView
    private lateinit var tvStatus: TextView
    private lateinit var prefs: SharedPreferences
    private lateinit var tvDayView: TextView
    private lateinit var tvMonthView: TextView
    private lateinit var tvWeekView: TextView
    private lateinit var tvOptions: TextView
    private lateinit var dayPanel: View
    private lateinit var weekStrip: LinearLayout
    private lateinit var softKeys: SoftKeyBar
    private lateinit var monthPanel: View
    private lateinit var monthGrid: GridView
    private lateinit var monthLabel: TextView
    private lateinit var monthWeekdays: LinearLayout
    private lateinit var exporter: IcsExportController
    private lateinit var markerColors: CalendarMarkerColors
    private var viewMode = CalendarView.DAY
    private val monthMode get() = viewMode == CalendarView.MONTH
    private var displayedMonth = YearMonth.now()
    private var selectedDay = LocalDate.now()
    private var googleLoadGeneration = 0
    private var googleFreshGeneration = -1
    private var googleEvents = mutableListOf<CalendarEvent>()
    private var remoteEvents = mutableListOf<CalendarEvent>()
    private var localEvents = mutableListOf<CalendarEvent>()
    private var iCloudEvents = mutableListOf<CalendarEvent>()
    private var iCloudLoadGeneration = 0
    private var iCloudLoadJob: Job? = null
    private var iCloudSyncJob: Job? = null
    private var iCloudTimer: Job? = null
    private var iCloudSyncError: String? = null
    private var iCloudNotice: String? = null
    private var localLoadGeneration = 0
    private var remoteLoadGeneration = 0
    private var userNavigated = false
    private var lastSelectedEvent: CalendarEvent? = null
    private var displayedDay: String? = null
    private var firstResume = true
    private var maintainDayFocus = false
    private val feedCacheListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key?.startsWith(IcsFeedRepository.CACHE_PREFIX) == true) {
            loadRemoteFeeds(refresh = false, fetchIfMissing = false)
        }
    }
    private val googleCacheListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "snapshot") {
            if (googleFreshGeneration == googleLoadGeneration) {
                googleLoadGeneration++
                googleFreshGeneration = -1
            }
            loadGoogleCache()
        }
    }

    private val optionsLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val openAgenda = result.data?.getBooleanExtra(OptionsActivity.OPEN_AGENDA, false) == true
            if (result.data?.getBooleanExtra(CalendarSettings.KEY_THEME, false) == true) {
                if (openAgenda) intent.putExtra(OptionsActivity.OPEN_AGENDA, true)
                recreate()
                return@registerForActivityResult
            }
            if (openAgenda) selectView(CalendarView.AGENDA)
            combineEvents()
            renderEvents()
            if (GoogleSettings.enabled(this) && GoogleSettings.connected(this)) fetchCalendarEvents()
            else {
                googleLoadGeneration++
                googleEvents.clear()
                combineEvents()
                renderEvents()
            }
            loadRemoteFeeds(refresh = true)
        }
    }

    private val onboardingLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            if (result.data?.getBooleanExtra(CalendarSettings.KEY_THEME, false) == true) recreate()
            else selectView(CalendarSettings.defaultView(this))
        }
    }

    private var allEvents = mutableListOf<CalendarEvent>()
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    override fun onCreate(savedInstanceState: Bundle?) {
        CalendarSettings.applyTheme(this)
        super.onCreate(savedInstanceState)
        exporter = IcsExportController(this) { loadLocalEvents() }

        val storedClientId = getClientId(this)
        val repository = IcsFeedRepository(this)

        setContentView(R.layout.activity_main)
        markerColors = CalendarMarkerColors(this)
        installDpadFocusHighlight()
        listView = findViewById(R.id.listView)
        listView.itemsCanFocus = false
        listView.choiceMode = ListView.CHOICE_MODE_SINGLE
        tvStatus = findViewById(R.id.tvStatus)
        dayPanel = findViewById(R.id.dayPanel)
        weekStrip = findViewById(R.id.weekStrip)
        tvDayView = findViewById(R.id.tvDayView)
        tvMonthView = findViewById(R.id.tvMonthView)
        tvWeekView = findViewById(R.id.tvWeekView)
        tvOptions = findViewById(R.id.tvOptions)
        softKeys = SoftKeyBar(this)
        softKeys.set("+New", { newEvent() }, "Week", { cycleView() })
        monthPanel = findViewById(R.id.monthPanel)
        monthGrid = findViewById(R.id.monthGrid)
        monthLabel = findViewById(R.id.tvMonth)
        monthWeekdays = findViewById(R.id.monthWeekdays)
        monthGrid.onItemClickListener = android.widget.AdapterView.OnItemClickListener { parent, _, position, _ ->
            val date = parent.getItemAtPosition(position) as? LocalDate ?: return@OnItemClickListener
            selectedDay = date
            selectView(CalendarView.DAY)
        }
        monthGrid.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (monthMode && bottom - top != oldBottom - oldTop) updateMonthGrid()
        }
        tvDayView.setOnClickListener { selectView(CalendarView.DAY) }
        tvMonthView.setOnClickListener { selectView(CalendarView.MONTH) }
        tvWeekView.setOnClickListener { selectView(CalendarView.WEEK) }
        findViewById<Button>(R.id.btnPreviousDay).setOnClickListener { changeDay(-1) }
        findViewById<Button>(R.id.btnNextDay).setOnClickListener { changeDay(1) }
        findViewById<Button>(R.id.btnPreviousMonth).setOnClickListener { changeMonth(-1) }
        findViewById<Button>(R.id.btnNextMonth).setOnClickListener { changeMonth(1) }
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        findViewById<View>(R.id.mainTitle).visibility = View.GONE
        updateTitle()

        tvOptions.setOnClickListener { optionsLauncher.launch(Intent(this, OptionsActivity::class.java)) }
        dayPanel.setOnClickListener { refreshCalendars() }
        findViewById<TextView>(R.id.tvSelectedDate).setOnClickListener { refreshCalendars() }
        val openAgenda = intent.getBooleanExtra(OptionsActivity.OPEN_AGENDA, false)
        intent.removeExtra(OptionsActivity.OPEN_AGENDA)
        selectView(if (openAgenda) CalendarView.AGENDA else CalendarSettings.defaultView(this), userNavigation = false)
        if (viewMode == CalendarView.DAY) dayPanel.requestFocus()
        val firstLaunch = try {
            OnboardingState.claimFirstLaunch(this)
        } catch (e: java.io.IOException) {
            android.util.Log.e("Onboarding", "Could not save first-launch state", e)
            Toast.makeText(this, "Could not save setup state; guide is available in Settings > About", Toast.LENGTH_LONG).show()
            false
        }
        if (firstLaunch) {
            onboardingLauncher.launch(Intent(this, OnboardingActivity::class.java))
            return
        }
        getSharedPreferences(IcsFeedRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(feedCacheListener)
        getSharedPreferences("google_calendar_cache", Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(googleCacheListener)
        IcsFeedRefreshService.updateSchedule(this)
        IcsFeedReminderScheduler.enqueueAll(this)
        try {
            LocalReminders.updateSchedule(this)
            LocalReminders.enqueue(this)
        } catch (e: Exception) {
            android.util.Log.e("LocalReminders", "Could not set up local reminders", e)
            Toast.makeText(this, "Could not schedule local reminders", Toast.LENGTH_LONG).show()
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
        }

        loadRemoteFeeds(refresh = repository.feeds().isEmpty() == false)

        // Handle OAuth redirect if app was launched fresh from browser
        val code = intent?.data?.getQueryParameter("code")
        if (code != null) {
            scope.launch {
                delay(500)
                exchangeCodeForToken(code)
            }
        } else if (GoogleSettings.enabled(this)) {
            val accessToken = GoogleCredentialStore.get(this, KEY_ACCESS_TOKEN)
            if (accessToken == null && storedClientId.isNotEmpty()) {
                startOAuth()
            } else if (accessToken != null) {
                fetchCalendarEvents()
            }
        }
    }

    private fun updateTitle() {
        findViewById<TextView>(R.id.tvTitle).text =
            SimpleDateFormat("EEE, MMM d", Locale.US).format(Date())
    }

    private fun startOAuth() {
        intent.removeExtra(EXTRA_START_GOOGLE_SIGN_IN)
        googleLoadGeneration++
        googleEvents.clear()
        combineEvents()
        renderEvents()
        prefs.edit().remove("last_scheduled").apply()
        scope.launch {
            try {
                withContext(Dispatchers.IO) { GoogleReminders.cancelAll(this@MainActivity) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Could not clear old Google reminders: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
        tvStatus.text = "Opening browser for Google sign-in..."
        val authUrl = Uri.parse("https://accounts.google.com/o/oauth2/v2/auth")
            .buildUpon()
            .appendQueryParameter("client_id", getClientId(this))
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPE)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .build()
        try {
            startActivity(Intent(Intent.ACTION_VIEW, authUrl))
        } catch (e: ActivityNotFoundException) {
            showGoogleSignInError("No browser is available. Enable or install one, then retry Google setup. After sign-in you may disable it; you may need it again to reconnect.")
        } catch (e: SecurityException) {
            showGoogleSignInError("Android blocked the browser from opening. Check your device settings, then retry Google setup.")
        }
    }

    private fun showGoogleSignInError(message: String) {
        tvStatus.text = "Google sign-in unavailable"
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Google sign-in unavailable")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .create().showWithDpadFocusHighlight()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val code = intent.data?.getQueryParameter("code")
        if (code != null) {
            // Small delay to ensure activity is fully resumed
            scope.launch {
                delay(500)
                exchangeCodeForToken(code)
            }
        } else if (intent.getBooleanExtra(EXTRA_START_GOOGLE_SIGN_IN, false)) {
            intent.removeExtra(EXTRA_START_GOOGLE_SIGN_IN)
            startOAuth()
        }
    }

    private fun exchangeCodeForToken(code: String) {
        tvStatus.text = "Authenticating..."
        val generation = GoogleSettings.generation(this)
        val clientId = getClientId(this)
        val clientSecret = getClientSecret(this)
        scope.launch {
            try {
                val token = withContext(Dispatchers.IO) {
                    val body = "code=${Uri.encode(code)}" +
                            "&client_id=${Uri.encode(clientId)}" +
                            "&client_secret=${Uri.encode(clientSecret)}" +
                            "&redirect_uri=${Uri.encode(REDIRECT_URI)}" +
                            "&grant_type=authorization_code"
                    val response = httpPostForm(URL("https://oauth2.googleapis.com/token"), body)
                    JSONObject(response)
                }
                val accessToken = token.getString("access_token")
                val refreshToken = token.optString("refresh_token")
                GoogleSettings.ifCurrent(this@MainActivity, generation) {
                    GoogleCredentialStore.save(this@MainActivity,
                        mapOf(KEY_ACCESS_TOKEN to accessToken, KEY_REFRESH_TOKEN to refreshToken))
                }
                IcsFeedRefreshService.updateSchedule(this@MainActivity)
                fetchCalendarEvents()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tvStatus.text = "Auth failed: ${e.message}"
                Toast.makeText(this@MainActivity, "Auth error: ${e.message}", Toast.LENGTH_LONG)
                    .show()
            }
        }
    }

    private fun loadGoogleCache() {
        val generation = googleLoadGeneration
        val (start, end) = viewRange()
        scope.launch {
            try {
                val events = withContext(Dispatchers.IO) {
                    GoogleCalendarRepository(this@MainActivity).cached(start, end)
                } ?: return@launch
                if (generation != googleLoadGeneration || googleFreshGeneration == generation) return@launch
                googleEvents.clear()
                googleEvents.addAll(events)
                sourceNotices[CalendarSource.GOOGLE] = "Google: ${events.size} cached"
                combineEvents()
                renderEvents()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("GoogleSync", "Could not read Google cache", e)
                Toast.makeText(this@MainActivity, "Could not read Google calendar cache", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun fetchCalendarEvents() {
        if (!GoogleSettings.enabled(this) || !GoogleSettings.connected(this)) return
        val generation = ++googleLoadGeneration
        googleFreshGeneration = -1
        loadGoogleCache()
        val (start, end) = viewRange()
        tvStatus.text = "Fetching calendars..."
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    GoogleCalendarRepository(this@MainActivity).refresh(start, end, saveSnapshot = false)
                }
                if (generation != googleLoadGeneration || !GoogleSettings.enabled(this@MainActivity)) return@launch
                googleFreshGeneration = generation
                googleEvents.clear()
                googleEvents.addAll(result.events)
                sourceNotices[CalendarSource.GOOGLE] = "Google: ${result.events.size} loaded" +
                    if (result.failures.isEmpty()) "" else "; ${result.failures.size} calendar(s) failed"
                combineEvents()
                renderEvents()
                if (result.failures.isNotEmpty()) {
                    Toast.makeText(this@MainActivity, "Google sync: ${result.failures.joinToString("; ")}",
                        Toast.LENGTH_LONG).show()
                }
                val lastScheduled = prefs.getLong("last_scheduled", 0)
                if (System.currentTimeMillis() - lastScheduled > 60 * 60 * 1000L) {
                    prefs.edit().putLong("last_scheduled", System.currentTimeMillis()).apply()
                    scheduleReminders()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation != googleLoadGeneration) return@launch
                val message = googleFailureDescription(e)
                sourceNotices[CalendarSource.GOOGLE] = message
                android.util.Log.w("GoogleSync", message)
                renderLoadDiagnostics()
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun loadRemoteFeeds(refresh: Boolean, fetchIfMissing: Boolean = true) {
        val generation = ++remoteLoadGeneration
        val (rangeStart, rangeEnd) = viewRange()
        scope.launch {
            try {
                var failures = 0
                val parsed = withContext(Dispatchers.IO) {
                    val repository = IcsFeedRepository(this@MainActivity)
                    buildList {
                        repository.feeds().filter { it.enabled }.forEach { feed ->
                            val ics = try {
                                if (refresh) repository.refresh(feed)
                                else repository.cached(feed.id)
                                    ?: if (fetchIfMissing) repository.refresh(feed) else null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                failures++
                                android.util.Log.w("Flip2Cal", "iCal refresh failed; cached feed kept")
                                repository.cached(feed.id)
                            }
                            if (ics != null) addAll(
                                IcsParser.parse(ics, feed.name, rangeStart = rangeStart, rangeEnd = rangeEnd)
                                    .map { it.copy(markerCalendarId = feed.id) }
                            )
                        }
                    }
                }
                if (generation != remoteLoadGeneration) return@launch
                remoteEvents.clear()
                remoteEvents.addAll(parsed)
                sourceNotices[CalendarSource.ICAL] = "iCal: ${parsed.size} loaded from saved feeds" +
                    if (failures > 0) "; $failures failed; cache kept" else ""
                combineEvents()
                if (allEvents.isNotEmpty()) tvStatus.visibility = View.GONE
                renderEvents()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation != remoteLoadGeneration) return@launch
                sourceNotices[CalendarSource.ICAL] = "iCal: load failed; cache kept"
                tvStatus.visibility = View.VISIBLE
                tvStatus.text = "Remote feed error: ${e.message}"
            }
        }
    }

    private fun viewRange(): Pair<LocalDate, LocalDate> {
        return when (viewMode) {
            CalendarView.MONTH -> displayedMonth.atDay(1) to displayedMonth.atEndOfMonth()
            CalendarView.DAY -> selectedDay to selectedDay
            CalendarView.WEEK -> weekStart() to weekStart().plusDays(6)
            CalendarView.AGENDA -> LocalDate.now().minusDays(CalendarSettings.historyDays(this).toLong()) to LocalDate.now().plusDays(60)
        }
    }

    private fun weekStart(): LocalDate {
        val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        val offset = (selectedDay.dayOfWeek.value - first.value + 7) % 7
        return selectedDay.minusDays(offset.toLong())
    }

    private fun selectView(view: CalendarView, userNavigation: Boolean = true) {
        viewMode = view
        displayedMonth = YearMonth.from(selectedDay)
        findViewById<View>(R.id.mainTitle).visibility = View.GONE
        monthPanel.visibility = if (monthMode) View.VISIBLE else View.GONE
        listView.visibility = if (monthMode) View.GONE else View.VISIBLE
        dayPanel.visibility = if (view == CalendarView.DAY || view == CalendarView.WEEK) View.VISIBLE else View.GONE
        weekStrip.visibility = if (view == CalendarView.WEEK) View.VISIBLE else View.GONE
        val downTarget = when (view) {
            CalendarView.MONTH -> R.id.monthGrid
            CalendarView.AGENDA -> R.id.listView
            else -> R.id.dayPanel
        }
        listOf(tvDayView, tvMonthView, tvWeekView, tvOptions).forEach { it.nextFocusDownId = downTarget }
        listView.nextFocusUpId = if (monthMode) R.id.monthGrid else R.id.tvDayView
        softKeys.set("+New", { newEvent() }, when (view) {
            CalendarView.DAY -> "Week"
            CalendarView.WEEK -> "Month"
            CalendarView.MONTH -> "Today"
            CalendarView.AGENDA -> "Day"
        }, { cycleView() })
        if (userNavigation) {
            userNavigated = true
            lastSelectedEvent = null
            reloadViewRange()
        } else if (monthMode) updateMonthGrid()
        if (monthMode) monthGrid.requestFocus() else if (view == CalendarView.AGENDA) listView.requestFocus() else dayPanel.requestFocus()
    }

    private fun cycleView() {
        when (viewMode) {
            CalendarView.DAY -> selectView(CalendarView.WEEK)
            CalendarView.WEEK -> selectView(CalendarView.MONTH)
            CalendarView.MONTH -> {
                selectedDay = LocalDate.now()
                selectView(CalendarView.DAY)
            }
            CalendarView.AGENDA -> selectView(CalendarView.DAY)
        }
    }

    private fun changeDay(amount: Long) {
        maintainDayFocus = listView.hasFocus() || (dayPanel.hasFocus() && maintainDayFocus)
        selectedDay = selectedDay.plusDays(amount)
        displayedMonth = YearMonth.from(selectedDay)
        lastSelectedEvent = null
        reloadViewRange()
        if (maintainDayFocus && !listView.hasFocus()) dayPanel.requestFocus()
    }

    private fun newEvent() {
        val selected = listView.selectedItem as? ListItem.Event
        val date = if (viewMode == CalendarView.AGENDA) selected?.event?.dateKey ?: todayDateStr() else selectedDay.toString()
        EventEditActivity.startForNew(this, date)
    }

    private fun reloadViewRange() {
        googleLoadGeneration++
        renderEvents()
        loadLocalEvents()
        loadRemoteFeeds(refresh = false, fetchIfMissing = false)
        loadICloudEvents()
        if (GoogleSettings.enabled(this) && GoogleSettings.connected(this)) {
            fetchCalendarEvents()
        }
    }

    private fun combineEvents() {
        allEvents.clear()
        val enabledGoogle = if (GoogleSettings.enabled(this)) {
            googleEvents.filter { GoogleSettings.calendarEnabled(this, it.calendarId) }
        } else emptyList()
        allEvents.addAll(visibleCalendarEvents(localEvents, remoteEvents, enabledGoogle,
            prefs.getBoolean(CalendarSettings.KEY_SHOW_ICAL_EVENTS, true),
            prefs.getBoolean(CalendarSettings.KEY_SHOW_GOOGLE_EVENTS, true)))
        if (prefs.getBoolean(CalendarSettings.KEY_SHOW_ICLOUD_EVENTS, true)) allEvents.addAll(iCloudEvents)
    }

    private var manualRefresh: Job? = null
    private var feedbackJob: Job? = null
    private var diagnosticTimer: Job? = null
    private var diagnosticIndex = 0
    private var diagnosticsActive = true
    private var diagnosticShown = emptyMap<CalendarSource, Int>()
    private val sourceNotices = mutableMapOf<CalendarSource, String>()

    private fun refreshCalendars() {
        if (manualRefresh?.isActive == true) return
        val localGeneration = ++localLoadGeneration
        val remoteGeneration = ++remoteLoadGeneration
        val googleGeneration = ++googleLoadGeneration
        val cloudGeneration = ++iCloudLoadGeneration
        iCloudLoadJob?.cancel()
        feedbackJob?.cancel()
        val feedback = findViewById<TextView>(R.id.tvRefreshFeedback)
        feedback.animate().cancel()
        feedback.alpha = 1f
        feedback.text = "Refreshing calendars..."
        feedback.visibility = View.VISIBLE
        val (from, through) = viewRange()
        manualRefresh = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    refreshCalendarSources(this@MainActivity, from, through, saveGoogleSnapshot = false)
                }
                if (localGeneration == localLoadGeneration) result.local?.let { localEvents.clear(); localEvents.addAll(it) }
                if (remoteGeneration == remoteLoadGeneration) result.feeds?.let { remoteEvents.clear(); remoteEvents.addAll(it) }
                if (googleGeneration == googleLoadGeneration) result.google?.let { googleEvents.clear(); googleEvents.addAll(it) }
                if (cloudGeneration == iCloudLoadGeneration) result.cloud?.let { iCloudEvents.clear(); iCloudEvents.addAll(it.events) }
                sourceNotices.putAll(result.notices)
                iCloudNotice = result.notices[CalendarSource.ICLOUD]
                combineEvents()
                renderEvents()
                finishRefreshFeedback(if (result.failures.isEmpty()) "Feeds refreshed"
                    else "Refresh incomplete; check network or sync settings", result.failures.isNotEmpty())
                if (result.failures.isNotEmpty())
                    Toast.makeText(this@MainActivity, result.summary, Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                finishRefreshFeedback("Refresh failed; cached events kept", true)
                android.util.Log.w("CalendarSync", "Manual refresh failed")
                Toast.makeText(this@MainActivity, feedback.text, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun finishRefreshFeedback(message: String, incomplete: Boolean) {
        val label = findViewById<TextView>(R.id.tvRefreshFeedback)
        label.text = message
        if (!diagnosticsActive) label.visibility = View.GONE
        else feedbackJob = scope.launch {
            delay(if (incomplete) 4000 else 2000)
            label.animate().alpha(0f).setDuration(250).withEndAction { label.visibility = View.GONE }.start()
        }
    }

    private fun renderLoadDiagnostics() {
        val options = listOf(
            Triple(CalendarSource.LOCAL, CalendarSettings.KEY_SHOW_DEVICE_DIAGNOSTICS, "Device"),
            Triple(CalendarSource.ICAL, CalendarSettings.KEY_SHOW_ICAL_DIAGNOSTICS, "iCal"),
            Triple(CalendarSource.GOOGLE, CalendarSettings.KEY_SHOW_GOOGLE_DIAGNOSTICS, "Google"),
            Triple(CalendarSource.ICLOUD, CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS, "iCloud")
        )
        val messages = options.filter { prefs.getBoolean(it.second, false) }.map { (source, _, name) ->
            val notice = if (source == CalendarSource.ICLOUD) iCloudNotice else sourceNotices[source]
            "${notice ?: "$name: ready"}; ${diagnosticShown[source] ?: 0} shown"
        }
        val label = findViewById<TextView>(R.id.tvLoadDiagnostics)
        label.visibility = if (messages.isEmpty()) View.GONE else View.VISIBLE
        if (messages.isNotEmpty()) label.text = messages[diagnosticIndex % messages.size] +
            if (messages.size > 1) " (${diagnosticIndex % messages.size + 1}/${messages.size})" else ""
        if (messages.size <= 1 || !diagnosticsActive) {
            diagnosticTimer?.cancel()
            diagnosticTimer = null
        } else if (diagnosticTimer?.isActive != true) {
            diagnosticTimer = scope.launch {
                while (isActive) {
                    delay(4000)
                    diagnosticIndex = (diagnosticIndex + 1) % messages.size
                    renderLoadDiagnostics()
                }
            }
        }
    }

    private fun loadICloudEvents() {
        val generation = ++iCloudLoadGeneration
        val (start, end) = viewRange()
        iCloudLoadJob?.cancel()
        iCloudNotice = "iCloud: loading saved events..."
        renderEvents()
        iCloudLoadJob = scope.launch {
            try {
                val account = ICloudAccount.get(this@MainActivity)
                val (state, saved) = withContext(Dispatchers.IO) {
                    account.state() to account.cachedDisplay(start, end)
                }
                if (generation != iCloudLoadGeneration) return@launch
                if (saved != null) {
                    iCloudEvents.clear()
                    iCloudEvents.addAll(saved.events)
                    combineEvents()
                    renderEvents()
                }
                val display = withContext(Dispatchers.IO) {
                    state?.let { account.display(it, start, end) }
                }
                if (generation != iCloudLoadGeneration) return@launch
                iCloudEvents.clear()
                if (display != null) iCloudEvents.addAll(display.events)
                if (state == null) iCloudSyncError = null
                iCloudNotice = when {
                    state == null -> null
                    state.selected == null -> "iCloud: select a calendar in calendar settings"
                    else -> buildList {
                        add("${state.events.count { it.localData != null }} saved")
                        add("${display?.events?.size ?: 0} in loaded range")
                        iCloudSyncError?.let { add("sync failed: $it") }
                        if (state.pending > 0) add("${state.pending} pending")
                        if (state.events.any { it.error == "CONFLICT" }) add("conflicts")
                        if (state.events.any { it.error == "UNCERTAIN" }) add("uncertain changes")
                        if (display != null && display.unsupported > 0) add("${display.unsupported} events not displayed")
                        if (display != null && display.viewOnly > 0) add("${display.viewOnly} view-only")
                    }.takeIf { it.isNotEmpty() }?.joinToString(prefix = "iCloud: ", separator = "; ")
                }
                combineEvents()
                renderEvents()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation != iCloudLoadGeneration) return@launch
                android.util.Log.e("ICloudDisplay", "Could not refresh saved iCloud calendar data")
                iCloudNotice = "iCloud: could not refresh saved calendar data"
                combineEvents()
                renderEvents()
            }
        }
    }

    private fun syncICloud(notifyFailure: Boolean = false) {
        if (iCloudSyncJob?.isActive == true) return
        iCloudSyncJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val account = ICloudAccount.get(this@MainActivity)
                    if (account.state()?.selected != null) account.sync()
                }
                iCloudSyncError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                iCloudSyncError = (e as? ICloudSyncFailure)?.safeDescription ?: "unexpected error"
                android.util.Log.w("ICloudSync", "iCloud sync failed: $iCloudSyncError")
                if (notifyFailure) Toast.makeText(this@MainActivity, "iCloud sync failed: $iCloudSyncError",
                    Toast.LENGTH_LONG).show()
            }
            loadICloudEvents()
        }
    }

    private fun loadLocalEvents() {
        val generation = ++localLoadGeneration
        val (start, end) = viewRange()
        scope.launch {
            try {
                val events = withContext(Dispatchers.IO) {
                    localDisplayEvents(LocalCalendarStore.get(this@MainActivity), start, end)
                }
                if (generation != localLoadGeneration) return@launch
                localEvents.clear()
                localEvents.addAll(events)
                combineEvents()
                renderEvents()
            } catch (e: Exception) {
                android.util.Log.e("LocalCalendar", "Could not load local events", e)
                Toast.makeText(this@MainActivity, "Could not load local events", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun changeMonth(amount: Long) {
        displayedMonth = displayedMonth.plusMonths(amount)
        selectedDay = displayedMonth.atDay(selectedDay.dayOfMonth.coerceAtMost(displayedMonth.lengthOfMonth()))
        reloadViewRange()
    }

    private fun updateMonthGrid() {
        val firstDay = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        val cells = monthCells(displayedMonth, firstDay)
        monthLabel.text = displayedMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
        monthWeekdays.removeAllViews()
        for (offset in 0..6) {
            val day = firstDay.plus(offset.toLong())
            monthWeekdays.addView(TextView(this).apply {
                text = day.getDisplayName(TextStyle.NARROW, Locale.getDefault())
                gravity = android.view.Gravity.CENTER
                setTextColor(themeColor(context, R.attr.calendarTextSecondary))
                textSize = 12f
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        val showHolidays = prefs.getBoolean(OptionsActivity.KEY_SHOW_HOLIDAYS, false)
        val hideFuture = prefs.getBoolean(OptionsActivity.KEY_HIDE_FUTURE, false)
        val marked = allEvents.filter {
            (showHolidays || !it.isHoliday) && (!hideFuture || it.dateKey <= todayDateStr())
        }.map { it.dateKey }.toSet()
        val focusedDate = if (monthGrid.hasFocus()) monthGrid.selectedItem as? LocalDate else null
        monthGrid.adapter = object : BaseAdapter() {
            override fun getCount() = cells.size
            override fun getItem(position: Int) = cells[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun areAllItemsEnabled() = false
            override fun isEnabled(position: Int) = cells[position] != null
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val date = cells[position]
                return TextView(this@MainActivity).apply {
                    layoutParams = android.widget.AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (monthGrid.height / 6).coerceAtLeast((28 * resources.displayMetrics.density).toInt())
                    )
                    gravity = android.view.Gravity.CENTER
                    textSize = 16f
                    text = if (date == null) "" else "${date.dayOfMonth}${if (date.toString() in marked) "•" else ""}"
                    setTextColor(themeColor(context, if (date == selectedDay) androidx.appcompat.R.attr.colorAccent else R.attr.calendarTextPrimary))
                }
            }
        }
        val focusedPosition = focusedDate?.let(cells::indexOf) ?: -1
        val position = if (focusedPosition >= 0) focusedPosition else cells.indexOf(selectedDay)
        if (position >= 0) monthGrid.setSelection(position)
    }

    private fun renderEvents() {
        refreshDisplayedDay()
        val previousEvent = if (userNavigated) lastSelectedEvent else null
        val previousTop = listView.selectedView?.top
        val showHolidays = prefs.getBoolean(OptionsActivity.KEY_SHOW_HOLIDAYS, false)
        val hideFuture = prefs.getBoolean(OptionsActivity.KEY_HIDE_FUTURE, false)
        val daysAhead = prefs.getInt(OptionsActivity.KEY_DAYS_AHEAD, OptionsActivity.DEFAULT_DAYS_AHEAD)
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val todayKey = sdf.format(Date())
        val historyKey = LocalDate.now().minusDays(CalendarSettings.historyDays(this).toLong()).toString()
        val cutoffDate = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, daysAhead) }
        val cutoffKey = sdf.format(cutoffDate.time)
        val filtered = orderCalendarEvents(allEvents.filter { event ->
            if (!showHolidays && event.isHoliday) return@filter false
            if (viewMode != CalendarView.AGENDA && event.dateKey != selectedDay.toString()) return@filter false
            if (viewMode == CalendarView.AGENDA && event.dateKey < historyKey) return@filter false
            if (hideFuture && event.dateKey > todayKey) return@filter false
            if (viewMode == CalendarView.AGENDA && event.dateKey > cutoffKey) return@filter false
            true
        })
        val items = mutableListOf<ListItem>()
        var lastDate = ""
        for (event in filtered) {
            if (viewMode == CalendarView.AGENDA && event.dateKey != lastDate) {
                items.add(ListItem.DateHeader(formatDateHeader(event.dateKey)))
                lastDate = event.dateKey
            }
            items.add(ListItem.Event(event))
        }
        tvStatus.visibility = if (monthMode) View.GONE else if (viewMode != CalendarView.AGENDA) {
            if (filtered.isEmpty()) View.VISIBLE else View.GONE
        } else if (filtered.any { it.dateKey == todayKey }) View.GONE else View.VISIBLE
        if (monthMode) updateMonthGrid()
        val dateLabel = selectedDay.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault()))
        findViewById<TextView>(R.id.tvSelectedDate).text =
            if (viewMode == CalendarView.DAY && selectedDay == LocalDate.now()) "$dateLabel · TODAY" else dateLabel
        if (viewMode == CalendarView.WEEK) {
            weekStrip.removeAllViews()
            for (offset in 0..6) {
                val date = weekStart().plusDays(offset.toLong())
                weekStrip.addView(TextView(this).apply {
                    gravity = android.view.Gravity.CENTER
                    textSize = 12f
                    text = "${date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault())}\n${date.dayOfMonth}${if (allEvents.any { it.dateKey == date.toString() }) "•" else ""}"
                    setTextColor(themeColor(context, if (date == selectedDay) androidx.appcompat.R.attr.colorAccent else R.attr.calendarTextPrimary))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
        }
        if (items.isEmpty()) tvStatus.text = if (viewMode != CalendarView.AGENDA) "No events on $selectedDay" else "No events in the next $daysAhead days"
        else if (viewMode == CalendarView.AGENDA && filtered.none { it.dateKey >= todayKey }) tvStatus.text = "No upcoming events; scroll up for history"
        else if (viewMode == CalendarView.AGENDA && tvStatus.visibility == View.VISIBLE) tvStatus.text = "No events today"
        diagnosticShown = (if (monthMode) allEvents.filter {
            (showHolidays || !it.isHoliday) && (!hideFuture || it.dateKey <= todayKey)
        } else filtered).groupingBy { it.source }.eachCount()
        renderLoadDiagnostics()
        val adapter = object : ArrayAdapter<ListItem>(this, 0, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                return when (val item = items[position]) {
                    is ListItem.DateHeader -> {
                        val tv = TextView(context)
                        tv.text = item.label
                        tv.setTextColor(themeColor(context, R.attr.calendarTextPrimary))
                        tv.textSize = 16f
                        tv.setPadding(12, 10, 12, 6)
                        tv.setBackgroundColor(themeColor(context, R.attr.calendarToolbarSurface))
                        tv.typeface = android.graphics.Typeface.DEFAULT_BOLD
                        tv.isFocusable = false
                        tv
                    }
                    is ListItem.Event -> {
                        val container = android.widget.LinearLayout(context)
                        container.orientation = android.widget.LinearLayout.HORIZONTAL
                        container.setPadding(16, 12, 16, 12)
                        container.isFocusable = false
                        container.isClickable = false
                        val colorBar = View(context)
                        val params = android.widget.LinearLayout.LayoutParams(6, ViewGroup.LayoutParams.MATCH_PARENT)
                        params.marginEnd = 12
                        colorBar.layoutParams = params
                        colorBar.setBackgroundColor(markerColors.colorFor(item.event))
                        val textLayout = android.widget.LinearLayout(context)
                        textLayout.orientation = android.widget.LinearLayout.VERTICAL
                        textLayout.isFocusable = false
                        val tvTitle = TextView(context)
                        tvTitle.text = EmojiTags.title(item.event.title, item.event.tag)
                        tvTitle.setTextColor(themeColor(context, R.attr.calendarTextPrimary))
                        tvTitle.textSize = 18f
                        tvTitle.isFocusable = false
                        val tvTime = TextView(context)
                        tvTime.text = if (item.event.isAllDay) "All day"
                        else "${item.event.startTime} – ${item.event.endTime}"
                        tvTime.append(when (item.event.source) {
                            CalendarSource.ICLOUD -> " · iCloud"
                            CalendarSource.ICAL -> " · iCal"
                            else -> ""
                        })
                        tvTime.setTextColor(themeColor(context, R.attr.calendarTextMuted))
                        tvTime.textSize = 16f
                        tvTime.isFocusable = false
                        textLayout.addView(tvTitle)
                        textLayout.addView(tvTime)
                        container.addView(colorBar)
                        container.addView(textLayout)
                        container
                    }
                }
            }

            override fun getItemViewType(position: Int): Int {
                return when (items[position]) {
                    is ListItem.DateHeader -> 0
                    is ListItem.Event -> 1
                }
            }

            override fun getViewTypeCount() = 2
            override fun isEnabled(position: Int) = items[position] is ListItem.Event
        }

        val restoreEventFocus = !monthMode && (listView.hasFocus() || (maintainDayFocus && dayPanel.hasFocus()))
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, position, _ ->
            val item = items[position]
            if (item is ListItem.Event) {
                showEventDetail(item.event)
            }
        }
        listView.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>, view: View?, position: Int, id: Long) {
                lastSelectedEvent = (parent.getItemAtPosition(position) as? ListItem.Event)?.event
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>) = Unit
        })

        val restoredPosition = if (previousEvent == null) -1 else items.indexOfFirst {
            it is ListItem.Event && it.event.calendarId == previousEvent.calendarId &&
                it.event.eventId == previousEvent.eventId && it.event.dateKey == previousEvent.dateKey
        }
        val position = if (restoredPosition >= 0) restoredPosition else if (viewMode == CalendarView.AGENDA)
            initialEventPosition(items, todayKey) else items.indexOfFirst { it is ListItem.Event }
        listView.post {
            if (listView.adapter === adapter && position >= 0) {
                val top = if (restoredPosition >= 0 && previousTop != null) previousTop
                    else if (viewMode == CalendarView.AGENDA) (32 * resources.displayMetrics.density).toInt()
                    else 0
                listView.setSelectionFromTop(position, top)
                if ((!userNavigated || restoreEventFocus) && !monthMode) listView.requestFocus()
            }
            if (listView.adapter === adapter && restoreEventFocus && position < 0) dayPanel.requestFocus()
        }
    }

    private fun formatDateHeader(dateKey: String): String {
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val date = sdf.parse(dateKey) ?: return dateKey
            SimpleDateFormat("EEE, MMM d", Locale.US).format(date)
        } catch (e: Exception) {
            dateKey
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::softKeys.isInitialized && softKeys.dispatch(event)) return true
        if (::dayPanel.isInitialized && (dayPanel.isFocused ||
                findViewById<View>(R.id.tvSelectedDate).isFocused) &&
            event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) refreshCalendars()
            return true
        }
        if (::dayPanel.isInitialized && viewMode in listOf(CalendarView.DAY, CalendarView.WEEK) &&
            (dayPanel.hasFocus() || listView.hasFocus()) &&
            event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (event.action == KeyEvent.ACTION_DOWN) changeDay(if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            return true
        }
        if (::listView.isInitialized && event.keyCode == KeyEvent.KEYCODE_STAR) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                displayedMonth = YearMonth.now()
                selectedDay = LocalDate.now()
                userNavigated = false
                lastSelectedEvent = null
                reloadViewRange()
                if (monthMode) {
                    val cells = monthCells(displayedMonth, WeekFields.of(Locale.getDefault()).firstDayOfWeek)
                    monthGrid.setSelection(cells.indexOf(selectedDay))
                    monthGrid.requestFocus()
                } else if (viewMode == CalendarView.AGENDA) listView.requestFocus() else dayPanel.requestFocus()
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_POUND && ::tvDayView.isInitialized) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                userNavigated = true
                tvDayView.requestFocus()
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in listOf(
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER
            )) {
            userNavigated = true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) userNavigated = true
        return super.dispatchTouchEvent(event)
    }

    private fun showEventDetail(event: CalendarEvent) {
        val msg = buildString {
            val lastDate = if (event.isAllDay) event.allDayEndDate?.let { LocalDate.parse(it).minusDays(1) }
                else event.endMillis?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }
            if (lastDate != null && lastDate.toString() != event.occurrenceDateKey)
                appendLine("${event.occurrenceDateKey} – $lastDate")
            if (event.isAllDay) {
                appendLine("All day")
            } else {
                appendLine("${event.startTime} – ${event.endTime}")
            }
            if (event.location.isNotEmpty()) {
                appendLine("📍 ${event.location}")
            }
            if (event.description.isNotEmpty()) {
                appendLine()
                appendLine(event.description)
                appendLine()
            }
            appendLine(event.calendarName)
        }
        val checkReadOnly = event.source == CalendarSource.ICLOUD && event.isReadOnly
        val builder = android.app.AlertDialog.Builder(this)
            .setTitle(EmojiTags.title(event.title, event.tag))
            .setMessage(if (checkReadOnly) "$msg\nRead only: checking editing restrictions..." else msg)
            .setNeutralButton("Share") { _, _ ->
                EventTransferFlow(this) {
                    loadLocalEvents()
                    fetchCalendarEvents()
                    loadICloudEvents()
                }.share(event,
                    export = {
                        if (event.calendarId.startsWith(LocalCalendarStore.PREFIX))
                            exporter.event(event.eventId, LocalDate.parse(event.occurrenceDateKey))
                        else exporter.external(event)
                    },
                    text = {
                        val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, "${EmojiTags.title(event.title, event.tag)}\n${event.dateKey}\n$msg")
                        try {
                            startActivity(Intent.createChooser(share, "Share event"))
                        } catch (e: android.content.ActivityNotFoundException) {
                            Toast.makeText(this, "No app available to share", Toast.LENGTH_LONG).show()
                        }
                    })
            }
            .setNegativeButton("Close") { d, _ -> d.dismiss() }
        if (!event.isReadOnly) {
            builder.setPositiveButton("Edit") { d, _ ->
                d.dismiss()
                    EventEditActivity.startForEdit(
                        this,
                        event.eventId,
                        event.calendarId,
                        event.title,
                        event.occurrenceDateKey,
                        event.startTime,
                        event.endTime,
                        event.isAllDay,
                        event.isRecurring,
                        event.location,
                        event.description,
                        event.tag,
                        event.startMillis,
                        event.endMillis,
                        event.allDayEndDate
                    )
            }
        }
        val dialog = builder.create()
        dialog.showWithDpadFocusHighlight()
        if (checkReadOnly) scope.launch {
            try {
                val reason = withContext(Dispatchers.IO) {
                    ICloudAccount.get(this@MainActivity).readOnlyReason(event.eventId)
                } ?: "The saved view is out of date. Refresh the calendar and reopen this event"
                if (dialog.isShowing) dialog.setMessage("$msg\nRead only: $reason")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (dialog.isShowing) dialog.setMessage(
                    "$msg\nCould not check editing restrictions. Refresh the calendar and try again.")
            }
        }
    }

    private fun todayDateStr(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    private fun refreshDisplayedDay() {
        val today = todayDateStr()
        if (today != displayedDay) {
            displayedDay = today
            userNavigated = false
            lastSelectedEvent = null
            updateTitle()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::prefs.isInitialized) return
        diagnosticsActive = true
        renderLoadDiagnostics()
        refreshDisplayedDay()
        loadLocalEvents()
        loadRemoteFeeds(refresh = false, fetchIfMissing = false)
        loadICloudEvents()
        syncICloud()
        iCloudTimer?.cancel()
        iCloudTimer = scope.launch {
            while (isActive) {
                delay(15 * 60 * 1000L)
                syncICloud()
            }
        }
        if (!firstResume) {
            if (GoogleSettings.enabled(this) && GoogleSettings.connected(this)) {
                combineEvents()
                renderEvents()
                fetchCalendarEvents()
            }
            else {
                googleLoadGeneration++
                googleEvents.clear()
                combineEvents()
                renderEvents()
            }
        }
        firstResume = false
    }

    override fun onPause() {
        diagnosticsActive = false
        diagnosticTimer?.cancel()
        diagnosticTimer = null
        feedbackJob?.cancel()
        findViewById<TextView>(R.id.tvRefreshFeedback).apply {
            animate().cancel()
            visibility = View.GONE
        }
        iCloudTimer?.cancel()
        iCloudTimer = null
        super.onPause()
    }

    private fun scheduleReminders() {
        val intent = Intent(this, ReminderSchedulerService::class.java)
        startForegroundService(intent)
    }

    override fun onDestroy() {
        getSharedPreferences(IcsFeedRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(feedCacheListener)
        getSharedPreferences("google_calendar_cache", Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(googleCacheListener)
        super.onDestroy()
        scope.cancel()
    }
}