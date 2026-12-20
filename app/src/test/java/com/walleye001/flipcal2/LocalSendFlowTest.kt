package com.walleye001.flipcal2

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w240dp-h320dp")
class LocalSendFlowTest {
    @Test
    fun destinationChoicesAreVisibleOnSmallScreen() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        controller.get().setTheme(R.style.Theme_Flip2Calendar)
        controller.setup()
        LocalSendFlow(controller.get()).send("calendar", "calendar.ics") { throw AssertionError("Nothing was sent") }
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(dialog.isShowing)
        assertEquals(2, dialog.listView.count)
        assertEquals("Find nearby devices", dialog.listView.getItemAtPosition(0).toString())
        assertEquals("Enter receiver IP", dialog.listView.getItemAtPosition(1).toString())
        dialog.dismiss()
        controller.pause().stop().destroy()
    }
}
