package com.mindurset.app.data.reminder

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.mindurset.app.domain.repository.ReminderScheduler
import com.mindurset.app.domain.usecase.ReminderSchedule
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Schedules the daily check-in reminder with WorkManager using [ReminderSchedule] to align the
 * first occurrence with the chosen wall-clock time. Cancelling removes the unique work so nothing
 * runs or survives a reboot when reminders are off.
 */
class WorkManagerReminderScheduler(
    private val context: Context,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val zoneId: () -> ZoneId = ZoneId::systemDefault,
) : ReminderScheduler {
    override fun scheduleDaily(hour: Int, minute: Int) {
        val delayMillis =
            ReminderSchedule.initialDelayMillis(
                nowMillis = nowMillis(),
                hour = hour,
                minute = minute,
                zoneId = zoneId(),
            )
        val request =
            PeriodicWorkRequestBuilder<DailyReminderWorker>(
                ReminderSchedule.REPEAT_INTERVAL_HOURS,
                TimeUnit.HOURS,
            ).setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            request,
        )
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
    }

    companion object {
        const val UNIQUE_WORK_NAME = "mindurset_daily_reminder"
    }
}
