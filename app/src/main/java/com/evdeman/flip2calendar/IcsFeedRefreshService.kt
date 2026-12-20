package com.evdeman.flip2calendar

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import java.util.concurrent.TimeUnit

internal fun refreshEnabledFeeds(
    feeds: List<IcsFeed>,
    refresh: (IcsFeed) -> Unit,
    onFailure: (IcsFeed, Exception) -> Unit
) {
    for (feed in feeds.filter { it.enabled }) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        try {
            refresh(feed)
        } catch (e: Exception) {
            if (e is InterruptedException || Thread.currentThread().isInterrupted) throw InterruptedException()
            onFailure(feed, e)
        }
    }
}

internal fun refreshProvider(work: () -> Unit, onFailure: () -> Unit) {
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
    try {
        work()
    } catch (e: Exception) {
        if (e is InterruptedException || Thread.currentThread().isInterrupted) throw InterruptedException()
        onFailure()
    }
}

class IcsFeedRefreshService : JobService() {
    companion object {
        private const val JOB_ID = 73102
        private const val TAG = "IcsFeedRefresh"

        fun updateSchedule(context: Context, iCloudEnabled: Boolean? = null) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val minutes = CalendarSettings.syncMinutes(context)
            if (minutes !in CalendarSettings.syncIntervals) {
                Log.e(TAG, "Invalid feed refresh interval: $minutes")
                return
            }
            val googleEnabled = GoogleSettings.enabled(context) && GoogleSettings.connected(context)
            val selectedICloud = iCloudEnabled ?: try {
                ICloudAccount.get(context).state()?.selected != null
            } catch (_: Exception) {
                // Keep the job until account state can be checked again.
                true
            }
            if (minutes == 0 || (IcsFeedRepository(context).feeds().none { it.enabled } && !googleEnabled && !selectedICloud)) {
                scheduler.cancel(JOB_ID)
            } else if (scheduler.getPendingJob(JOB_ID)?.intervalMillis != TimeUnit.MINUTES.toMillis(minutes.toLong())) {
                val job = JobInfo.Builder(JOB_ID, ComponentName(context, IcsFeedRefreshService::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(TimeUnit.MINUTES.toMillis(minutes.toLong()))
                    .setPersisted(true)
                    .build()
                if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                    Log.e(TAG, "Could not schedule periodic feed refresh")
                }
            }
        }
    }

    private class Run(val params: JobParameters) {
        var stopped = false
        lateinit var thread: Thread
    }

    private val lock = Any()
    private var currentRun: Run? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val run = Run(params)
        run.thread = Thread {
            try {
                refreshProvider({
                    val repository = IcsFeedRepository(applicationContext)
                    refreshEnabledFeeds(repository.feeds(), {
                        repository.refresh(it)
                        IcsFeedReminderScheduler.rescheduleFeed(applicationContext, it.id)
                    }) { feed, error ->
                        Log.w(TAG, "Feed ${feed.id} refresh failed", error)
                    }
                }) { Log.w(TAG, "Feed refresh failed") }
                refreshProvider({
                    if (GoogleSettings.enabled(applicationContext) && GoogleSettings.connected(applicationContext)) {
                        val today = java.time.LocalDate.now()
                        val result = GoogleCalendarRepository(applicationContext)
                            .refresh(today.minusDays(30), today.plusDays(60), true)
                        if (result.failures.isNotEmpty()) Log.w(TAG, "Google calendar failures: ${result.failures.joinToString()}")
                        GoogleReminders.reschedule(applicationContext)
                    }
                }) { Log.w(TAG, "Google refresh failed") }
                refreshProvider({
                    val account = ICloudAccount.get(applicationContext)
                    if (account.state()?.selected != null) {
                        account.sync()
                        account.refreshDisplayCache(notifyAfterSync = true)
                    }
                }) { Log.w(TAG, "iCloud refresh failed") }
            } catch (e: InterruptedException) {
                Log.i(TAG, "Feed refresh stopped")
            } catch (e: Exception) {
                Log.e(TAG, "Feed refresh failed", e)
            } finally {
                synchronized(lock) {
                    if (!run.stopped) jobFinished(run.params, false)
                    if (currentRun === run) currentRun = null
                }
            }
        }
        synchronized(lock) {
            currentRun = run
            run.thread.start()
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        synchronized(lock) {
            currentRun?.let {
                it.stopped = true
                it.thread.interrupt()
            }
        }
        return true
    }
}
