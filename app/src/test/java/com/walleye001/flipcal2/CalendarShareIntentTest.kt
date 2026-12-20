package com.walleye001.flipcal2

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class CalendarShareIntentTest {
    @Test
    fun textFallbackTargetsMessagingAndTextSharingWithoutPretendingToBeAFile() {
        val ics = "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n"
        val text = calendarTextIntent(ics, false)
        assertEquals(Intent.ACTION_SEND, text.action)
        assertEquals("text/plain", text.type)
        assertEquals(ics, text.getStringExtra(Intent.EXTRA_TEXT))
        val sms = calendarTextIntent(ics, true)
        assertEquals(Intent.ACTION_SENDTO, sms.action)
        assertEquals("smsto", sms.data?.scheme)
        assertEquals(ics, sms.getStringExtra("sms_body"))
    }

    @Test
    fun sharesCalendarAttachmentWithPermissionForBothTargetTypes() {
        val uri = Uri.parse("content://example/calendar.ics")
        for (type in listOf("text/calendar", "application/octet-stream")) {
            val intent = calendarShareIntent(uri, type)
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals(type, intent.type)
            assertEquals(uri, intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertEquals(uri, intent.clipData?.getItemAt(0)?.uri)
            assertNotEquals(0, intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
