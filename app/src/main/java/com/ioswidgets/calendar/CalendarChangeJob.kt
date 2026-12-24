package com.ioswidgets.calendar

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.CalendarContract

/** Wakes up when calendar data changes, so synced edits reach the widgets within seconds. */
class CalendarChangeJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        // Content triggers fire once; the refresh schedules the next one.
        Widgets.refresh(this) { jobFinished(params, false) }
        return true
    }

    /** The refresh has already scheduled a replacement, or the next update will. */
    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1

        fun schedule(context: Context) {
            val trigger = JobInfo.TriggerContentUri(
                CalendarContract.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS,
            )
            val job = JobInfo.Builder(ID, ComponentName(context, CalendarChangeJob::class.java))
                .addTriggerContentUri(trigger)
                .setTriggerContentUpdateDelay(1_000)
                .setTriggerContentMaxDelay(10_000)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(ID)
    }
}
