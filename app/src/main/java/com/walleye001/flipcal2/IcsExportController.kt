package com.walleye001.flipcal2

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File
import java.time.LocalDate
import java.util.UUID

internal fun calendarShareIntent(uri: Uri, mimeType: String): Intent = Intent(Intent.ACTION_SEND).apply {
    type = mimeType
    putExtra(Intent.EXTRA_STREAM, uri)
    clipData = ClipData.newRawUri("Calendar", uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

internal fun calendarTextIntent(contents: String, sms: Boolean): Intent =
    if (sms) Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).putExtra("sms_body", contents)
    else Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, contents)

internal fun calendarExportFilename(name: String): String {
    val safe = name.trim().replace(Regex("""[\\/:*?"<>|\p{Cntrl}]+"""), " ")
        .replace(Regex("\\s+"), " ").trim(' ', '.').take(80).trimEnd(' ', '.')
    return "${safe.ifEmpty { "calendar" }}.ics"
}

internal class IcsExportController(private val activity: AppCompatActivity, private val onChanged: () -> Unit = {}) {
    private data class Export(
        val name: String,
        val filename: String,
        val snapshot: List<LocalEvent>,
        val occurrence: LocalDate?,
        val contents: String
    )

    private var pending: Export? = null
    private val saveLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val export = pending
        pending = null
        if (result.resultCode == Activity.RESULT_OK && result.data?.data != null) {
            if (export == null) {
                notify("Export interrupted; please try again")
            } else {
                try {
                    val uri = result.data!!.data!!
                    val output = activity.contentResolver.openOutputStream(uri, "wt")
                        ?: throw IllegalStateException("Could not open the selected file")
                    output.use { it.write(export.contents.toByteArray(Charsets.UTF_8)) }
                    confirmDelete(export, "File saved.")
                } catch (e: Exception) {
                    notify("Export failed: ${e.message}")
                }
            }
        }
    }
    private val shareLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val export = pending
        pending = null
        if (export != null && result.resultCode == Activity.RESULT_OK)
            confirmDelete(export, "The file was prepared for sharing. Transfer is not confirmed.")
        else if (export != null) notify("Share not confirmed; events kept")
    }

    fun event(eventId: String, date: LocalDate) {
        try {
            val store = LocalCalendarStore.get(activity)
            val event = store.events().firstOrNull { it.id == eventId }
                ?: throw IllegalStateException("Event no longer exists")
            val calendar = store.calendars().first { it.id == event.calendarId }
            if (event.recurrence.isNotEmpty()) {
                AlertDialog.Builder(activity).setTitle("Export recurring event")
                    .setItems(arrayOf("This occurrence", "Entire series")) { _, index ->
                        prepare(calendar.name, listOf(event), if (index == 0) date else null)
                    }
                    .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
            } else prepare(calendar.name, listOf(event), null)
        } catch (e: Exception) {
            notify("Could not export event: ${e.message}")
        }
    }

    fun calendar(calendar: LocalCalendar) {
        try {
            val events = LocalCalendarStore.get(activity).events().filter { it.calendarId == calendar.id }
            if (events.isEmpty()) {
                notify("This calendar has no events")
                return
            }
            prepare(calendar.name, events, null)
        } catch (e: Exception) {
            notify("Could not export calendar: ${e.message}")
        }
    }

    fun external(event: CalendarEvent) {
        try {
            chooseDestination(Export(event.calendarName, calendarExportFilename(event.title), emptyList(), null, IcsExport.external(event)))
        } catch (e: Exception) {
            notify("Could not export event: ${e.message}")
        }
    }

    private fun prepare(name: String, events: List<LocalEvent>, occurrence: LocalDate?) {
        try {
            val exported = if (occurrence == null) events else listOf(IcsExport.occurrence(events.single(), occurrence))
            val filename = calendarExportFilename(if (events.size == 1) events.single().title else name)
            val export = Export(name, filename, events, occurrence, IcsExport.local(name, exported))
            chooseDestination(export)
        } catch (e: Exception) {
            notify("Could not export: ${e.message}")
        }
    }

    private fun chooseDestination(export: Export) {
        AlertDialog.Builder(activity).setTitle("Export .ics")
            .setItems(arrayOf("LocalSend", "Share calendar file", "Share file with more apps", "Share calendar text", "Text message", "Save file")) { _, index ->
                when (index) {
                    0 -> LocalSendFlow(activity).send(export.contents, export.filename) {
                        confirmDelete(export, "File sent. Confirm it on the receiving device.")
                    }
                    1 -> share(export, "text/calendar")
                    2 -> share(export, "application/octet-stream")
                    3 -> shareAsText(export, sms = false)
                    4 -> shareAsText(export, sms = true)
                    else -> save(export)
                }
            }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun shareAsText(export: Export, sms: Boolean) {
        AlertDialog.Builder(activity).setTitle("Send calendar text?")
            .setMessage("This sends the calendar contents as text, not an .ics attachment. Long calendars may require many messages. To import a file, use Save file or a compatible sharing app.")
            .setPositiveButton("Continue") { _, _ ->
                val target = calendarTextIntent(export.contents, sms)
                val intent = if (sms) target else Intent.createChooser(target, "Share calendar text")
                try {
                    activity.startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    notify("No messaging app is available")
                }
            }
            .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun save(export: Export) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/calendar"
            putExtra(Intent.EXTRA_TITLE, export.filename)
        }
        try {
            pending = export
            saveLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            pending = null
            notify("No app is available to save files")
        }
    }

    private fun share(export: Export, mimeType: String) {
        try {
            val directory = File(activity.cacheDir, "calendar-exports/${UUID.randomUUID()}")
            check(directory.isDirectory || directory.mkdirs()) { "Could not create export directory" }
            val file = File(directory, export.filename)
            file.writeText(export.contents, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val intent = calendarShareIntent(uri, mimeType)
            pending = export
            shareLauncher.launch(Intent.createChooser(intent, "Share calendar file"))
        } catch (e: Exception) {
            pending = null
            notify("Could not share file: ${e.message}")
        }

    }

    private fun confirmDelete(export: Export, message: String) {
        if (export.snapshot.isEmpty()) {
            notify(message)
            return
        }

        AlertDialog.Builder(activity).setTitle("Remove exported events?")
            .setMessage("$message Delete the exported event(s) from ${export.name}? Only do this after confirming you have the file.")
            .setPositiveButton("Delete") { _, _ ->
                try {
                    LocalCalendarStore.get(activity).deleteExported(export.snapshot, export.occurrence)
                    LocalReminders.enqueue(activity)
                    activity.setResult(Activity.RESULT_OK)
                    onChanged()
                    notify("Exported events removed")
                } catch (e: Exception) {
                    notify("Nothing deleted: ${e.message}")
                }
            }.setNegativeButton("Keep", null).create().showWithDpadFocusHighlight()
    }

    private fun notify(message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }
}
