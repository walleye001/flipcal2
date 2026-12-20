package com.walleye001.flipcal2

import android.content.Context
import android.content.Intent
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.view.View
import androidx.appcompat.app.AlertDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class GoogleSignInTest : GoogleCredentialTestSupport() {
    @Test
    fun credentialsJsonIsValidatedWithoutExposingItsContents() {
        val parsed = parseGoogleCredentials(
            """{"web":{"client_id":" test.apps.googleusercontent.com ","client_secret":" example ","redirect_uris":["http://localhost/"]}}"""
                .toByteArray())
        assertEquals("test.apps.googleusercontent.com", parsed.clientId)
        assertEquals("example", parsed.clientSecret)
        for (invalid in listOf(
            """{"installed":{"client_id":"test.apps.googleusercontent.com","client_secret":"private-value"}}""".toByteArray(),
            """{"web":{"client_id":42,"client_secret":"private-value"}}""".toByteArray(),
            """{"web":{"client_id":"test.apps.googleusercontent.com","client_secret":""}}""".toByteArray(),
            byteArrayOf(0xc3.toByte(), 0x28)
        )) {
            val error = assertThrows(IllegalArgumentException::class.java) { parseGoogleCredentials(invalid) }
            assertFalse(error.message.orEmpty().contains("private-value"))
        }
    }

    @Test
    fun receivedCredentialsOnlyPopulateFieldsUntilUserSaves() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(MainActivity.KEY_CLIENT_ID, "old.apps.googleusercontent.com")
            .putString(MainActivity.KEY_CLIENT_SECRET, "old-secret")
            .putString(MainActivity.KEY_ACCESS_TOKEN, "existing-token").commit()
        val intent = Intent(context, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_GOOGLE_SETUP, true)
        val controller = Robolectric.buildActivity(SetupActivity::class.java, intent).setup()
        val activity = controller.get()
        activity.populateGoogleCredentials(GoogleCredentials("new.apps.googleusercontent.com", "new-secret"))
        assertEquals("new.apps.googleusercontent.com", activity.findViewById<EditText>(R.id.etClientId).text.toString())
        assertEquals("new-secret", activity.findViewById<EditText>(R.id.etClientSecret).text.toString())
        assertEquals("old.apps.googleusercontent.com", MainActivity.getClientId(context))
        assertEquals("old-secret", MainActivity.getClientSecret(context))
        assertEquals("existing-token", GoogleCredentialStore.get(context, MainActivity.KEY_ACCESS_TOKEN))
        assertNull(shadowOf(activity).nextStartedActivity)
        controller.recreate()
        assertEquals("old-secret", controller.get().findViewById<EditText>(R.id.etClientSecret).text.toString())
        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "w240dp-h320dp")
    fun receiveButtonIsReadableOnSmallScreens() {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_GOOGLE_SETUP, true)
        val controller = Robolectric.buildActivity(SetupActivity::class.java, intent).setup()
        val activity = controller.get()
        val root = activity.findViewById<View>(android.R.id.content)
        val density = activity.resources.displayMetrics.density
        val width = (240 * density).toInt()
        val height = (320 * density).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        val button = activity.findViewById<Button>(R.id.btnReceiveGoogleCredentials)
        assertTrue(button.isEnabled)
        assertTrue(button.layout.lineCount > 0)
        for (line in 0 until button.layout.lineCount) {
            assertEquals(0, button.layout.getEllipsisCount(line))
            assertTrue(button.layout.getLineWidth(line) <= button.width - button.compoundPaddingLeft - button.compoundPaddingRight)
        }
        assertTrue(button.layout.height <= button.height - button.compoundPaddingTop - button.compoundPaddingBottom)
        controller.pause().stop().destroy()
    }

    @Test
    fun savingCredentialsStartsSignInWhenMainActivityAlreadyExists() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val main = Robolectric.buildActivity(MainActivity::class.java).setup()
        val setup = Robolectric.buildActivity(SetupActivity::class.java,
            Intent(context, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_GOOGLE_SETUP, true)).setup()
        setup.get().findViewById<EditText>(R.id.etClientId).setText("test.apps.googleusercontent.com")
        setup.get().findViewById<EditText>(R.id.etClientSecret).setText("test-secret")
        setup.get().findViewById<Button>(R.id.btnSaveCredentials).performClick()

        val handoff = shadowOf(setup.get()).nextStartedActivity
        assertTrue(handoff.getBooleanExtra(MainActivity.EXTRA_START_GOOGLE_SIGN_IN, false))
        main.newIntent(handoff)
        val browser = shadowOf(main.get()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, browser.action)
        assertEquals("accounts.google.com", browser.data?.host)
        assertEquals(MainActivity.REDIRECT_URI, browser.data?.getQueryParameter("redirect_uri"))
        assertFalse(handoff.hasExtra(MainActivity.EXTRA_START_GOOGLE_SIGN_IN))
        main.pause().stop().destroy()
        setup.pause().stop().destroy()
    }

    @Test
    fun missingBrowserShowsAnErrorWithoutDiscardingCredentials() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(MainActivity.KEY_CLIENT_ID, "test.apps.googleusercontent.com")
            .putString(MainActivity.KEY_CLIENT_SECRET, "test-secret").commit()
        val application = shadowOf(context)
        application.checkActivities(true)
        try {
            val main = Robolectric.buildActivity(MainActivity::class.java).setup()
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertNotNull(dialog)
            assertTrue(dialog.isShowing)
            assertTrue(dialog.findViewById<TextView>(android.R.id.message)!!.text.contains("No browser"))
            assertEquals("test-secret", MainActivity.getClientSecret(context))
            assertFalse(main.get().isFinishing)
            main.pause().stop().destroy()
        } finally {
            application.checkActivities(false)
        }
    }
}
