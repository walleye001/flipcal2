package com.walleye001.flipcal2

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.time.LocalDate
import java.time.ZoneId
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w240dp-h320dp")
class ICloudUiTest : GoogleCredentialTestSupport() {
    @Test
    fun googleAndICloudEventsCanBeCopiedInBothDirections() {
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val controller = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val activity = controller.get()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(MainActivity.KEY_ACCESS_TOKEN, "test").commit()
        var copiedToGoogle: org.json.JSONObject? = null
        val google = GoogleCalendarRepository(context) { request ->
            when {
                request.url.encodedPath.endsWith("/calendarList") -> GoogleHttpResponse(200,
                    """{"items":[{"id":"g","summary":"Google","accessRole":"owner"}]}""")
                request.url.encodedPath.endsWith("/source-event") -> GoogleHttpResponse(200, """
                    {"id":"source-event","etag":"\"v1\"","summary":"Google source",
                    "start":{"date":"2030-01-01"},"end":{"date":"2030-01-04"},
                    "reminders":{"useDefault":false,"overrides":[{"method":"popup","minutes":15}]}}
                """.trimIndent())
                request.method == "POST" -> {
                    val buffer = okio.Buffer()
                    request.body!!.writeTo(buffer)
                    copiedToGoogle = org.json.JSONObject(buffer.readUtf8())
                    GoogleHttpResponse(200, """{"id":"copied"}""")
                }
                else -> GoogleHttpResponse(200, """{"items":[]}""")
            }
        }
        google.calendars()
        var dialog: AlertDialog? = null
        fun await(title: String): AlertDialog {
            waitFor {
                dialog = ShadowDialog.getLatestDialog() as? AlertDialog
                dialog?.isShowing == true &&
                    dialog?.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.text == title
            }
            return dialog!!
        }
        val source = CalendarEvent("Google source", "", "", true, "Google", null, false, "2030-01-01",
            eventId = "source-event", calendarId = "g", source = CalendarSource.GOOGLE)
        EventTransferFlow(activity, google, account).share(source, {}, {})
        await("Share event").listView.performItemClick(null, 3, 3)
        await("Copy to Family?").getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        await("Delete original?").getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        val state = account.state()!!
        assertEquals(0, state.pending)
        val editable = account.editable(state.events.single().id).original.event
        assertEquals(LocalDate.of(2030, 1, 3), editable.endDate)
        assertEquals(listOf(15), editable.reminders)

        val cloudEvent = account.display(state, LocalDate.of(2030, 1, 1), LocalDate.of(2030, 1, 1)).events.single()
        EventTransferFlow(activity, google, account).share(cloudEvent, {}, {})
        await("Share event").listView.performItemClick(null, 3, 3)
        await("Copy to Google?").getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        await("Delete original?").getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        waitFor { account.state()!!.events.isEmpty() }
        assertEquals("Google source", copiedToGoogle!!.getString("summary"))
        assertEquals("2030-01-04", copiedToGoogle!!.getJSONObject("end").getString("date"))
        assertEquals(null, server.saved)
        controller.pause().stop().destroy()
    }

    @Test
    fun deviceToICloudCopyMustBeRemotelyConfirmedBeforeDeletionIsOffered() {
        deviceToICloud(offline = false)
    }

    @Test
    fun queuedOfflineICloudCopyKeepsTheDeviceOriginal() {
        deviceToICloud(offline = true)
    }

    @Test
    fun deviceSeriesExclusionsLimitICloudTransferAndDeletionToTheSelectedOccurrence() {
        deviceToICloud(offline = false, excludedSeries = true)
    }

