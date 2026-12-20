package com.walleye001.flipcal2

import android.content.ActivityNotFoundException
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope
import java.io.IOException

internal class IcsImportController(private val activity: AppCompatActivity, private val changed: () -> Unit) {
    private val openFile = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            activity.lifecycleScope.launch {
                try {
                    val contents = withContext(Dispatchers.IO) {
                        val stream = activity.contentResolver.openInputStream(uri)
                            ?: throw IOException("Could not open file")
                        stream.use { input ->
                            val output = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                require(output.size().toLong() + count <= MAX_CALENDAR_BYTES) { "Calendar file is too large" }
                                output.write(buffer, 0, count)
                            }
                            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(output.toByteArray())).toString()
                        }
                    }
                    chooseCalendar { calendar -> import(contents, calendar) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Toast.makeText(activity, "Import failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun file() {
        try {
            openFile.launch(arrayOf("text/calendar", "application/ics", "application/octet-stream", "*/*"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(activity, "No file manager is available", Toast.LENGTH_LONG).show()
        }
    }

    fun chooseCalendar(action: (LocalCalendar) -> Unit) {
        val calendars = LocalCalendarStore.get(activity).calendars()
        AlertDialog.Builder(activity).setTitle("Import into")
            .setItems(calendars.map { it.name }.toTypedArray()) { _, index -> action(calendars[index]) }
            .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun import(contents: String, calendar: LocalCalendar) {
        try {
            val events = IcsParser.importEvents(contents, calendar.id)
            AlertDialog.Builder(activity).setTitle("Import events?")
                .setMessage("Add ${events.size} event(s) to ${calendar.name}? Importing again creates copies.")
                .setPositiveButton("Import") { _, _ ->
                    try {
                        LocalCalendarStore.get(activity).importEvents(events)
                        LocalReminders.enqueue(activity)
                        changed()
                        Toast.makeText(activity, "Imported ${events.size} event(s)", Toast.LENGTH_LONG).show()
                    } catch (e: Exception) {
                        Toast.makeText(activity, "Import failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
        } catch (e: IllegalArgumentException) {
            Toast.makeText(activity, "Import failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}

internal const val MAX_CALENDAR_BYTES = 2 * 1024 * 1024
