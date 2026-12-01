package com.mindurset.app.data.reminder

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.mindurset.app.di.ReminderWorkerEntryPoint
import com.mindurset.app.domain.usecase.EvaluateReminderDelivery
import com.mindurset.app.domain.usecase.ReminderDeliveryDecision
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import java.time.ZoneId

/**
 * Periodic worker that posts at most one generic check-in reminder per day outside quiet hours.
 * Quiet hours are enforced through [EvaluateReminderDelivery] -> `IsQuietHour`, never retried or
 * shifted into the morning when skipped.
 */
class DailyReminderWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val prefs =
            EntryPointAccessors.fromApplication(
                applicationContext,
                ReminderWorkerEntryPoint::class.java,
            ).preferencesStore()

        val decision =
            EvaluateReminderDelivery.evaluate(
                reminderEnabled = prefs.reminderEnabled.first(),
                quietStartHour = prefs.quietStartHour.first(),
                quietEndHour = prefs.quietEndHour.first(),
                lastSentEpochDay = prefs.lastReminderEpochDay.first(),
                nowMillis = System.currentTimeMillis(),
                zoneId = ZoneId.systemDefault(),
            )

        if (decision is ReminderDeliveryDecision.Deliver) {
            if (ReminderNotifier.showDailyReminder(applicationContext)) {
                prefs.setLastReminderEpochDay(decision.epochDay)
            }
        }
        return Result.success()
    }
}