    private fun deviceToICloud(offline: Boolean, excludedSeries: Boolean = false) {
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val saved = LocalEvent("device", LocalCalendarStore.DEFAULT_ID, "Transfer", LocalDate.of(2030, 1, 1),
            23 * 60, 60, false, "", "", "", if (excludedSeries) "WEEKLY" else "", listOf(10),
            excludedDates = if (excludedSeries) setOf(LocalDate.of(2030, 1, 8)) else emptySet(),
            endDate = LocalDate.of(2030, 1, 3), startSecond = 17, endSecond = 42)
        val store = LocalCalendarStore.get(context)
        store.importEvents(listOf(saved))
        server.offline = offline
        val controller = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val activity = controller.get()
        val source = CalendarEvent(saved.title, "", "", false, "Device", null, false, saved.date.toString(),
            eventId = saved.id, calendarId = saved.calendarId, isRecurring = excludedSeries, source = CalendarSource.LOCAL)
        EventTransferFlow(activity, cloud = account).share(source, {}, {})
        var dialog: AlertDialog? = null
        fun await(title: String): AlertDialog {
            waitFor {
                dialog = ShadowDialog.getLatestDialog() as? AlertDialog
                dialog?.isShowing == true &&
                    dialog?.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.text == title
            }
            return dialog!!
        }
        await("Share event").listView.performItemClick(null, 2, 2)
        await("Copy to Family?").getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        val result = await(if (offline) "Copy incomplete" else "Delete original?")
        assertEquals(saved, store.events().single())
        if (offline) {
            assertEquals(1, account.state()!!.pending)
            assertEquals(null, server.saved)
            assertTrue(result.findViewById<TextView>(android.R.id.message)!!.text.contains("original was kept"))
        } else {
            assertEquals(0, account.state()!!.pending)
            val copied = account.editable(account.state()!!.events.single().id).original.event
            assertEquals(saved.endDate, copied.endDate)
            assertEquals(17, copied.startSecond)
            assertEquals(42, copied.endSecond)
            assertEquals("", copied.recurrence)
            result.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            if (excludedSeries) {
                waitFor { saved.date in store.events().single().excludedDates }
                assertEquals(saved.copy(excludedDates = saved.excludedDates + saved.date), store.events().single())
            } else waitFor { store.events().isEmpty() }
            assertTrue(server.saved != null)
        }
        controller.pause().stop().destroy()
    }

    @Test
    fun iCloudSeriesCanBeCopiedToDeviceAndKeptIntact() {
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val saved = LocalEvent("cloud", account.state()!!.calendarId, "Series", LocalDate.of(2030, 1, 1),
            600, 660, false, "", "", "Work", "WEEKLY", listOf(15))
        account.createEvent(saved)
        account.sync()
        val before = account.state()!!
        val event = account.display(before, saved.date, saved.date).events.single()
        val controller = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val activity = controller.get()
        EventTransferFlow(activity, cloud = account).share(event, {}, {})
        var dialog: AlertDialog? = null
        fun await(title: String): AlertDialog {
            waitFor {
                dialog = ShadowDialog.getLatestDialog() as? AlertDialog
                dialog?.isShowing == true &&
                    dialog?.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.text == title
            }
            return dialog!!
        }
        await("Share event").listView.performItemClick(null, 2, 2)
        await("Copy recurring event").listView.performItemClick(null, 1, 1)
        await("Copy to Device?").getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        await("Delete original?").getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        val copied = LocalCalendarStore.get(context).events().single()
        assertEquals("WEEKLY", copied.recurrence)
        assertEquals("Work", copied.tag)
        assertEquals(listOf(15), copied.reminders)
        assertEquals(before.events.single(), account.state()!!.events.single())
        controller.pause().stop().destroy()
    }

