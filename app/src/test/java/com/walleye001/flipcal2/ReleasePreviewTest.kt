package com.walleye001.flipcal2

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w240dp-h320dp-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReleasePreviewTest : GoogleCredentialTestSupport() {
    private lateinit var output: File
    private val day = LocalDate.of(2026, 12, 19)

    @Before
    fun enableOnlyForDocumentationRendering() {
        val directory = System.getProperty("flipcal2.previewDir")
        assumeTrue("Run with -PrenderReleasePreviews to generate documentation images", directory != null)
        output = File(requireNotNull(directory))
        check(output.isDirectory || output.mkdirs())
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear()
            .putInt(CalendarSettings.KEY_THEME, 0)
            .putBoolean(CalendarSettings.KEY_DEFAULT_AGENDA, false).commit()
        GoogleSettings.setEnabled(context, false)
    }

    @Test
    fun renderICloudCalendar() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ReflectionHelpers.getField<CoroutineScope>(activity, "scope").cancel()
        ReflectionHelpers.setField(activity, "selectedDay", day)
        ReflectionHelpers.callInstanceMethod<Void>(activity, "updateTitle")
        fun timed(title: String, hour: Int, minute: Int) = CalendarEvent(
            title, "%02d:%02d".format(hour, minute), "%02d:%02d".format(hour + 1, minute),
            false, "Sample iCloud", null, false, day.toString(),
            calendarId = "preview-icloud", source = CalendarSource.ICLOUD,
            startMillis = day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        )
        val afternoon = timed("Afternoon walk", 14, 30)
        ReflectionHelpers.setField(activity, "iCloudEvents", mutableListOf(
            afternoon, timed("Morning coffee", 9, 30),
            afternoon.copy(title = "Weekend trip", isAllDay = true, startTime = "", endTime = "", startMillis = null),
            timed("New appointment", 11, 0)
        ))
        ReflectionHelpers.callInstanceMethod<Void>(activity, "combineEvents")
        ReflectionHelpers.callInstanceMethod<Void>(activity, "renderEvents")
        render(activity.findViewById(android.R.id.content), "beta-icloud-calendar.png")
        controller.pause().stop().destroy()
    }

    @Test
    fun renderMultiDayTiming() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(CalendarSettings.KEY_THEME, 7).commit()
        val event = LocalEvent("preview", LocalCalendarStore.DEFAULT_ID, "Weekend trip", day,
            9 * 60 + 30, 17 * 60, false, "", "", "", "", emptyList(), endDate = day.plusDays(2))
        LocalCalendarStore.get(context).save(event)
        val intent = Intent(context, EventEditActivity::class.java)
            .putExtra(EventEditActivity.EXTRA_IS_NEW, false)
            .putExtra(EventEditActivity.EXTRA_EVENT_ID, event.id)
            .putExtra(EventEditActivity.EXTRA_CALENDAR_ID, event.calendarId)
            .putExtra(EventEditActivity.EXTRA_DATE, day.toString())
        val controller = Robolectric.buildActivity(EventEditActivity::class.java, intent).setup()
        val activity = controller.get()
        val root = activity.findViewById<View>(android.R.id.content)
        layout(root)
        val scroll = activity.findViewById<Button>(R.id.btnDate).parent.parent as ScrollView
        scroll.scrollTo(0, activity.findViewById<Button>(R.id.btnDate).top - 32)
        render(root, "beta-event-timing.png")
        controller.pause().stop().destroy()
    }

    @Test
    fun renderAccounts() {
        RuntimeEnvironment.getApplication().getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(CalendarSettings.KEY_THEME, 7).commit()
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnAccounts).performClick()
        render(activity.findViewById(android.R.id.content), "beta-accounts.png")
        controller.pause().stop().destroy()
    }

    @Test
    fun renderAvailableTransfers() {
        val controller = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val activity = controller.get()
        activity.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(MainActivity.KEY_ACCESS_TOKEN, "synthetic-preview-token").commit()
        GoogleSettings.setEnabled(activity, true)
        val repository = GoogleCalendarRepository(activity) {
            GoogleHttpResponse(200, """{"items":[{"id":"preview","summary":"Sample Google","accessRole":"owner"}]}""")
        }
        repository.calendars()
        val event = CalendarEvent("Morning coffee", "09:30", "10:30", false, "Sample iCloud",
            null, false, day.toString(), source = CalendarSource.ICLOUD)
        EventTransferFlow(activity, repository).share(event, {}, {})
        val deadline = System.nanoTime() + 5_000_000_000L
        while (ShadowDialog.getLatestDialog()?.isShowing != true && System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        check(dialog.isShowing)
        dialog.listView.setSelectionFromTop(2, 0)
        render(dialog.window!!.decorView, "beta-event-transfer.png")
        dialog.dismiss()
        controller.pause().stop().destroy()
    }

    private fun layout(view: View) {
        view.measure(View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 240, 320)
    }

    private fun render(view: View, name: String) {
        layout(view)
        val bitmap = Bitmap.createBitmap(720, 960, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(themeColor(view.context, R.attr.calendarSurface))
        canvas.scale(3f, 3f)
        view.draw(canvas)
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        check(pixels.toSet().size > 16) { "Preview did not render visible content: $name" }
        File(output, name).outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }
}
