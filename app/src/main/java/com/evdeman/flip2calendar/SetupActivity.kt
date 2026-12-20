package com.evdeman.flip2calendar

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class SetupActivity : AppCompatActivity() {
    private lateinit var softKeys: SoftKeyBar

    override fun onCreate(savedInstanceState: Bundle?) {
        CalendarSettings.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)
        installDpadFocusHighlight()

        val etClientId = findViewById<EditText>(R.id.etClientId)
        val etClientSecret = findViewById<EditText>(R.id.etClientSecret)
        val btnSave = findViewById<Button>(R.id.btnSaveCredentials)
        softKeys = SoftKeyBar(this)
        softKeys.set("Back", { finish() }, "Save", { btnSave.performClick() })
        val tvLink = findViewById<TextView>(R.id.tvSetupLink)
        findViewById<Button>(R.id.btnRemoteFeeds).setOnClickListener {
            startActivity(Intent(this, IcsFeedManagerActivity::class.java))
        }
        findViewById<Button>(R.id.btnSetupAccounts).setOnClickListener {
            startActivity(Intent(this, OptionsActivity::class.java).putExtra(OptionsActivity.EXTRA_OPEN_ACCOUNTS, true))
        }

        // Make the GitHub link clickable
        tvLink.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW,
                android.net.Uri.parse("https://github.com/jevdemon/flip2calendar")))
        }

        // Pre-fill if credentials already exist (user came from settings)
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val existingId = prefs.getString(MainActivity.KEY_CLIENT_ID, "")
        val existingSecret = prefs.getString(MainActivity.KEY_CLIENT_SECRET, "")
        if (!existingId.isNullOrEmpty()) etClientId.setText(existingId)
        if (!existingSecret.isNullOrEmpty()) etClientSecret.setText(existingSecret)

        findViewById<Button>(R.id.btnReceiveGoogleCredentials).setOnClickListener {
            LocalSendReceiveFlow(this).receiveGoogleCredentials(::populateGoogleCredentials)
        }

        btnSave.setOnClickListener {
            val clientId = etClientId.text.toString().trim()
            val clientSecret = etClientSecret.text.toString().trim()

            if (clientId.isEmpty()) {
                Toast.makeText(this, "Please enter your Client ID", Toast.LENGTH_SHORT).show()
                etClientId.requestFocus()
                return@setOnClickListener
            }
            if (!clientId.contains("apps.googleusercontent.com")) {
                Toast.makeText(this, "Client ID should end with .apps.googleusercontent.com", Toast.LENGTH_LONG).show()
                etClientId.requestFocus()
                return@setOnClickListener
            }
            if (clientSecret.isEmpty()) {
                Toast.makeText(this, "Please enter your Client Secret", Toast.LENGTH_SHORT).show()
                etClientSecret.requestFocus()
                return@setOnClickListener
            }

            try {
                GoogleSettings.configure(this, clientId, clientSecret)
            } catch (e: java.io.IOException) {
                Toast.makeText(this, "Could not save Google setup: ${e.message}", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            Toast.makeText(this, "Credentials saved!", Toast.LENGTH_SHORT).show()

            // Launch MainActivity
            startActivity(Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_START_GOOGLE_SIGN_IN, true))
            finish()
        }
    }

    internal fun populateGoogleCredentials(credentials: GoogleCredentials) {
        findViewById<EditText>(R.id.etClientId).setText(credentials.clientId)
        findViewById<EditText>(R.id.etClientSecret).setText(credentials.clientSecret)
    }

    override fun onResume() {
        super.onResume()
        val openedForGoogleSetup = intent.getBooleanExtra(EXTRA_GOOGLE_SETUP, false)
        if (!openedForGoogleSetup && IcsFeedRepository(this).feeds().isNotEmpty()) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (::softKeys.isInitialized && softKeys.dispatch(event)) true else super.dispatchKeyEvent(event)

    companion object {
        const val EXTRA_GOOGLE_SETUP = "google_setup"

        fun start(context: Context) {
            context.startActivity(Intent(context, SetupActivity::class.java).apply {
                putExtra(EXTRA_GOOGLE_SETUP, true)
            })
        }

    }
}