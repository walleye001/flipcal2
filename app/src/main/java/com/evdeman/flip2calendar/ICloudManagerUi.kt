package com.evdeman.flip2calendar

import android.graphics.Typeface
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.fortuna.ical4j.model.Property
import net.fortuna.ical4j.model.component.CalendarComponent
import net.fortuna.ical4j.model.component.VEvent
import java.io.IOException
import java.time.LocalDate

internal class ICloudManagerUi(
    private val activity: AppCompatActivity,
    private val scope: CoroutineScope,
    private val account: ICloudAccount,
    private val changed: (String) -> Unit
) {
    fun open() {
        run("Loading iCloud account", { account.state() }) { state ->
            if (state == null) showConnect() else showAccount(state)
        }
    }

    private fun showConnect() {
        val email = EditText(activity).apply {
            id = View.generateViewId()
            hint = "Apple Account email"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            isSingleLine = true
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        val password = EditText(activity).apply {
            id = View.generateViewId()
            hint = "App-specific password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            isSingleLine = true
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 10, 20, 0)
            addView(TextView(activity).apply {
                text = "Connect iCloud Calendar"
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
            })
            addView(TextView(activity).apply {
                text = "iCloud Calendar is an experimental source alongside iCal feeds, Google, and device calendars. " +
                    "Use an Apple app-specific password, not your Apple Account password. " +
                    "Shared calendars require write access for this account."
                textSize = 14f
            })
            addView(email)
            addView(password)
        }
        val scroll = ScrollView(activity).apply { addView(box) }
        val hadSecureFlag = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val dialog = AlertDialog.Builder(activity)
            .setView(scroll).setPositiveButton("Connect", null).setNegativeButton("Cancel", null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        dialog.setOnDismissListener {
            password.text.clear()
            if (!hadSecureFlag) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        dialog.setOnShowListener {
            val connectButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val cancelButton = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            email.nextFocusDownId = password.id
            password.nextFocusUpId = email.id
            password.nextFocusDownId = connectButton.id
            connectButton.nextFocusUpId = password.id
            cancelButton.nextFocusUpId = password.id
            // ScrollView can consume D-pad moves before focus reaches the dialog buttons.
            email.setOnKeyListener { _, key, event ->
                key == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN && password.requestFocus()
            }
            password.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false else when (key) {
                    KeyEvent.KEYCODE_DPAD_UP -> email.requestFocus()
                    KeyEvent.KEYCODE_DPAD_DOWN -> connectButton.requestFocus()
                    else -> false
                }
            }
            for (button in listOf(connectButton, cancelButton)) {
                button.setOnKeyListener { _, key, event ->
                    key == KeyEvent.KEYCODE_DPAD_UP && event.action == KeyEvent.ACTION_DOWN && password.requestFocus()
                }
            }
            connectButton.setOnClickListener {
                val address = email.text.toString().trim()
                val secret = password.text.toString()
                if (address.isEmpty() || secret.isEmpty()) {
                    if (address.isEmpty()) email.error = "Enter your Apple Account email"
                    if (secret.isEmpty()) password.error = "Enter an app-specific password"
                    (if (address.isEmpty()) email else password).requestFocus()
                    return@setOnClickListener
                }
                password.text.clear()
                connectButton.isEnabled = false
                run("Connecting to iCloud", { account.connect(address, secret) },
                    onFailure = { connectButton.isEnabled = true }) { calendars ->
                    dialog.dismiss()
                    changed("iCloud connected; choose a calendar")
                    showCalendars(calendars)
                }
            }
            password.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    connectButton.performClick()
                    true
                } else false
            }
            email.requestFocus()
        }
        dialog.showWithDpadFocusHighlight()
    }

    private fun showAccount(state: ICloudAccountState) {
        val selected = state.selected
        val summary = buildString {
            appendLine(if (selected == null) "No calendar selected" else
                "${selected.name}: ${if (selected.writable) "Writable" else "Read-only"}")
            appendLine("${state.events.count { it.localData != null }} saved calendar item(s)")
            appendLine("${state.pending} pending change(s)")
            val errors = state.events.count { it.error != null }
            if (errors > 0) appendLine("$errors event(s) need attention")
            append("Shared calendars must grant this account write permission.")
        }
        val actions = arrayOf("Sync now", "Review sync issues", "Disconnect", "Check next 30 days")
        AlertDialog.Builder(activity).setTitle("iCloud Calendar\n$summary")
            .setItems(actions) { _, choice ->
                when (choice) {
                    0 -> sync()
                    1 -> showIssues(state)
                    2 -> confirmDisconnect(state.pending)
                    3 -> checkUpcoming()
                }
            }.setNegativeButton("Close", null).create().showWithDpadFocusHighlight()
    }

    fun openCalendar() {
        run("Loading iCloud calendars", { account.calendars() }, onSuccess = ::showCalendars)
    }

    private fun showCalendars(calendars: List<DavCalendar>) {
        if (calendars.isEmpty()) {
            changed("No iCloud calendars found")
            return
        }
        val names = calendars.map { "${it.name} — ${if (it.writable) "writable" else "read-only"}" }.toTypedArray()
        AlertDialog.Builder(activity).setTitle("Select iCloud calendar")
            .setItems(names) { _, index ->
                run("Selecting iCloud calendar", { account.selectCalendar(calendars[index].url.toString()) }) {
                    changed("iCloud calendar selected: ${if (it.writable) "writable" else "read-only"}")
                    sync()
                }
            }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun sync() {
        run("Syncing iCloud", { account.sync() }) { result ->
            changed("iCloud: ${result.downloaded} calendar items, ${result.pending} pending, ${result.conflicts} conflicts, " +
                "${result.uncertain} uncertain${if (result.readOnly) "; read-only" else ""}")
        }
    }

    private fun checkUpcoming() {
        run("Checking iCloud events", {
            val state = account.state() ?: throw IOException("iCloud is not connected")
            val today = LocalDate.now()
            iCloudDisplayEvents(state, today, today.plusDays(29))
        }) { result ->
            changed("iCloud: ${result.events.size} occurrences in 30 days; " +
                "${result.unsupported} items not displayed")
        }
    }

    private fun showIssues(state: ICloudAccountState) {
        run("Loading iCloud issues", {
            state.events.filter { it.error != null }.map { event ->
                Triple(event, eventLabel(event.localData ?: event.serverData),
                    event.latestData?.let(::eventLabel))
            }
        }) { issues -> showIssueList(state.pending, issues) }
    }

    private fun showIssueList(pending: Int, issues: List<Triple<ICloudEventRecord, String, String?>>) {
        if (issues.isEmpty()) {
            changed(if (pending == 0) "No iCloud sync issues" else "$pending iCloud change(s) pending")
            return
        }
        changed("${issues.size} iCloud event(s) need attention")
        val labels = issues.mapIndexed { index, (event, label) ->
            val reason = when (event.error) {
                "CONFLICT" -> "Conflict"
                "UNCERTAIN" -> "Create result uncertain"
                "READ_ONLY" -> "Calendar is read-only"
                else -> "Network error"
            }
            "$reason — $label (${index + 1})"
        }.toTypedArray()
        AlertDialog.Builder(activity).setTitle("iCloud sync issues").setItems(labels) { _, index ->
            val (event, localLabel, serverLabel) = issues[index]
            if (event.error != "CONFLICT" && event.error != "UNCERTAIN" && event.error != "READ_ONLY") {
                changed("Check the connection or calendar permissions, then sync again")
            } else if (!event.latestKnown) {
                changed("Sync again before resolving this event")
            } else {
                AlertDialog.Builder(activity).setTitle("Discard local changes?")
                    .setMessage("Local: ${if (event.localData == null) "pending deletion" else localLabel}\n" +
                        "Server: ${serverLabel ?: "not found at last refresh"}\n\n" +
                        "Use the last refreshed server version and discard all pending changes for this event. " +
                        "An uncertain create may already exist on the server.")
                    .setPositiveButton("Discard") { _, _ ->
                        run("Resolving iCloud event", { account.discardAndUseServer(event.id) }) {
                            changed("Local changes discarded; using the last refreshed server version")
                        }
                    }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
            }
        }.setNegativeButton("Close", null).create().showWithDpadFocusHighlight()
    }

    private fun eventLabel(data: String?): String {
        if (data == null) return "Event details unavailable"
        return try {
            val event = ICalendarCodec.parse(data).getComponents<CalendarComponent>()
                .filterIsInstance<VEvent>().firstOrNull {
                    it.propertyList.all.none { property -> property.name == Property.RECURRENCE_ID }
                } ?: return "Event details unavailable"
            val title = event.propertyList.all.firstOrNull { it.name == Property.SUMMARY }?.value
                ?.takeIf { it.isNotBlank() } ?: "(No title)"
            val date = event.propertyList.all.firstOrNull { it.name == Property.DTSTART }?.value
            listOfNotNull(title, date).joinToString(" · ").take(120)
        } catch (_: IOException) {
            "Event details unavailable"
        } catch (_: IllegalArgumentException) {
            "Event details unavailable"
        }
    }

    private fun confirmDisconnect(pending: Int) {
        val warning = if (pending > 0)
            "This discards all $pending pending change(s), including unsynced edits. " +
                "Some changes may already exist on the server. "
        else ""
        AlertDialog.Builder(activity).setTitle("Disconnect iCloud?")
            .setMessage(warning + "Remove the account and its credentials from this phone?")
            .setPositiveButton("Disconnect") { _, _ ->
                run("Disconnecting iCloud", { account.disconnect(discardPending = pending > 0) }) {
                    changed("iCloud disconnected")
                }
            }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun <T> run(
        label: String,
        work: () -> T,
        onFailure: () -> Unit = {},
        onSuccess: (T) -> Unit
    ) {
        changed("$label...")
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { work() }
                onSuccess(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure()
                val detail = when {
                    e is ICloudSyncFailure -> e.safeDescription
                    e is DavException && (e.status == 401 || e.status == 403) ->
                        "Check the app-specific password and calendar permissions."
                    e is IllegalStateException -> "The account or pending changes have changed; reopen iCloud settings."
                    else -> "Check the connection, account settings, and selected calendar, then retry."
                }
                changed("$label failed. $detail")
            }
        }
    }
}
