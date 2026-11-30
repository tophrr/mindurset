package com.mindurset.app.seed

import android.util.Log
import com.mindurset.app.di.AppContainer
import java.time.ZoneId

/** Writes the synthetic thirty-day history into the signed-in account. Shared by the debug
 * broadcast receiver and the demo build's start-up hook. */
object DemoSeeder {
    const val TAG = "DemoSeed"

    suspend fun seed(container: AppContainer, anchorMillis: Long): Boolean {
        val userId = container.sessionStore.current()?.userId
        if (userId.isNullOrBlank()) {
            Log.w(TAG, "ignored: no signed-in user to seed")
            return false
        }
        val plan = DemoSeed.build(userId = userId, anchorMillis = anchorMillis, zone = ZoneId.systemDefault())

        plan.checkIns.forEach { container.checkInRepository.insert(it) }
        plan.journals.forEach { container.journalRepository.upsert(it) }
        plan.sessions.forEach { container.sessionRepository.save(it) }
        plan.messages.forEach { container.sessionRepository.appendMessage(it) }
        plan.summaries.forEach { container.sessionSummaryRepository.saveAndTrim(it, anchorMillis) }
        plan.actions.forEach { container.microActionRepository.add(it) }
        plan.safetyEvents.forEach { container.safetyRepository.record(it) }
        container.onboardingBaselineRepository.save(plan.baseline)

        container.preferencesStore.setMemoryEnabled(true)
        container.preferencesStore.setReminderEnabled(true)
        container.preferencesStore.setReminderHour(19)
        container.preferencesStore.setQuietStartHour(22)
        container.preferencesStore.setQuietEndHour(7)
        container.reminderScheduler.scheduleDaily(19, 0)

        Log.i(
            TAG,
            "seeded: ${plan.checkIns.size} check-ins, ${plan.journals.size} journals, " +
                "${plan.sessions.size} sessions, ${plan.summaries.size} summaries, " +
                "${plan.actions.size} actions, ${plan.safetyEvents.size} safety events",
        )
        return true
    }
}
