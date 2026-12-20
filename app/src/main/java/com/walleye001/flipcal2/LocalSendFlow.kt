package com.walleye001.flipcal2

import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.security.GeneralSecurityException

internal class LocalSendFlow(private val activity: AppCompatActivity) {
    fun send(contents: String, filename: String, onSent: () -> Unit) {
        AlertDialog.Builder(activity).setTitle("LocalSend")
            .setItems(arrayOf("Find nearby devices", "Enter receiver IP")) { _, index ->
                if (index == 0) search(contents, filename, onSent) else askAddress(contents, filename, onSent)
            }
            .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun search(contents: String, filename: String, onSent: () -> Unit) {
        lateinit var job: Job
        val dialog = AlertDialog.Builder(activity).setTitle("Searching")
            .setMessage("Use the same Wi-Fi. On the other device, open LocalSend's Send tab and tap refresh now.")
            .setNegativeButton("Cancel") { _, _ -> job.cancel() }.create()
        job = activity.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                val peers = discoverLocalSend(activity)
                dialog.dismiss()
                if (peers.isEmpty()) {
                    AlertDialog.Builder(activity).setTitle("No devices found")
                        .setMessage("On the other device, open LocalSend's Send tab and tap refresh during the search. You can also enter its IP. Encryption must be enabled.")
                        .setPositiveButton("Try again") { _, _ -> search(contents, filename, onSent) }
                        .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
                } else {
                    AlertDialog.Builder(activity).setTitle("Send to")
                        .setItems(peers.map { "${it.name} (${it.host})" }.toTypedArray()) { _, index ->
                            confirm(peers[index], contents, filename, onSent)
                        }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
                }
            } catch (e: IOException) {
                dialog.dismiss()
                error("Search failed: ${e.message}")
            } catch (e: SecurityException) {
                dialog.dismiss()
                error("Wi-Fi discovery unavailable: ${e.message}")
            } finally {
                dialog.dismiss()
            }
        }
        dialog.setOnCancelListener { job.cancel() }
        dialog.showWithDpadFocusHighlight()
        job.start()
    }

    private fun askAddress(contents: String, filename: String, onSent: () -> Unit) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            hint = "IP address or IP:port"
        }
        AlertDialog.Builder(activity).setTitle("Receiver IP").setView(input)
            .setPositiveButton("Find") { _, _ ->
                val address = input.text.toString()
                lateinit var job: Job
                val dialog = AlertDialog.Builder(activity).setTitle("Connecting")
                    .setMessage("Checking the receiving device.")
                    .setNegativeButton("Cancel") { _, _ -> job.cancel() }.create()
                job = activity.lifecycleScope.launch(start = CoroutineStart.LAZY) {
                    try {
                        val peer = withContext(Dispatchers.IO) { localSendAtAddress(address, localSendIdentity()) }
                        dialog.dismiss()
                        confirm(peer, contents, filename, onSent)
                    } catch (e: IOException) {
                        error("Could not find receiver: ${e.message}")
                    } catch (e: GeneralSecurityException) {
                        error("LocalSend security error: ${e.message}")
                    } catch (e: JSONException) {
                        error("Invalid receiver response: ${e.message}")
                    } finally {
                        dialog.dismiss()
                    }
                }
                dialog.setOnCancelListener { job.cancel() }
                dialog.showWithDpadFocusHighlight()
                job.start()
            }
            .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun confirm(peer: LocalSendPeer, contents: String, filename: String, onSent: () -> Unit) {
        AlertDialog.Builder(activity).setTitle("Verify receiver")
            .setMessage("${peer.name}\n${peer.host}\n\nCheck that the name and IP match LocalSend on the receiving device. Discovery is not authenticated.\n\nCertificate:\n${peer.fingerprint}")
            .setPositiveButton("Send") { _, _ -> transfer(peer, contents, filename, null, onSent) }
            .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun transfer(peer: LocalSendPeer, contents: String, filename: String, pin: String?, onSent: () -> Unit) {
        lateinit var job: Job
        val dialog = AlertDialog.Builder(activity).setTitle("Sending")
            .setMessage("Accept the file on the receiving device.")
            .setNegativeButton("Cancel") { _, _ -> job.cancel() }.create()
        job = activity.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                withContext(Dispatchers.IO) {
                    val identity = localSendIdentity()
                    LocalSendClient(peer, identity).send(contents.toByteArray(Charsets.UTF_8), pin, filename)
                }
                dialog.dismiss()
                onSent()
            } catch (e: LocalSendPinRequired) {
                dialog.dismiss()
                askPin(peer, contents, filename, onSent, pin != null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                error("LocalSend failed: ${e.message}")
            } catch (e: GeneralSecurityException) {
                error("LocalSend security error: ${e.message}")
            } catch (e: JSONException) {
                error("Invalid receiver response: ${e.message}")
            } finally {
                dialog.dismiss()
            }
        }
        dialog.setOnCancelListener { job.cancel() }
        dialog.showWithDpadFocusHighlight()
        job.start()
    }

    private fun askPin(peer: LocalSendPeer, contents: String, filename: String, onSent: () -> Unit, retry: Boolean) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Receiver PIN"
        }
        AlertDialog.Builder(activity).setTitle(if (retry) "Incorrect PIN" else "Enter LocalSend PIN").setView(input)
            .setPositiveButton("Send") { _, _ -> transfer(peer, contents, filename, input.text.toString(), onSent) }
            .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun error(message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }
}