    private class TestCipher : CredentialCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        override fun encrypt(plaintext: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key)
            iv + doFinal(plaintext)
        }
        override fun decrypt(ciphertext: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, ciphertext.copyOfRange(0, 12)))
            doFinal(ciphertext, 12, ciphertext.size - 12)
        }
        override fun deleteKey() = Unit
    }

    private class Server : DavTransport {
        @Volatile var offline = false
        @Volatile var writable = true
        @Volatile var reportCount = 0
        var reportStarted: CountDownLatch? = null
        var allowReport: CountDownLatch? = null
        var reportResponse: DavResponse? = null
        var saved: String? = null
        var path = ""
        var version = 0
        private val etag get() = "\"v$version\""
        private fun xml(href: String, props: String) = """
            <d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
            <d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>
        """.trimIndent()

        override fun execute(request: DavRequest): DavResponse {
            if (offline) throw DavNotSentException()
            return when (request.method) {
            "PROPFIND" -> when (request.url.encodedPath) {
                "/.well-known/caldav" -> DavResponse(207, xml("/", "<d:current-user-principal><d:href>/principal/</d:href></d:current-user-principal>"))
                "/principal/" -> DavResponse(207, xml("/principal/", "<c:calendar-home-set><d:href>/home/</d:href></c:calendar-home-set>"))
                else -> DavResponse(207, xml("/home/family/", "<d:displayname>Family</d:displayname>" +
                    "<d:resourcetype><c:calendar/></d:resourcetype>" +
                    "<d:current-user-privilege-set><d:privilege>${if (writable) "<d:write/>" else "<d:read/>"}</d:privilege></d:current-user-privilege-set>"))
            }
            "REPORT" -> {
                reportCount++
                reportStarted?.countDown()
                check(allowReport?.await(10, TimeUnit.SECONDS) != false)
                reportResponse ?: if (saved == null) DavResponse(207, "<d:multistatus xmlns:d=\"DAV:\"/>")
                else DavResponse(207, xml(path, "<d:getetag>&quot;v$version&quot;</d:getetag>" +
                    "<c:calendar-data>${saved!!.replace("&", "&amp;").replace("<", "&lt;")}</c:calendar-data>"))
            }
            "PUT" -> {
                if ((request.headers["If-None-Match"] == "*" && saved != null) ||
                    (request.headers["If-Match"] != null && request.headers["If-Match"] != etag)) {
                    DavResponse(412, "")
                } else {
                    saved = request.body
                    path = request.url.encodedPath
                    version++
                    DavResponse(201, "", etag)
                }
            }
            "GET" -> if (saved == null) DavResponse(404, "") else DavResponse(200, saved!!, etag)
            "DELETE" -> if (request.headers["If-Match"] != etag) DavResponse(412, "") else {
                saved = null
                DavResponse(204, "")
            }
            else -> throw AssertionError("Unexpected request")
            }
        }
    }

    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var credentials: ICloudCredentialStore
    private lateinit var account: ICloudAccount
    private lateinit var server: Server
    private lateinit var instances: MutableMap<Context, ICloudAccount>
    private var previous: ICloudAccount? = null

    @Before fun setup() {
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        credentials = ICloudCredentialStore(context, TestCipher())
        credentials.remove()
        server = Server()
        account = ICloudAccount(context, credentials) { server }
        val field = ICloudAccount::class.java.getDeclaredField("instances").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        instances = field.get(null) as MutableMap<Context, ICloudAccount>
        previous = instances.put(context.applicationContext, account)
    }

    @After fun cleanup() {
        account.disconnect(discardPending = true)
        val app = context.applicationContext
        if (previous == null) instances.remove(app) else instances[app] = previous!!
    }

    @Test
    fun readOnlyPendingICloudChangesMakeAggregateRefreshIncomplete() {
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val day = LocalDate.of(2030, 1, 1)
        account.createEvent(LocalEvent("queued", account.state()!!.calendarId, "Queued", day,
            0, 0, true, "", "", "", "", emptyList()))
        server.writable = false
        val result = refreshCalendarSources(context, day, day)
        assertTrue(result.summary.startsWith("Refresh incomplete"))
        assertTrue(result.summary.contains("iCloud is read only"))
        assertEquals(1, account.state()!!.pending)
        assertEquals("Queued", result.cloud!!.events.single().title)
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("Timed out waiting for iCloud UI")
    }

    private fun descendants(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()

    @Test
    fun createsMultiDayICloudEventsWithSecondsUsingTheSharedEditor() {
        val selected = account.connect("synthetic@example.invalid", "synthetic-password").single()
        account.selectCalendar(selected.url.toString())
        server.offline = true
        val intent = Intent(context, EventEditActivity::class.java)
            .putExtra(EventEditActivity.EXTRA_IS_NEW, true).putExtra(EventEditActivity.EXTRA_DATE, "2030-01-01")
        val controller = Robolectric.buildActivity(EventEditActivity::class.java, intent).setup()
        val activity = controller.get()
        val calendars = activity.findViewById<Spinner>(R.id.spinnerCalendar)
        waitFor { (0 until calendars.count).any { calendars.getItemAtPosition(it).toString().contains("(iCloud)") } }
        calendars.setSelection((0 until calendars.count).first { calendars.getItemAtPosition(it).toString().contains("(iCloud)") })
        activity.findViewById<EditText>(R.id.etTitle).setText("Synthetic overnight")
        activity.findViewById<Button>(R.id.btnEndDate).performClick()
        val datePicker = ShadowDialog.getLatestDialog() as android.app.DatePickerDialog
        org.robolectric.Shadows.shadowOf(datePicker).onDateSetListenerCallback.onDateSet(datePicker.datePicker, 2030, 0, 3)
        datePicker.dismiss()
        for ((id, hour) in listOf(R.id.btnStartTime to 23, R.id.btnEndTime to 1)) {
            activity.findViewById<Button>(id).performClick()
            val dialog = ShadowDialog.getLatestDialog() as android.app.TimePickerDialog
            val picker = descendants(dialog.window!!.decorView).filterIsInstance<android.widget.TimePicker>().single()
            picker.hour = hour
            picker.minute = 5
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        }
        activity.findViewById<EditText>(R.id.etStartSecond).setText("17")
        activity.findViewById<EditText>(R.id.etEndSecond).setText("42")
        activity.findViewById<Button>(R.id.btnSave).performClick()
        waitFor { activity.isFinishing && account.state()?.pending == 1 }
        val record = account.state()!!.events.single()
        val event = account.editable(record.id).original.event
        assertEquals(LocalDate.of(2030, 1, 1), event.date)
        assertEquals(LocalDate.of(2030, 1, 3), event.endDate)
        assertEquals(17, event.startSecond)
        assertEquals(42, event.endSecond)
        server.offline = false
        account.sync()
        assertEquals(0, account.state()!!.pending)
        assertEquals(event, account.editable(record.id).original.event)
        val displayed = account.display(account.state()!!, event.date, event.endDate)
        assertEquals(3, displayed.events.size)
        assertTrue(displayed.events.none { it.isReadOnly })
        assertEquals(1, planICloudReminders(displayed.events,
            event.date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), ZoneId.systemDefault()).size)
        val cached = account.cachedDisplay(event.date.plusDays(1), event.endDate)!!
        assertTrue(cached.events.all { it.occurrenceDateKey == event.date.toString() })
        controller.pause().stop().destroy()
    }

    @Test
    fun selectedCalendarAppearsUnderExpandableAccountAndAlertsAreOptIn() {
        context.getSharedPreferences("icloud_reminder_settings", Context.MODE_PRIVATE).edit().clear().commit()
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        try {
            val list = controller.get().findViewById<ListView>(R.id.lvFeeds)
            waitFor {
                val row = list.adapter.getView(3, null, list)
                descendants(row).filterIsInstance<TextView>().any { it.text == "iCloud · On" }
            }
            list.performItemClick(list.adapter.getView(3, null, list), 3, 3)
            assertEquals(5, list.adapter.count)
            assertTrue(descendants(list.adapter.getView(4, null, list)).filterIsInstance<TextView>()
                .any { it.text == "Family" })
            assertFalse(ICloudReminders.enabled(context))
            val before = ShadowDialog.getLatestDialog()
            list.performItemClick(list.adapter.getView(4, null, list), 4, 4)
            waitFor { ShadowDialog.getLatestDialog() !== before &&
                (ShadowDialog.getLatestDialog() as? AlertDialog)?.listView != null }
            val chooser = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(chooser.listView.getItemAtPosition(0).toString().contains("Family"))
            chooser.dismiss()
            val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
            try {
                ICloudManagerUi(controller.get(), scope, account) {}.open()
                waitFor { ShadowDialog.getLatestDialog() !== chooser &&
                    (ShadowDialog.getLatestDialog() as? AlertDialog)?.listView != null }
                val accountMenu = (ShadowDialog.getLatestDialog() as AlertDialog).listView
                assertEquals(listOf("Sync now", "Review sync issues", "Disconnect", "Check next 30 days"),
                    (0 until accountMenu.count).map { accountMenu.getItemAtPosition(it).toString() })
            } finally {
                scope.cancel()
            }
        } finally {
            ICloudReminders.setEnabled(context, false)
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun cachedICloudAlarmsCanBeRestoredOffline() {
        context.getSharedPreferences("icloud_reminder_settings", Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", true).commit()
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val date = LocalDate.now().plusDays(1)
        account.createEvent(LocalEvent("new", account.state()!!.calendarId, "Reminder", date,
            12 * 60, 13 * 60, false, "", "", "", "", listOf(10)))
        account.refreshDisplayCache()
        val manager = context.getSystemService(android.app.AlarmManager::class.java)
        val alarms = org.robolectric.Shadows.shadowOf(manager)
        assertTrue(alarms.scheduledAlarms.isNotEmpty())
        alarms.scheduledAlarms.toList().forEach { it.operation?.let(manager::cancel) }
        server.offline = true
        ICloudReminders.restore(context)
        assertTrue(alarms.scheduledAlarms.isNotEmpty())
        ICloudReminders.clear(context)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        context.getSharedPreferences("icloud_reminder_settings", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun missingOrChangedCachedResourceKeepsExistingAlarms() {
        context.getSharedPreferences("icloud_reminder_settings", Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", true).commit()
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val executorField = ICloudAccount::class.java.getDeclaredField("displayExecutor").apply { isAccessible = true }
        (executorField.get(null) as java.util.concurrent.ExecutorService).submit {}.get(10, TimeUnit.SECONDS)
        val store = ICloudStore.get(context, credentials.load()!!.accountId)
        val event = LocalEvent("new", account.state()!!.calendarId, "Reminder", LocalDate.now().plusDays(1),
            12 * 60, 13 * 60, false, "", "", "", "", listOf(10))
        val original = ICalendarCodec.create(event, "original")
        val id = store.queueCreate(selected, "original", original)
        account.refreshDisplayCache()
        val alarmPrefs = context.getSharedPreferences("icloud_reminder_alarms", Context.MODE_PRIVATE)
        val keys = alarmPrefs.getStringSet("scheduled", emptySet())!!.toSet()
        assertTrue(keys.isNotEmpty())
        store.queueUpdate(selected, id, ICalendarCodec.create(event.copy(title = "Changed"), "original"))
        ICloudReminders.reschedule(context)
        assertEquals(keys, alarmPrefs.getStringSet("scheduled", emptySet()))
        account.refreshDisplayCache()
        val refreshedKeys = alarmPrefs.getStringSet("scheduled", emptySet())!!.toSet()
        store.queueCreate(selected, "missing", ICalendarCodec.create(event.copy(title = "Missing"), "missing"))
        ICloudReminders.restore(context)
        assertEquals(refreshedKeys, alarmPrefs.getStringSet("scheduled", emptySet()))
        account.refreshDisplayCache()
        val coveredKeys = alarmPrefs.getStringSet("scheduled", emptySet())!!.toSet()
        store.queueCreate(selected, "invalid",
            "BEGIN:VCALENDAR\nVERSION:2.0\nBEGIN:VEVENT\nUID:invalid\nDTSTART:INVALID\nEND:VEVENT\nEND:VCALENDAR")
        account.refreshDisplayCache()
        assertEquals(coveredKeys, alarmPrefs.getStringSet("scheduled", emptySet()))
        ICloudReminders.clear(context)
        context.getSharedPreferences("icloud_reminder_settings", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun connectDialogKeepsBothFieldsReachableOnSmallScreen() {
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        try {
            ICloudManagerUi(controller.get(), scope, account) {}.open()
            waitFor { (ShadowDialog.getLatestDialog() as? AlertDialog)?.isShowing == true }
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val decor = dialog.window!!.decorView
            val views = descendants(decor)
            val email = views.filterIsInstance<EditText>().single { it.hint == "Apple Account email" }
            val password = views.filterIsInstance<EditText>().single { it.hint == "App-specific password" }
            val scroll = views.filterIsInstance<ScrollView>().single { password in descendants(it) }
            val density = decor.resources.displayMetrics.density
            val width = (240 * density).toInt()
            val height = (200 * density).toInt()
            decor.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            decor.layout(0, 0, width, height)
            assertTrue(scroll.height > 0)
            assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
                dialog.window!!.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST)
            assertTrue(controller.get().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            assertTrue(dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)

            email.requestFocus()
            dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
            dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN))
            ShadowLooper.idleMainLooper()
            assertTrue("D-pad should reach the password field; focus=${decor.findFocus()}, " +
                "scroll=${scroll.width}x${scroll.height}@${scroll.scrollY}, email=${email.top}-${email.bottom}, " +
                "password=${password.top}-${password.bottom}", password.isFocused)
            val bounds = Rect()
            password.getDrawingRect(bounds)
            scroll.offsetDescendantRectToMyCoords(password, bounds)
            assertTrue("Focused field should scroll into view", bounds.top >= scroll.scrollY &&
                bounds.bottom <= scroll.scrollY + scroll.height)
            assertTrue("The small viewport should actually scroll", scroll.scrollY > 0)
            dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
            dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP))
            assertTrue(email.isFocused)
            repeat(20) {
                dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
                dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP))
                ShadowLooper.idleMainLooper()
            }
            assertEquals("D-pad should scroll back to the setup instructions", 0, scroll.scrollY)
            email.requestFocus()
            dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
            dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN))
            assertTrue(password.isFocused)

            val connect = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
            dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN))
            ShadowLooper.idleMainLooper()
            assertTrue("D-pad should reach the dialog actions; focus=${decor.findFocus()}, " +
                "scroll=${scroll.scrollY}/${scroll.getChildAt(0).height}, buttons=${connect.top}-${connect.bottom}",
                connect.isFocused)
            dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
            dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP))
            assertTrue(password.isFocused)

            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            assertTrue(email.isFocused)
            email.setText("fake@example.invalid")
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            assertTrue(password.isFocused)
            password.setText("fake-password")
            dialog.dismiss()
            ShadowLooper.idleMainLooper()
            assertTrue(password.text.isEmpty())
            assertFalse(controller.get().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        } finally {
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun setupAndQueuedEditorCrudUseTheSelectedICloudCalendar() {
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val managerController = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        val manager = managerController.get()
        try {
            ICloudManagerUi(manager, scope, account) {}.open()
            waitFor { (ShadowDialog.getLatestDialog() as? AlertDialog)?.isShowing == true }
            val connect = ShadowDialog.getLatestDialog() as AlertDialog
            val fields = descendants(connect.window!!.decorView).filterIsInstance<EditText>()
            val email = fields.single { it.hint == "Apple Account email" }
            val password = fields.single { it.hint == "App-specific password" }
            assertFalse(password.isSaveEnabled)
            email.setText("fake@example.invalid")
            password.setText("fake-password")
            password.onEditorAction(EditorInfo.IME_ACTION_DONE)
            waitFor { account.connected() && (ShadowDialog.getLatestDialog() as? AlertDialog)?.listView != null }
            val chooser = ShadowDialog.getLatestDialog() as AlertDialog
            chooser.listView.performItemClick(chooser.listView.getChildAt(0), 0, 0)
            waitFor { account.state()?.selected != null }
            val ciphertext = context.noBackupFilesDir.resolve("icloud-account.enc").readBytes()
            assertFalse(ciphertext.toString(Charsets.UTF_8).contains("fake-password"))

            val day = LocalDate.of(2030, 1, 2)
            val createIntent = Intent(context, EventEditActivity::class.java)
                .putExtra(EventEditActivity.EXTRA_IS_NEW, true)
                .putExtra(EventEditActivity.EXTRA_DATE, day.toString())
            val createController = Robolectric.buildActivity(EventEditActivity::class.java, createIntent).setup()
            val create = createController.get()
            val spinner = create.findViewById<Spinner>(R.id.spinnerCalendar)
            waitFor { (0 until spinner.count).any { spinner.getItemAtPosition(it).toString().contains("(iCloud)") } }
            spinner.setSelection((0 until spinner.count).first { spinner.getItemAtPosition(it).toString().contains("(iCloud)") })
            create.findViewById<EditText>(R.id.etTitle).setText("Queued event")
            create.findViewById<Switch>(R.id.switchAllDay).isChecked = true
            create.findViewById<Button>(R.id.btnSave).performClick()
            waitFor { account.state()!!.pending == 1 }
            assertEquals(null, server.saved)
            account.sync()
            val state = account.state()!!
            val id = state.events.single().id
            assertEquals("Queued event", account.editable(id).original.event.title)
            createController.pause().stop().destroy()

            val editIntent = Intent(context, EventEditActivity::class.java)
                .putExtra(EventEditActivity.EXTRA_IS_NEW, false)
                .putExtra(EventEditActivity.EXTRA_EVENT_ID, id)
                .putExtra(EventEditActivity.EXTRA_CALENDAR_ID, state.calendarId)
                .putExtra(EventEditActivity.EXTRA_TITLE, "Queued event")
                .putExtra(EventEditActivity.EXTRA_DATE, day.toString())
                .putExtra(EventEditActivity.EXTRA_IS_ALL_DAY, true)
            val editController = Robolectric.buildActivity(EventEditActivity::class.java, editIntent).setup()
            val edit = editController.get()
            waitFor {
                edit.findViewById<Button>(R.id.btnSave).isEnabled &&
                    edit.findViewById<Spinner>(R.id.spinnerCalendar).selectedItem?.toString()?.contains("(iCloud)") == true
            }
            edit.findViewById<EditText>(R.id.etTitle).setText("Updated event")
            edit.findViewById<Button>(R.id.btnSave).performClick()
            waitFor { account.state()!!.pending == 1 }
            account.sync()
            assertEquals("Updated event", account.editable(id).original.event.title)
            editController.pause().stop().destroy()

            val deleteController = Robolectric.buildActivity(EventEditActivity::class.java, editIntent).setup()
            val delete = deleteController.get()
            waitFor { delete.findViewById<Button>(R.id.btnDelete).isEnabled }
            delete.findViewById<Button>(R.id.btnDelete).performClick()
            (ShadowDialog.getLatestDialog() as android.app.AlertDialog)
                .getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            waitFor { account.state()!!.pending == 1 }
            account.sync()
            assertEquals(null, server.saved)
            assertTrue(account.state()!!.events.isEmpty())
            deleteController.pause().stop().destroy()
        } finally {
            scope.cancel()
            if (!manager.isFinishing) manager.setResult(Activity.RESULT_CANCELED)
            managerController.pause().stop().destroy()
        }
    }

    @Test
    fun mainScreenShowsOfflinePendingAndRetriesWhileInUse() {
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS, true).commit()
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val today = LocalDate.now()
        account.createEvent(LocalEvent("draft", account.state()!!.calendarId, "Offline event", today,
            0, 0, true, "", "", "", "", emptyList()))
        server.offline = true
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            val status = activity.findViewById<TextView>(R.id.tvLoadDiagnostics)
            waitFor { status.text.toString().contains("sync failed") && status.text.toString().contains("pending") }
            assertEquals(1, account.state()!!.pending)
            assertEquals(null, server.saved)

            server.offline = false
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMinutes(15))
            waitFor { account.state()!!.pending == 0 }
            val list = activity.findViewById<ListView>(R.id.listView)
            waitFor {
                (0 until list.adapter.count).any { index ->
                    (list.adapter.getItem(index) as? ListItem.Event)?.event?.title == "Offline event"
                }
            }
            val syncJob = MainActivity::class.java.getDeclaredField("iCloudSyncJob").apply { isAccessible = true }
            waitFor { (syncJob.get(activity) as? kotlinx.coroutines.Job)?.isActive != true }
            controller.pause()
            val reports = server.reportCount
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMinutes(15))
            assertEquals(reports, server.reportCount)
            controller.resume()
            waitFor { server.reportCount > reports }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun reopeningShowsCachedICloudEventsBeforeNetworkRefreshFinishes() {
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        account.createEvent(LocalEvent("draft", account.state()!!.calendarId, "Cached event",
            LocalDate.now(), 0, 0, true, "", "", "", "", emptyList()))
        account.sync()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(CalendarSettings.KEY_SHOW_ICAL_EVENTS, false).commit()
        server.reportStarted = CountDownLatch(1)
        server.allowReport = CountDownLatch(1)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            assertTrue(server.reportStarted!!.await(5, TimeUnit.SECONDS))
            val list = controller.get().findViewById<ListView>(R.id.listView)
            waitFor {
                (0 until list.adapter.count).any {
                    val event = (list.adapter.getItem(it) as? ListItem.Event)?.event
                    event?.title == "Cached event" && event.source == CalendarSource.ICLOUD
                }
            }
            assertEquals(1L, server.allowReport!!.count)
        } finally {
            server.allowReport!!.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun downloadedItemsReachTheViewAndRemainCorrectAfterDayNavigation() {
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val today = LocalDate.now()
        val responses = (0 until 234).joinToString("") { index ->
            val day = when (index) {
                0 -> today
                1 -> today.plusDays(1)
                else -> today.minusDays(60)
            }
            val data = listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN",
                "BEGIN:VEVENT", "UID:fixture-$index", "DTSTAMP:20260101T000000Z",
                "DTSTART;VALUE=DATE:${day.toString().replace("-", "")}",
                "DTEND;VALUE=DATE:${day.plusDays(1).toString().replace("-", "")}",
                "SUMMARY:Fixture $index", "END:VEVENT", "END:VCALENDAR", "").joinToString("\r\n")
            """<d:response><d:href>/home/family/fixture-$index.ics</d:href><d:propstat>
                <d:prop><d:getetag>&quot;v1&quot;</d:getetag><c:calendar-data>${data.replace("&", "&amp;")
                    .replace("<", "&lt;")}</c:calendar-data></d:prop><d:status>HTTP/1.1 200 OK</d:status>
                </d:propstat></d:response>"""
        }
        server.reportResponse = DavResponse(207, """<d:multistatus xmlns:d="DAV:"
            xmlns:c="urn:ietf:params:xml:ns:caldav">$responses</d:multistatus>""")
        assertEquals(234, account.sync().downloaded)
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(CalendarSettings.KEY_SHOW_ICAL_EVENTS, false)
            .putBoolean(CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS, true).commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val list = activity.findViewById<ListView>(R.id.listView)
            val status = activity.findViewById<TextView>(R.id.tvLoadDiagnostics)
            fun visible() = (0 until list.adapter.count).mapNotNull {
                (list.adapter.getItem(it) as? ListItem.Event)?.event
            }
            waitFor { status.text.contains("234 saved") && visible().singleOrNull()?.title == "Fixture 0" }
            assertTrue(status.text.contains("1 in loaded range"))
            assertTrue(status.text.contains("1 shown"))
            val row = list.adapter.getView(0, null, list)
            assertTrue(descendants(row).filterIsInstance<TextView>().any { it.text.contains("iCloud") })
            activity.findViewById<Button>(R.id.btnNextDay).performClick()
            waitFor { status.text.contains("234 saved") && visible().singleOrNull()?.title == "Fixture 1" }
            assertEquals(today.plusDays(1).toString(), visible().single().dateKey)
            assertTrue(status.text.contains("1 shown"))
            activity.findViewById<Button>(R.id.btnPreviousDay).performClick()
            waitFor { status.text.contains("234 saved") && visible().singleOrNull()?.title == "Fixture 0" }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun manualSyncShowsSafeFailureStage() {
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        server.offline = true
        val messages = mutableListOf<String>()
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        try {
            ICloudManagerUi(controller.get(), scope, account) { messages.add(it) }.open()
            waitFor { (ShadowDialog.getLatestDialog() as? AlertDialog)?.listView != null }
            val menu = ShadowDialog.getLatestDialog() as AlertDialog
            menu.listView.performItemClick(menu.listView.getChildAt(0), 0, 0)
            waitFor { messages.any { it.contains("finding calendar: connection error") } }
            assertTrue(messages.none { it.contains("fake-password") || it.contains("fake@example.invalid") })
        } finally {
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun upcomingCheckReportsOnlyCounts() {
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        account.createEvent(LocalEvent("draft", account.state()!!.calendarId, "Private title",
            LocalDate.now().plusDays(2), 0, 0, true, "", "", "", "", emptyList()))
        account.sync()
        val messages = mutableListOf<String>()
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        try {
            ICloudManagerUi(controller.get(), scope, account) { messages.add(it) }.open()
            waitFor { (ShadowDialog.getLatestDialog() as? AlertDialog)?.listView != null }
            val menu = ShadowDialog.getLatestDialog() as AlertDialog
            menu.listView.performItemClick(null, 3, 3)
            waitFor { messages.any { it.contains("occurrences in 30 days") } }
            assertTrue(messages.any { it == "iCloud: 1 occurrences in 30 days; 0 items not displayed" })
            assertTrue(messages.none { it.contains("Private title") || it.contains("fake-password") })
        } finally {
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun disconnectRequiresExplicitConfirmationBeforeDiscardingPendingChanges() {
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        account.createEvent(LocalEvent("draft", account.state()!!.calendarId, "Pending", LocalDate.of(2030, 1, 2),
            0, 0, true, "", "", "", "", emptyList()))
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        try {
            val ui = ICloudManagerUi(controller.get(), scope, account) {}
            fun openDisconnect(): AlertDialog {
                val before = ShadowDialog.getLatestDialog()
                ui.open()
                waitFor { ShadowDialog.getLatestDialog() !== before &&
                    (ShadowDialog.getLatestDialog() as? AlertDialog)?.listView != null }
                val options = ShadowDialog.getLatestDialog() as AlertDialog
                options.listView.performItemClick(options.listView.getChildAt(2), 2, 2)
                return ShadowDialog.getLatestDialog() as AlertDialog
            }
            val confirmation = openDisconnect()
            val message = confirmation.findViewById<TextView>(android.R.id.message)!!.text.toString()
            assertTrue(message.contains("pending"))
            confirmation.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            assertTrue(account.connected())
            assertEquals(1, account.state()!!.pending)
            openDisconnect().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            waitFor { !account.connected() }
            assertFalse(context.noBackupFilesDir.resolve("icloud-account.enc").exists())
        } finally {
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun conflictDialogIdentifiesBothVersionsBeforeDiscarding() {
        val selected = account.connect("fake@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val id = account.createEvent(LocalEvent("draft", account.state()!!.calendarId, "Original",
            LocalDate.of(2030, 1, 2), 0, 0, true, "", "", "", "", emptyList()))
        account.sync()
        val edit = account.editable(id)
        account.saveEdit(edit, edit.original.event.copy(title = "Local edit"))
        server.saved = server.saved!!.replace("SUMMARY:Original", "SUMMARY:Server edit")
        server.version++
        assertEquals(1, account.sync().conflicts)
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        try {
            val ui = ICloudManagerUi(controller.get(), scope, account) {}
            val before = ShadowDialog.getLatestDialog()
            ui.open()
            waitFor { ShadowDialog.getLatestDialog() !== before &&
                (ShadowDialog.getLatestDialog() as? AlertDialog)?.listView != null }
            val options = ShadowDialog.getLatestDialog() as AlertDialog
            options.listView.performItemClick(options.listView.getChildAt(1), 1, 1)
            waitFor { ShadowDialog.getLatestDialog() !== options &&
                (ShadowDialog.getLatestDialog() as? AlertDialog)?.listView != null }
            val issues = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(issues.listView.getItemAtPosition(0).toString().contains("Local edit"))
            issues.listView.performItemClick(issues.listView.getChildAt(0), 0, 0)
            val confirmation = ShadowDialog.getLatestDialog() as AlertDialog
            val message = confirmation.findViewById<TextView>(android.R.id.message)!!.text.toString()
            assertTrue(message.contains("Local edit"))
            assertTrue(message.contains("Server edit"))
            confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            waitFor { account.state()!!.pending == 0 }
            assertEquals("Server edit", account.editable(id).original.event.title)
        } finally {
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }
}
