package com.walleye001.flipcal2

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException
import kotlin.coroutines.resume

internal class LocalSendReceiveFlow(private val activity: AppCompatActivity, private val changed: () -> Unit = {}) {
    fun receive(calendar: LocalCalendar) {
        receiveFile(LocalSendFileType.CALENDAR,
            "Open LocalSend on the other device and send one .ics file to flipcal2 on the same Wi-Fi.",
            "Accept calendar?", "Import into ${calendar.name}? Only accept files you trust.",
            "Calendar imported",
            { bytes ->
                val decoder = Charsets.UTF_8.newDecoder()
                val contents = try {
                    decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                } catch (e: java.nio.charset.CharacterCodingException) {
                    throw IllegalArgumentException("Invalid UTF-8 calendar", e)
                }
                val events = IcsParser.importEvents(contents, calendar.id)
                try {
                    LocalCalendarStore.get(activity).importEvents(events)
                } catch (e: android.database.SQLException) {
                    throw IllegalArgumentException("Could not save calendar events", e)
                }
                LocalReminders.enqueue(activity)
            }, { changed() })
    }

    fun receiveGoogleCredentials(onReceived: (GoogleCredentials) -> Unit) {
        receiveFile(LocalSendFileType.GOOGLE_CREDENTIALS,
            "Open LocalSend on the other device and send your Google OAuth .json file to flipcal2 on the same Wi-Fi.",
            "Accept credentials?", "Fill the Google setup fields? Only accept files you trust.",
            "Credentials loaded; review and save when ready.",
            ::parseGoogleCredentials, onReceived)
    }

    private fun <T : Any> receiveFile(
        fileType: LocalSendFileType,
        waitingMessage: String,
        confirmTitle: String,
        confirmMessage: String,
        successMessage: String,
        read: suspend (ByteArray) -> T,
        onReceived: (T) -> Unit
    ) {
        lateinit var job: Job
        val waiting = AlertDialog.Builder(activity).setTitle("Receive LocalSend")
            .setMessage(waitingMessage)
            .setNegativeButton("Cancel") { _, _ -> job.cancel() }.create()
        job = activity.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = withContext(Dispatchers.IO) {
                    var received: T? = null
                    val receiver = LocalSendReceiver(localSendIdentity(), { name, ip, filename ->
                        withContext(Dispatchers.Main) {
                            suspendCancellableCoroutine { continuation ->
                                val dialog = AlertDialog.Builder(activity).setTitle(confirmTitle)
                                    .setMessage("$name ($ip)\n$filename\n\n$confirmMessage")
                                    .setPositiveButton("Accept") { _, _ -> if (continuation.isActive) continuation.resume(true) }
                                    .setNegativeButton("Reject") { _, _ -> if (continuation.isActive) continuation.resume(false) }
                                    .setOnCancelListener { if (continuation.isActive) continuation.resume(false) }.create()
                                continuation.invokeOnCancellation { activity.runOnUiThread { dialog.dismiss() } }
                                dialog.showWithDpadFocusHighlight()
                            }
                        }
                    }, { bytes -> received = read(bytes) }, fileType = fileType)
                    receiver.run()
                    checkNotNull(received) { "No file was received" }
                }
                waiting.dismiss()
                onReceived(result)
                Toast.makeText(activity, successMessage, Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Toast.makeText(activity, "Receive failed: ${e.message}", Toast.LENGTH_LONG).show()
            } catch (e: GeneralSecurityException) {
                Toast.makeText(activity, "LocalSend security error: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                waiting.dismiss()
            }
        }
        waiting.setOnCancelListener { job.cancel() }
        waiting.showWithDpadFocusHighlight()
        job.start()
    }
}
