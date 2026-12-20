package com.walleye001.flipcal2

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.KeyEvent
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.*

class EventEditActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_EVENT_ID = "event_id"
        const val EXTRA_CALENDAR_ID = "calendar_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_DATE = "date"
        const val EXTRA_START_TIME = "start_time"
        const val EXTRA_END_TIME = "end_time"
        const val EXTRA_IS_ALL_DAY = "is_all_day"
        const val EXTRA_IS_NEW = "is_new"
        const val EXTRA_IS_RECURRING = "is_recurring"
        const val EXTRA_LOCATION = "location"
        const val EXTRA_DESCRIPTION = "description"
        const val EXTRA_TAG = "tag"
        const val EXTRA_START_MILLIS = "start_millis"
        const val EXTRA_END_MILLIS = "end_millis"
        const val EXTRA_ALL_DAY_END = "all_day_end"
        private const val CUSTOM_TAGS = "custom_tags"

        val REMINDER_OPTIONS = listOf(
            Pair("10 minutes before", 10),
            Pair("15 minutes before", 15),
            Pair("30 minutes before", 30),
            Pair("1 hour before", 60),
            Pair("2 hours before", 120),
            Pair("1 day before", 1440),
            Pair("2 days before", 2880)
        )

        val RECURRENCE_OPTIONS = listOf(
            Pair("Does not repeat", ""),
            Pair("Weekly", "RRULE:FREQ=WEEKLY"),
            Pair("Monthly", "RRULE:FREQ=MONTHLY"),
            Pair("Annually", "RRULE:FREQ=YEARLY")
        )

        fun startForNew(context: Context, date: String) {
            val intent = Intent(context, EventEditActivity::class.java)
            intent.putExtra(EXTRA_IS_NEW, true)
            intent.putExtra(EXTRA_DATE, date)
            context.startActivity(intent)
        }

        fun startForEdit(context: Context, eventId: String, calendarId: String,
                         title: String, date: String, startTime: String,
                         endTime: String, isAllDay: Boolean, isRecurring: Boolean,
                         location: String = "", description: String = "", tag: String = "",
                         startMillis: Long? = null, endMillis: Long? = null, allDayEnd: String? = null) {
            val intent = Intent(context, EventEditActivity::class.java)
            intent.putExtra(EXTRA_IS_NEW, false)
            intent.putExtra(EXTRA_EVENT_ID, eventId)
            intent.putExtra(EXTRA_CALENDAR_ID, calendarId)
            intent.putExtra(EXTRA_TITLE, title)
            intent.putExtra(EXTRA_DATE, date)
            intent.putExtra(EXTRA_START_TIME, startTime)
            intent.putExtra(EXTRA_END_TIME, endTime)
            intent.putExtra(EXTRA_IS_ALL_DAY, isAllDay)
            intent.putExtra(EXTRA_IS_RECURRING, isRecurring)
            intent.putExtra(EXTRA_LOCATION, location)
            intent.putExtra(EXTRA_DESCRIPTION, description)
            intent.putExtra(EXTRA_TAG, tag)
            startMillis?.let { intent.putExtra(EXTRA_START_MILLIS, it) }
            endMillis?.let { intent.putExtra(EXTRA_END_MILLIS, it) }
            allDayEnd?.let { intent.putExtra(EXTRA_ALL_DAY_END, it) }
            context.startActivity(intent)
        }
    }

    private lateinit var etTitle: EditText
    private lateinit var btnDate: Button
    private lateinit var btnEndDate: Button
    private lateinit var etStartSecond: EditText
    private lateinit var etEndSecond: EditText
    private lateinit var switchAllDay: Switch
    private lateinit var btnStartTime: Button
    private lateinit var btnEndTime: Button
    private lateinit var spinnerCalendar: Spinner
    private lateinit var spinnerRecurrence: Spinner
    private lateinit var labelStartTime: TextView
    private lateinit var labelEndTime: TextView
    private lateinit var btnSave: Button
    private lateinit var btnDelete: Button
    private lateinit var cbReminder1: CheckBox
    private lateinit var cbReminder2: CheckBox
    private lateinit var cbReminder3: CheckBox
    private lateinit var spinnerReminder1: Spinner
    private lateinit var spinnerReminder2: Spinner
    private lateinit var spinnerReminder3: Spinner
    private lateinit var applyToAllRow: View
    private lateinit var cbApplyToAll: CheckBox
    private lateinit var recurringBanner: View
    private lateinit var etLocation: EditText
    private lateinit var etDescription: EditText
    private lateinit var spinnerTag: Spinner
    private lateinit var etCustomTag: EditText
    private lateinit var etCustomReminder: EditText
    private lateinit var softKeys: SoftKeyBar
    private lateinit var exporter: IcsExportController
    private var tagChoices = emptyList<Pair<String, String>>()
    private var remindersLoaded = false
    private var initialReminderMinutes = emptyList<Int>()
    private val preservedReminders = mutableListOf<JSONObject>()

    private var selectedDate = Calendar.getInstance()
    private var selectedEndDate = LocalDate.now()
    private var secondsExpanded = false
    private var startHour = run {
        val cal = Calendar.getInstance()
        // Round up to next hour
        if (cal.get(Calendar.MINUTE) > 0) (cal.get(Calendar.HOUR_OF_DAY) + 1) % 24
        else cal.get(Calendar.HOUR_OF_DAY)
    }
    private var startMinute = 0
    private var endHour = (startHour + 1) % 24
    private var endMinute = 0
    private var isAllDay = false
    private var isNew = true
    private var isRecurring = false
    private var eventId = ""
    private var calendarId = ""
    private var localOriginal: LocalEvent? = null
    private var iCloudOriginal: ICloudEditable? = null
    private var occurrenceDate: LocalDate? = null
    private var calendars = listOf<Triple<String, String, Int>>()
    private var localCalendarOptions = emptyList<Triple<String, String, Int>>()
    private var googleCalendarOptions = emptyList<Triple<String, String, Int>>()
    private var iCloudCalendarOptions = emptyList<Triple<String, String, Int>>()

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    override fun onCreate(savedInstanceState: Bundle?) {
        CalendarSettings.applyTheme(this)
        super.onCreate(savedInstanceState)
        exporter = IcsExportController(this) { localEventChanged() }
        setContentView(R.layout.activity_event_edit)
        installDpadFocusHighlight()

        etTitle = findViewById(R.id.etTitle)
        btnDate = findViewById(R.id.btnDate)
        btnEndDate = findViewById(R.id.btnEndDate)
        etStartSecond = findViewById(R.id.etStartSecond)
        etEndSecond = findViewById(R.id.etEndSecond)
        secondsExpanded = savedInstanceState?.getBoolean("secondsExpanded") ?: false
        findViewById<Button>(R.id.btnSeconds).setOnClickListener {
            secondsExpanded = !secondsExpanded
            updateTimeVisibility()
        }
        switchAllDay = findViewById(R.id.switchAllDay)
        btnStartTime = findViewById(R.id.btnStartTime)
        btnEndTime = findViewById(R.id.btnEndTime)
        spinnerCalendar = findViewById(R.id.spinnerCalendar)
        spinnerRecurrence = findViewById(R.id.spinnerRecurrence)
        labelStartTime = findViewById(R.id.labelStartTime)
        labelEndTime = findViewById(R.id.labelEndTime)
        btnSave = findViewById(R.id.btnSave)
        btnDelete = findViewById(R.id.btnDelete)
        cbReminder1 = findViewById(R.id.cbReminder1)
        cbReminder2 = findViewById(R.id.cbReminder2)
        cbReminder3 = findViewById(R.id.cbReminder3)
        spinnerReminder1 = findViewById(R.id.spinnerReminder1)
        spinnerReminder2 = findViewById(R.id.spinnerReminder2)
        spinnerReminder3 = findViewById(R.id.spinnerReminder3)
        applyToAllRow = findViewById(R.id.applyToAllRow)
        cbApplyToAll = findViewById(R.id.cbApplyToAll)
        recurringBanner = findViewById(R.id.recurringBanner)
        etLocation = findViewById(R.id.etLocation)
        etDescription = findViewById(R.id.etDescription)
        spinnerTag = findViewById(R.id.spinnerTag)
        etCustomTag = findViewById(R.id.etCustomTag)
        etCustomReminder = findViewById(R.id.etCustomReminder)
        softKeys = SoftKeyBar(this)
        softKeys.set("Back", { finish() }, "Save", { btnSave.performClick() })
        etTitle.requestFocus()

        isNew = intent.getBooleanExtra(EXTRA_IS_NEW, true)
        isRecurring = intent.getBooleanExtra(EXTRA_IS_RECURRING, false)
        title = if (isNew) "New Event" else "Edit Event"

        // Setup reminder spinners
        val reminderLabels = REMINDER_OPTIONS.map { it.first }
        val reminderAdapter = { ->
            ArrayAdapter(this, R.layout.spinner_item, reminderLabels).also {
                it.setDropDownViewResource(R.layout.spinner_item)
            }
        }
        spinnerReminder1.adapter = reminderAdapter()
        spinnerReminder2.adapter = reminderAdapter()
        spinnerReminder3.adapter = reminderAdapter()

        spinnerReminder1.setSelection(0)
        spinnerReminder2.setSelection(3)
        spinnerReminder3.setSelection(5)

        // Setup recurrence spinner
        val recurrenceAdapter = ArrayAdapter(this,
            R.layout.spinner_item,
            RECURRENCE_OPTIONS.map { it.first })
        recurrenceAdapter.setDropDownViewResource(R.layout.spinner_item)
        spinnerRecurrence.adapter = recurrenceAdapter

        if (isNew) {
            cbReminder1.isChecked = true
            cbReminder2.isChecked = false
            cbReminder3.isChecked = false
        }
        setupTags(intent.getStringExtra(EXTRA_TAG) ?: "")

        // Show delete and applyToAll for edits
        if (!isNew) {
            btnDelete.visibility = View.VISIBLE
            etTitle.setText(intent.getStringExtra(EXTRA_TITLE) ?: "")
            eventId = intent.getStringExtra(EXTRA_EVENT_ID) ?: ""
            calendarId = intent.getStringExtra(EXTRA_CALENDAR_ID) ?: ""
            isAllDay = intent.getBooleanExtra(EXTRA_IS_ALL_DAY, false)
            switchAllDay.isChecked = isAllDay
            etLocation.setText(intent.getStringExtra(EXTRA_LOCATION) ?: "")
            etDescription.setText(intent.getStringExtra(EXTRA_DESCRIPTION) ?: "")

            if (isRecurring) {
                findViewById<View>(R.id.recurringBanner).visibility = View.VISIBLE
            }

            val startTimeStr = intent.getStringExtra(EXTRA_START_TIME) ?: "9:00 AM"
            val endTimeStr = intent.getStringExtra(EXTRA_END_TIME) ?: "10:00 AM"
            parseTimeInto(startTimeStr, true)
            parseTimeInto(endTimeStr, false)
            if (calendarId.startsWith(LocalCalendarStore.PREFIX)) {
                try {
                    localOriginal = LocalCalendarStore.get(this).events().first { it.id == eventId }
                    occurrenceDate = if (isRecurring) LocalDate.parse(intent.getStringExtra(EXTRA_DATE))
                        else localOriginal!!.date
                    showLocalReminders(localOriginal!!.reminders)
                    findViewById<Button>(R.id.btnShare).visibility = View.VISIBLE
                } catch (e: Exception) {
                    Toast.makeText(this, "Could not load local event: ${e.message}", Toast.LENGTH_LONG).show()
                    finish()
                    return
                }
            } else if (calendarId.startsWith(ICloudAccount.PREFIX)) {
                loadICloudOriginal()
            } else {
                setReminderInputsEnabled(false)
                loadEventReminders(eventId, calendarId)
            }
            // Hide recurrence option when editing - it only applies to new events
            findViewById<TextView>(R.id.labelRepeat).visibility = View.GONE
            spinnerRecurrence.visibility = View.GONE
        }

        // Parse date
        val dateStr = intent.getStringExtra(EXTRA_DATE) ?: ""
        if (dateStr.isNotEmpty()) {
            try {
                val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                val date = sdf.parse(dateStr)
                if (date != null) selectedDate.time = date
            } catch (e: Exception) { }
        }
        selectedEndDate = dateValue()
        val zone = java.time.ZoneId.systemDefault()
        if (!isNew) {
            if (intent.hasExtra(EXTRA_START_MILLIS) && !isAllDay) {
                val start = java.time.Instant.ofEpochMilli(intent.getLongExtra(EXTRA_START_MILLIS, 0)).atZone(zone)
                selectedDate.set(start.year, start.monthValue - 1, start.dayOfMonth)
                startHour = start.hour
                startMinute = start.minute
                etStartSecond.setText(start.second.toString())
            }
            if (intent.hasExtra(EXTRA_END_MILLIS) && !isAllDay) {
                val end = java.time.Instant.ofEpochMilli(intent.getLongExtra(EXTRA_END_MILLIS, 0)).atZone(zone)
                selectedEndDate = end.toLocalDate()
                endHour = end.hour
                endMinute = end.minute
                etEndSecond.setText(end.second.toString())
            } else if (isAllDay) {
                intent.getStringExtra(EXTRA_ALL_DAY_END)?.let { selectedEndDate = LocalDate.parse(it).minusDays(1) }
            }
            localOriginal?.let { original ->
                val day = if (isRecurring) occurrenceDate ?: original.date else original.date
                showTiming(original, day)
            }
        } else if (endHour < startHour) selectedEndDate = selectedEndDate.plusDays(1)
        savedInstanceState?.let { secondsExpanded = it.getBoolean("secondsExpanded") }
        if (savedInstanceState == null && (etStartSecond.text.toString().toIntOrNull() != 0 ||
            etEndSecond.text.toString().toIntOrNull() != 0)) secondsExpanded = true
        updateDateButton()
        updateTimeButtons()
        updateTimeVisibility()

        btnDate.setOnClickListener {
            DatePickerDialog(this,
                { _, year, month, day ->
                    val span = ChronoUnit.DAYS.between(dateValue(), selectedEndDate)
                    selectedDate.set(year, month, day)
                    selectedEndDate = dateValue().plusDays(span)
                    updateDateButton()
                },
                selectedDate.get(Calendar.YEAR),
                selectedDate.get(Calendar.MONTH),
                selectedDate.get(Calendar.DAY_OF_MONTH)
            ).showWithDpadFocusHighlight()
        }

        btnEndDate.setOnClickListener {
            DatePickerDialog(this, { _, year, month, day ->
                selectedEndDate = LocalDate.of(year, month + 1, day)
                updateDateButton()
            }, selectedEndDate.year, selectedEndDate.monthValue - 1, selectedEndDate.dayOfMonth)
                .showWithDpadFocusHighlight()
        }

        switchAllDay.setOnCheckedChangeListener { _, checked ->
            isAllDay = checked
            updateTimeVisibility()
        }

        btnStartTime.setOnClickListener {
            showTimePicker(startHour, startMinute) { hour, minute ->
                startHour = hour
                startMinute = minute
                if (selectedEndDate == dateValue() &&
                    (endHour < startHour || (endHour == startHour && endMinute <= startMinute))) {
                    endHour = (startHour + 1) % 24
                    endMinute = startMinute
                    if (endHour < startHour) selectedEndDate = dateValue().plusDays(1)
                }
                updateDateButton()
                updateTimeButtons()
            }
        }

        btnEndTime.setOnClickListener {
            showTimePicker(endHour, endMinute) { hour, minute ->
                endHour = hour
                endMinute = minute
                updateTimeButtons()
            }
        }

        btnSave.setOnClickListener { saveEvent() }
        btnDelete.setOnClickListener { confirmDelete() }
        findViewById<Button>(R.id.btnShare).setOnClickListener { shareSavedLocalEvent() }

        loadCalendars()
    }

    private fun showTimePicker(hour: Int, minute: Int, selected: (Int, Int) -> Unit) {
        var currentHour = hour
        val dialog = object : TimePickerDialog(this, R.style.CalendarTimePickerDialog,
            { _, pickedHour, pickedMinute -> selected(pickedHour, pickedMinute) }, hour, minute, false) {
            private var heldKey = KeyEvent.KEYCODE_UNKNOWN
            private var heldSince = 0L
            private var initialHour = hour
            private var initialMinute = minute
            private var stepped = false
            private var lastStep = 0L

            override fun onTimeChanged(view: TimePicker, hourOfDay: Int, minute: Int) {
                currentHour = hourOfDay
                super.onTimeChanged(view, hourOfDay, minute)
            }

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                val vertical = event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                if (!vertical || event.action == KeyEvent.ACTION_UP) {
                    heldKey = KeyEvent.KEYCODE_UNKNOWN
                    return super.dispatchKeyEvent(event)
                }
                if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
                val minutes = generateSequence(currentFocus) { it.parent as? View }
                    .filterIsInstance<NumberPicker>().firstOrNull { it.minValue == 0 && it.maxValue == 59 }
                if (minutes == null) {
                    heldKey = KeyEvent.KEYCODE_UNKNOWN
                    return super.dispatchKeyEvent(event)
                }
                if (heldKey != event.keyCode || heldSince != event.downTime) {
                    heldKey = event.keyCode
                    heldSince = event.downTime
                    initialHour = currentHour
                    initialMinute = minutes.value
                    stepped = false
                    return super.dispatchKeyEvent(event)
                }
                // Keep the initial one-minute step, but do not let repeats race past the first quarter-hour.
                if (event.eventTime - heldSince < 2000 || (stepped && event.eventTime - lastStep < 500)) return true
                val base = if (stepped) minutes.value else initialMinute
                val baseHour = if (stepped) currentHour else initialHour
                val change = if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 15 - base % 15
                    else -(if (base % 15 == 0) 15 else base % 15)
                val total = (baseHour * 60 + base + change + 1440) % 1440
                updateTime(total / 60, total % 60)
                stepped = true
                lastStep = event.eventTime
                return true
            }
        }
        dialog.showWithDpadFocusHighlight()
    }

    private fun localEventChanged() {
        setResult(RESULT_OK)
        val date = occurrenceDate ?: return
        try {
            val current = LocalCalendarStore.get(this).events().firstOrNull { it.id == eventId }
            if (current == null || localOccurrences(current, date, date).isEmpty()) finish()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not reload device event: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun shareSavedLocalEvent() {
        val date = occurrenceDate
        if (date == null) {
            Toast.makeText(this, "No saved event to share", Toast.LENGTH_LONG).show()
            return
        }
        val event = try {
            val saved = LocalCalendarStore.get(this).events().firstOrNull { it.id == eventId }
                ?: throw IllegalStateException("Event no longer exists")
            check(localOccurrences(saved, date, date).isNotEmpty()) { "This occurrence no longer exists" }
            saved
        } catch (e: Exception) {
            Toast.makeText(this, "Could not load saved event: ${e.message}", Toast.LENGTH_LONG).show()
            return
        }
        val saved = CalendarEvent(event.title, "", "", event.allDay, "", null, false, date.toString(),
            eventId = event.id, calendarId = event.calendarId, isRecurring = event.recurrence.isNotEmpty(),
            location = event.location, description = event.description, tag = event.tag, source = CalendarSource.LOCAL)
        EventTransferFlow(this) { localEventChanged() }.share(saved,
            export = { exporter.event(event.id, date) },
            text = {
                val format = java.time.format.DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
                fun time(minutes: Int) = java.time.LocalTime.of(minutes / 60, minutes % 60).format(format)
                val text = buildString {
                    appendLine(EmojiTags.title(event.title, event.tag))
                    appendLine(date.toString())
                    appendLine(if (event.allDay) "All day" else "${time(event.startMinutes)} – ${time(event.endMinutes)}")
                    if (event.location.isNotEmpty()) appendLine(event.location)
                    if (event.description.isNotEmpty()) appendLine(event.description)
                }
                try {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, text), "Share event"))
                } catch (e: android.content.ActivityNotFoundException) {
                    Toast.makeText(this, "No app available to share", Toast.LENGTH_LONG).show()
                }
            })
    }

    private fun setupTags(current: String) {
        val saved = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(CUSTOM_TAGS, emptySet())?.sorted() ?: emptyList()
        val normalized = when {
            current.equals("Home", ignoreCase = true) -> "🏠"
            current.equals("Work", ignoreCase = true) -> "💼"
            else -> current
        }
        val known = EmojiTags.presets.map { it.second }.toSet()
        val custom = (saved.filter(EmojiTags::isEmojiOnly) + listOf(normalized).filter(EmojiTags::isEmojiOnly))
            .distinct().filter { it !in known }.map { "$it Custom" to it }
        val legacy = if (normalized.isNotEmpty() && !EmojiTags.isEmojiOnly(normalized))
            listOf("🏷️ Existing tag" to normalized) else emptyList()
        tagChoices = EmojiTags.presets + custom + legacy + listOf("Add emoji..." to "")
        spinnerTag.adapter = ArrayAdapter(this, R.layout.spinner_item, tagChoices.map { it.first }).apply {
            setDropDownViewResource(R.layout.spinner_item)
        }
        spinnerTag.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>, view: View?, position: Int, id: Long) {
                etCustomTag.visibility = if (position == tagChoices.lastIndex) View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>) = Unit
        }
        val index = tagChoices.indexOfFirst { it.second == normalized }
        spinnerTag.setSelection(if (index >= 0) index else 0)
    }

    private fun selectedReminderMinutes(): List<Int> {
        val values = listOf(
            cbReminder1 to spinnerReminder1,
            cbReminder2 to spinnerReminder2,
            cbReminder3 to spinnerReminder3
        ).mapNotNull { (checkbox, spinner) ->
            if (checkbox.isChecked) REMINDER_OPTIONS[spinner.selectedItemPosition].second else null
        }.toMutableList()
        etCustomReminder.text.toString().toIntOrNull()?.let(values::add)
        return values.sorted()
    }

    private fun parseTimeInto(timeStr: String, isStart: Boolean) {
        try {
            val sdf = SimpleDateFormat("h:mm a", Locale.US)
            val date = sdf.parse(timeStr) ?: return
            val cal = Calendar.getInstance()
            cal.time = date
            if (isStart) {
                startHour = cal.get(Calendar.HOUR_OF_DAY)
                startMinute = cal.get(Calendar.MINUTE)
            } else {
                endHour = cal.get(Calendar.HOUR_OF_DAY)
                endMinute = cal.get(Calendar.MINUTE)
            }
        } catch (e: Exception) { }
    }

    private fun updateDateButton() {
        val sdf = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US)
        btnDate.text = sdf.format(selectedDate.time)
        btnEndDate.text = selectedEndDate.format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.US))
    }

    private fun dateValue(): LocalDate = LocalDate.of(selectedDate.get(Calendar.YEAR),
        selectedDate.get(Calendar.MONTH) + 1, selectedDate.get(Calendar.DAY_OF_MONTH))

    private fun showTiming(event: LocalEvent, day: LocalDate = event.date) {
        selectedDate.set(day.year, day.monthValue - 1, day.dayOfMonth)
        selectedEndDate = event.endAt(day).toLocalDate().let { if (event.allDay) it.minusDays(1) else it }
        startHour = event.startMinutes / 60
        startMinute = event.startMinutes % 60
        endHour = event.endMinutes / 60
        endMinute = event.endMinutes % 60
        etStartSecond.setText(event.startSecond.toString())
        etEndSecond.setText(event.endSecond.toString())
        if (event.startSecond != 0 || event.endSecond != 0) secondsExpanded = true
        isAllDay = event.allDay
        switchAllDay.isChecked = isAllDay
        updateDateButton()
        updateTimeButtons()
        updateTimeVisibility()
    }

    private fun updateTimeButtons() {
        val sdf = SimpleDateFormat("h:mm a", Locale.US)
        val startCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, startHour)
            set(Calendar.MINUTE, startMinute)
        }
        val endCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, endHour)
            set(Calendar.MINUTE, endMinute)
        }
        btnStartTime.text = sdf.format(startCal.time)
        btnEndTime.text = sdf.format(endCal.time)
    }

    private fun updateTimeVisibility() {
        val visibility = if (isAllDay) View.GONE else View.VISIBLE
        btnStartTime.visibility = visibility
        btnEndTime.visibility = visibility
        labelStartTime.visibility = visibility
        labelEndTime.visibility = visibility
        val secondsVisibility = if (!isAllDay && secondsExpanded) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btnSeconds).apply {
            this.visibility = visibility
            text = if (secondsExpanded) "Hide seconds" else "Seconds  ›"
        }
        findViewById<View>(R.id.startSecondsRow).visibility = secondsVisibility
        findViewById<View>(R.id.endSecondsRow).visibility = secondsVisibility
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("secondsExpanded", secondsExpanded)
        super.onSaveInstanceState(outState)
    }

    private fun loadCalendars() {
        localCalendarOptions = try {
            LocalCalendarStore.get(this).calendars().map { Triple(it.id, "${it.name} (device)", 0) }
        } catch (e: Exception) {
            Toast.makeText(this, "Could not load local calendars: ${e.message}", Toast.LENGTH_LONG).show()
            emptyList()
        }
        updateCalendars()
        spinnerCalendar.isEnabled = isNew
        scope.launch {
            try {
                val state = withContext(Dispatchers.IO) { ICloudAccount.get(this@EventEditActivity).state() }
                iCloudCalendarOptions = state?.selected?.takeIf { it.writable }
                    ?.let { listOf(Triple(state.calendarId, "${it.name} (iCloud)", 0)) }.orEmpty()
                updateCalendars()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@EventEditActivity, "Could not load iCloud calendar", Toast.LENGTH_LONG).show()
            }
        }
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        if (!GoogleSettings.enabled(this)) return
        val accessToken = GoogleCredentialStore.get(this, MainActivity.KEY_ACCESS_TOKEN) ?: return
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val url = URL("https://www.googleapis.com/calendar/v3/users/me/calendarList")
                    val conn = url.openConnection() as HttpURLConnection
                    conn.setRequestProperty("Authorization", "Bearer $accessToken")
                    val response = conn.inputStream.bufferedReader().readText()
                    val json = JSONObject(response)
                    val items = json.optJSONArray("items") ?: return@withContext emptyList()
                    val list = mutableListOf<Triple<String, String, Int>>()
                    for (i in 0 until items.length()) {
                        val item = items.getJSONObject(i)
                        val accessRole = item.optString("accessRole", "")
                        if (accessRole == "reader" || accessRole == "freeBusyReader") continue
                        val id = item.getString("id")
                        if (!GoogleSettings.calendarEnabled(this@EventEditActivity, id)) continue
                        val name = item.optString("summary", "Unknown")
                        list.add(Triple(id, name, 0))
                    }
                    list
                }
                googleCalendarOptions = result
                updateCalendars()
            } catch (e: Exception) {
                Toast.makeText(this@EventEditActivity,
                    "Failed to load calendars: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateCalendars() {
        setCalendars(localCalendarOptions + iCloudCalendarOptions + googleCalendarOptions)
    }

    private fun loadICloudOriginal() {
        btnSave.isEnabled = false
        btnDelete.isEnabled = false
        setReminderInputsEnabled(false)
        scope.launch {
            try {
                val edit = withContext(Dispatchers.IO) {
                    ICloudAccount.get(this@EventEditActivity).editable(eventId)
                }
                check(edit.original.event.calendarId == calendarId) { "Calendar selection changed" }
                iCloudOriginal = edit
                val original = edit.original.event
                showTiming(original)
                etTitle.setText(original.title)
                etLocation.setText(original.location)
                etDescription.setText(original.description)
                setupTags(original.tag)
                showLocalReminders(original.reminders)
                setReminderInputsEnabled(false)
                spinnerTag.isEnabled = false
                etCustomTag.isEnabled = false
                isRecurring = original.recurrence.isNotEmpty()
                if (isRecurring) {
                    recurringBanner.visibility = View.VISIBLE
                    applyToAllRow.visibility = View.GONE
                    findViewById<TextView>(R.id.recurringScopeInfo).text =
                        "Changes apply to the entire series. Time and recurrence cannot be changed here."
                    btnDate.isEnabled = false
                    btnEndDate.isEnabled = false
                    btnStartTime.isEnabled = false
                    btnEndTime.isEnabled = false
                    etStartSecond.isEnabled = false
                    etEndSecond.isEnabled = false
                    switchAllDay.isEnabled = false
                }
                btnSave.isEnabled = true
                btnDelete.isEnabled = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@EventEditActivity,
                    "This iCloud event cannot be edited safely; reopen it after syncing", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun setCalendars(available: List<Triple<String, String, Int>>) {
        val selected = if (isNew) calendars.getOrNull(spinnerCalendar.selectedItemPosition)?.first else calendarId
        calendars = available
        spinnerCalendar.adapter = ArrayAdapter(this, R.layout.spinner_item, available.map { it.second }).apply {
            setDropDownViewResource(R.layout.spinner_item)
        }
        val index = available.indexOfFirst { it.first == selected }
        if (index >= 0) spinnerCalendar.setSelection(index)
    }

    private fun showLocalReminders(minutes: List<Int>) {
        val slots = listOf(cbReminder1 to spinnerReminder1, cbReminder2 to spinnerReminder2, cbReminder3 to spinnerReminder3)
        slots.forEach { it.first.isChecked = false }
        var slot = 0
        for (value in minutes) {
            val option = REMINDER_OPTIONS.indexOfFirst { it.second == value }
            if (option >= 0 && slot < slots.size) {
                slots[slot].first.isChecked = true
                slots[slot++].second.setSelection(option)
            } else if (etCustomReminder.text.isEmpty()) {
                etCustomReminder.setText(value.toString())
            } else {
                throw IllegalStateException("Too many reminders to edit")
            }
        }
        initialReminderMinutes = selectedReminderMinutes()
        remindersLoaded = true
    }

    private fun buildReminders(): JSONArray {
        val overrides = JSONArray()
        selectedReminderMinutes().distinct().forEach { minutes ->
            overrides.put(JSONObject().put("method", "popup").put("minutes", minutes))
        }
        preservedReminders.forEach(overrides::put)
        return overrides
    }

    private fun saveEvent() {
        val titleText = etTitle.text.toString().trim()
        if (titleText.isEmpty()) {
            Toast.makeText(this, "Please enter a title", Toast.LENGTH_SHORT).show()
            etTitle.requestFocus()
            return
        }
        val customMinutes = etCustomReminder.text.toString()
        if (customMinutes.isNotEmpty() && (customMinutes.toIntOrNull() == null ||
                customMinutes.toInt() !in 0..40320)) {
            etCustomReminder.error = "Enter 0–40320 minutes"
            etCustomReminder.requestFocus()
            return
        }
        val selectedTag = when (spinnerTag.selectedItemPosition) {
            0 -> ""
            tagChoices.lastIndex -> etCustomTag.text.toString().trim()
            else -> tagChoices[spinnerTag.selectedItemPosition].second
        }
        if (spinnerTag.selectedItemPosition == tagChoices.lastIndex &&
            !EmojiTags.isEmojiOnly(selectedTag)) {
            etCustomTag.error = "Enter emoji only"
            etCustomTag.requestFocus()
            return
        }
        val selectedMinutes = selectedReminderMinutes()
        val updateReminders = isNew || (remindersLoaded && selectedMinutes != initialReminderMinutes)
        val reminderOverrides = if (updateReminders) buildReminders() else null
        if (reminderOverrides != null && reminderOverrides.length() > 5) {
            Toast.makeText(this, "Google Calendar allows at most 5 reminders", Toast.LENGTH_LONG).show()
            return
        }

        if (calendars.isEmpty() || spinnerCalendar.selectedItemPosition !in calendars.indices) {
            Toast.makeText(this, "No calendar selected", Toast.LENGTH_SHORT).show()
            return
        }

        val selectedCalendar = calendars[spinnerCalendar.selectedItemPosition]
        if (!isNew && selectedCalendar.first != calendarId) {
            Toast.makeText(this, "Original calendar is not available", Toast.LENGTH_LONG).show()
            return
        }
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val timing = timingEvent(selectedCalendar.first, titleText, selectedTag) ?: return
        val applyToAll = !isNew && isRecurring && cbApplyToAll.isChecked
        if (selectedCalendar.first.startsWith(LocalCalendarStore.PREFIX)) {
            saveLocalEvent(selectedCalendar.first, titleText, selectedTag, applyToAll)
            return
        }
        if (selectedCalendar.first.startsWith(ICloudAccount.PREFIX)) {
            saveICloudEvent(selectedCalendar.first, titleText, selectedTag)
            return
        }
        val accessToken = GoogleCredentialStore.get(this, MainActivity.KEY_ACCESS_TOKEN)
        if (accessToken == null) {
            Toast.makeText(this, "Google Calendar is not connected", Toast.LENGTH_LONG).show()
            return
        }

        btnSave.isEnabled = false
        btnSave.text = "Saving..."

        scope.launch {
            try {
                withContext(Dispatchers.IO) {
					
                    val eventJson = JSONObject()
                    eventJson.put("summary", titleText)
                    val locationText = etLocation.text.toString().trim()
                    eventJson.put("location", locationText)
                    val descriptionText = etDescription.text.toString().trim()
                    eventJson.put("description", descriptionText)
                    if (selectedTag.isNotEmpty() || !isNew) {
                        eventJson.put("extendedProperties", JSONObject().put("private",
                            JSONObject().put("flip2calendar_tag", if (selectedTag.isEmpty()) JSONObject.NULL else selectedTag)))
                    }

                    if (reminderOverrides != null) {
                        eventJson.put("reminders", JSONObject()
                            .put("useDefault", false)
                            .put("overrides", reminderOverrides))
                    }

                    // Recurrence
                    val recurrenceIdx = spinnerRecurrence.selectedItemPosition
                    val rrule = RECURRENCE_OPTIONS[recurrenceIdx].second
                    if (rrule.isNotEmpty() && isNew) {
                        eventJson.put("recurrence", JSONArray().put(rrule))
                    }

                    val dates = GoogleExport.local(timing, null)
                    eventJson.put("start", dates.getJSONObject("start"))
                    eventJson.put("end", dates.getJSONObject("end"))

                    val calId = selectedCalendar.first
                    val encodedCalId = java.net.URLEncoder.encode(calId, "UTF-8")

                    val masterEventId = if (applyToAll) {
                        // Find underscore followed by date pattern like _20260701T190000Z
                        // This uses a regular expression to find _ followed by exactly 8 digits,
                        // T, 6 digits, and Z at the end of the string — which is the Google
                        // Calendar date suffix format. That way the leading underscore in the
                        // event ID is ignored.
                        val datePattern = Regex("_\\d{8}T\\d{6}Z$")
                        val match = datePattern.find(eventId)
                        if (match != null) eventId.substring(0, match.range.first) else eventId
                    } else eventId

                    val urlStr = when {
                        isNew -> "https://www.googleapis.com/calendar/v3/calendars/$encodedCalId/events"
                        else -> "https://www.googleapis.com/calendar/v3/calendars/$encodedCalId/events/$masterEventId"
                    }

                    GoogleCalendarRepository(this@EventEditActivity).request(urlStr, eventJson,
                        if (isNew) "POST" else "PATCH")
                }
                if (EmojiTags.isEmojiOnly(selectedTag) && EmojiTags.presets.none { it.second == selectedTag }) {
                    val saved = prefs.getStringSet(CUSTOM_TAGS, emptySet())?.toSet() ?: emptySet()
                    prefs.edit().putStringSet(CUSTOM_TAGS, saved + selectedTag).apply()
                }
                Toast.makeText(this@EventEditActivity,
                    if (isNew) "Event created!" else "Event updated!",
                    Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                // Always reschedule after any save
                startForegroundService(Intent(this@EventEditActivity, ReminderSchedulerService::class.java))
                finish()
            } catch (e: Exception) {
                btnSave.isEnabled = true
                btnSave.text = "Save"
                Toast.makeText(this@EventEditActivity,
                    "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun saveICloudEvent(calendar: String, title: String, tag: String) {
        val date = LocalDate.of(selectedDate.get(Calendar.YEAR), selectedDate.get(Calendar.MONTH) + 1,
            selectedDate.get(Calendar.DAY_OF_MONTH))
        val original = iCloudOriginal
        if (!isNew && original == null) {
            Toast.makeText(this, "The iCloud event has not loaded", Toast.LENGTH_LONG).show()
            return
        }
        val old = original?.original?.event
        val timing = timingEvent(calendar, title, tag) ?: return
        val event = timing.copy(
            id = old?.id ?: UUID.randomUUID().toString(),
            calendarId = calendar,
            title = title,
            date = if (old != null && isRecurring) old.date else date,
            startMinutes = if (isAllDay) 0 else startHour * 60 + startMinute,
            endMinutes = if (isAllDay) 0 else endHour * 60 + endMinute,
            allDay = isAllDay,
            location = etLocation.text.toString().trim(),
            description = etDescription.text.toString().trim(),
            tag = old?.tag ?: tag,
            recurrence = old?.recurrence ?: RECURRENCE_OPTIONS[spinnerRecurrence.selectedItemPosition].second
                .removePrefix("RRULE:FREQ="),
            reminders = old?.reminders ?: selectedReminderMinutes().distinct(),
            excludedDates = old?.excludedDates ?: emptySet(),
            endDate = if (old != null && isRecurring) old.endDate else selectedEndDate
        )
        btnSave.isEnabled = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val account = ICloudAccount.get(this@EventEditActivity)
                    if (original == null) account.createEvent(event) else account.saveEdit(original, event)
                }
                Toast.makeText(this@EventEditActivity, "iCloud change queued for sync", Toast.LENGTH_LONG).show()
                setResult(RESULT_OK)
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                btnSave.isEnabled = true
                Toast.makeText(this@EventEditActivity,
                    if (e is IllegalArgumentException) e.message
                    else "Could not queue iCloud change. Check the calendar, time, and supported edit options.",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun saveLocalEvent(calendar: String, title: String, tag: String, applyToAll: Boolean) {
        val start = startHour * 60 + startMinute
        val end = endHour * 60 + endMinute
        val date = LocalDate.of(selectedDate.get(Calendar.YEAR), selectedDate.get(Calendar.MONTH) + 1,
            selectedDate.get(Calendar.DAY_OF_MONTH))
        val original = localOriginal
        val selectedOccurrence = occurrenceDate
        val seriesDate = if (original != null && isRecurring && applyToAll && selectedOccurrence != null) {
            original.date.plusDays(ChronoUnit.DAYS.between(selectedOccurrence, date))
        } else date
        val timing = timingEvent(calendar, title, tag) ?: return
        val event = timing.copy(
            id = original?.id ?: UUID.randomUUID().toString(),
            calendarId = calendar, title = title, date = seriesDate,
            startMinutes = if (isAllDay) 0 else start, endMinutes = if (isAllDay) 0 else end,
            allDay = isAllDay, location = etLocation.text.toString().trim(),
            description = etDescription.text.toString().trim(), tag = tag,
            recurrence = original?.recurrence ?: RECURRENCE_OPTIONS[spinnerRecurrence.selectedItemPosition].second
                .removePrefix("RRULE:FREQ="),
            reminders = selectedReminderMinutes().distinct(),
            endDate = selectedEndDate.plusDays(ChronoUnit.DAYS.between(date, seriesDate))
        )
        try {
            val singleOccurrence = if (original != null && isRecurring && !applyToAll) selectedOccurrence else null
            val shift = if (original != null && isRecurring && applyToAll && selectedOccurrence != null)
                ChronoUnit.DAYS.between(selectedOccurrence, date) else 0
            LocalCalendarStore.get(this).save(event, singleOccurrence, shift)
            if (EmojiTags.isEmojiOnly(tag) && EmojiTags.presets.none { it.second == tag }) {
                val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
                val saved = prefs.getStringSet(CUSTOM_TAGS, emptySet())?.toSet() ?: emptySet()
                prefs.edit().putStringSet(CUSTOM_TAGS, saved + tag).apply()
            }
            LocalReminders.enqueue(this)
            Toast.makeText(this, if (isNew) "Event created!" else "Event updated!", Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
        } catch (e: Exception) {
            Toast.makeText(this, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun timingEvent(calendar: String, title: String, tag: String): LocalEvent? {
        fun second(field: EditText): Int? {
            val value = field.text.toString().toIntOrNull()
            if (value == null || value !in 0..59) {
                field.error = "Enter seconds from 0 to 59"
                field.requestFocus()
                return null
            }
            return value
        }
        val startSecond = if (isAllDay) 0 else second(etStartSecond) ?: return null
        val endSecond = if (isAllDay) 0 else second(etEndSecond) ?: return null
        val event = LocalEvent(UUID.randomUUID().toString(), calendar, title, dateValue(),
            if (isAllDay) 0 else startHour * 60 + startMinute, if (isAllDay) 0 else endHour * 60 + endMinute,
            isAllDay, etLocation.text.toString().trim(), etDescription.text.toString().trim(), tag, "",
            emptyList(), endDate = selectedEndDate, startSecond = startSecond, endSecond = endSecond)
        return try {
            event.validateTiming()
            if (!isAllDay) {
                val zone = java.time.ZoneId.systemDefault()
                require(listOf(event.startAt(), event.endAt()).all { zone.rules.getValidOffsets(it).size == 1 }) {
                    "The selected time is ambiguous or does not exist in this time zone"
                }
            }
            event
        } catch (e: IllegalArgumentException) {
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
            null
        }
    }

    private fun confirmDelete() {
        if (calendarId.startsWith(ICloudAccount.PREFIX)) {
            android.app.AlertDialog.Builder(this).setTitle("Delete iCloud event?")
                .setMessage(if (isRecurring) "Delete the entire series? This will sync to iCloud."
                    else "Delete this event? This will sync to iCloud.")
                .setPositiveButton("Delete") { _, _ -> deleteICloudEvent() }
                .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
            return
        }
        val msg = if (isRecurring)
            "Delete this occurrence only, or all occurrences?"
        else
            "Are you sure you want to delete this event?"

        val builder = android.app.AlertDialog.Builder(this)
            .setTitle("Delete Event")
            .setMessage(msg)

        if (isRecurring) {
            builder.setPositiveButton("This Only") { d, _ ->
                d.dismiss()
                deleteEvent(allOccurrences = false)
            }
            builder.setNeutralButton("All") { d, _ ->
                d.dismiss()
                deleteEvent(allOccurrences = true)
            }
            builder.setNegativeButton("Cancel") { d, _ -> d.dismiss() }
        } else {
            builder.setPositiveButton("Delete") { d, _ ->
                d.dismiss()
                deleteEvent(allOccurrences = false)
            }
            builder.setNegativeButton("Cancel") { d, _ -> d.dismiss() }
        }
        builder.create().showWithDpadFocusHighlight()
    }

    private fun deleteICloudEvent() {
        val original = iCloudOriginal ?: return
        btnDelete.isEnabled = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { ICloudAccount.get(this@EventEditActivity).deleteEvent(original) }
                Toast.makeText(this@EventEditActivity, "iCloud deletion queued for sync", Toast.LENGTH_LONG).show()
                setResult(RESULT_OK)
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                btnDelete.isEnabled = true
                Toast.makeText(this@EventEditActivity, "Could not queue iCloud deletion; reopen and sync",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun deleteEvent(allOccurrences: Boolean) {
        if (calendarId.startsWith(LocalCalendarStore.PREFIX)) {
            try {
                LocalCalendarStore.get(this).delete(eventId, if (isRecurring && !allOccurrences) occurrenceDate else null)
                LocalReminders.enqueue(this)
                Toast.makeText(this, "Event deleted", Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                finish()
            } catch (e: Exception) {
                Toast.makeText(this, "Delete failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
            return
        }
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val accessToken = GoogleCredentialStore.get(this, MainActivity.KEY_ACCESS_TOKEN) ?: return
        val calId = if (calendarId.isNotEmpty()) calendarId
        else if (calendars.isNotEmpty()) calendars[spinnerCalendar.selectedItemPosition].first
        else return

        btnDelete.isEnabled = false
        btnDelete.text = "Deleting..."

        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val encodedCalId = java.net.URLEncoder.encode(calId, "UTF-8")
                    val urlStr = if (allOccurrences) {
                        // Delete the master recurring event
                        val baseEventId = eventId.substringBefore("_")
                        "https://www.googleapis.com/calendar/v3/calendars/$encodedCalId/events/$baseEventId"
                    } else {
                        "https://www.googleapis.com/calendar/v3/calendars/$encodedCalId/events/$eventId"
                    }
                    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        requestMethod = "DELETE"
                        setRequestProperty("Authorization", "Bearer $accessToken")
                    }
                    val responseCode = conn.responseCode
                    if (responseCode !in 200..299 && responseCode != 204) {
                        val error = conn.errorStream?.bufferedReader()?.readText() ?: "Unknown error"
                        throw Exception("HTTP $responseCode: $error")
                    }
                }
                Toast.makeText(this@EventEditActivity,
                    "Event deleted", Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                startForegroundService(Intent(this@EventEditActivity, ReminderSchedulerService::class.java))
                finish()
            } catch (e: Exception) {
                btnDelete.isEnabled = true
                btnDelete.text = "Delete"
                Toast.makeText(this@EventEditActivity,
                    "Delete failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun loadEventReminders(eventId: String, calendarId: String) {
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val accessToken = GoogleCredentialStore.get(this, MainActivity.KEY_ACCESS_TOKEN) ?: return
        scope.launch {
            try {
                val reminders = withContext(Dispatchers.IO) {
                    val encodedCalId = java.net.URLEncoder.encode(calendarId, "UTF-8")
                    val url = URL("https://www.googleapis.com/calendar/v3/calendars/$encodedCalId/events/$eventId")
                    val conn = url.openConnection() as HttpURLConnection
                    conn.setRequestProperty("Authorization", "Bearer $accessToken")
                    val response = conn.inputStream.bufferedReader().readText()
                    val json = JSONObject(response)
                    json.optJSONObject("reminders")?.optJSONArray("overrides") ?: JSONArray()
                }

                // Uncheck all first
                cbReminder1.isChecked = false
                cbReminder2.isChecked = false
                cbReminder3.isChecked = false

                // Match reminders to spinners
                val checkboxes = listOf(
                    Pair(cbReminder1, spinnerReminder1),
                    Pair(cbReminder2, spinnerReminder2),
                    Pair(cbReminder3, spinnerReminder3)
                )
                var presetSlot = 0
                for (index in 0 until reminders.length()) {
                    val reminder = reminders.getJSONObject(index)
                    val minutes = reminder.getInt("minutes")
                    val optionIdx = REMINDER_OPTIONS.indexOfFirst { it.second == minutes }
                    if (reminder.optString("method") == "popup" && optionIdx >= 0 && presetSlot < checkboxes.size) {
                        val (cb, spinner) = checkboxes[presetSlot++]
                        cb.isChecked = true
                        spinner.setSelection(optionIdx)
                    } else if (reminder.optString("method") == "popup" && etCustomReminder.text.isEmpty()) {
                        etCustomReminder.setText(minutes.toString())
                    } else {
                        preservedReminders.add(reminder)
                    }
                }
                initialReminderMinutes = selectedReminderMinutes()
                remindersLoaded = true
                setReminderInputsEnabled(true)
            } catch (e: Exception) {
                Toast.makeText(this@EventEditActivity, "Could not load reminders; existing reminders will be kept", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setReminderInputsEnabled(enabled: Boolean) {
        listOf(cbReminder1, cbReminder2, cbReminder3, spinnerReminder1, spinnerReminder2,
            spinnerReminder3, etCustomReminder).forEach { it.isEnabled = enabled }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (::softKeys.isInitialized && softKeys.dispatch(event)) true else super.dispatchKeyEvent(event)
}