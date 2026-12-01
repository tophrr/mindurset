package com.mindurset.app.seed

import android.content.Context
import android.util.Log
import com.mindurset.app.di.SeedEntryPoint
import dagger.hilt.android.EntryPointAccessors
import java.time.ZoneId

/** Writes the synthetic thirty-day history into the signed-in account. Shared by the debug
 * broadcast receiver and the demo build's start-up hook. */
object DemoSeeder {
    const val TAG = "DemoSeed"

    suspend fun seed(context: Context, anchorMillis: Long): Boolean {
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, SeedEntryPoint::class.java)
        val userId = deps.sessionStore().current()?.userId
        if (userId.isNullOrBlank()) {
            Log.w(TAG, "ignored: no signed-in user to seed")
            return false
        }
        val plan = DemoSeed.build(userId = userId, anchorMillis = anchorMillis, zone = ZoneId.systemDefault())

        plan.checkIns.forEach { deps.checkInRepository().insert(it) }
        plan.journals.forEach { deps.journalRepository().upsert(it) }
        plan.sessions.forEach { deps.sessionRepository().save(it) }
        plan.messages.forEach { deps.sessionRepository().appendMessage(it) }
        plan.summaries.forEach { deps.sessionSummaryRepository().saveAndTrim(it, anchorMillis) }
        plan.actions.forEach { deps.microActionRepository().add(it) }
        plan.safetyEvents.forEach { deps.safetyRepository().record(it) }
        deps.onboardingBaselineRepository().save(plan.baseline)

        deps.preferencesStore().setMemoryEnabled(true)
        deps.preferencesStore().setReminderEnabled(true)
        deps.preferencesStore().setReminderHour(19)
        deps.preferencesStore().setQuietStartHour(22)
        deps.preferencesStore().setQuietEndHour(7)
        deps.reminderScheduler().scheduleDaily(19, 0)

        Log.i(
            TAG,
            "seeded: ${plan.checkIns.size} check-ins, ${plan.journals.size} journals, " +
                "${plan.sessions.size} sessions, ${plan.summaries.size} summaries, " +
                "${plan.actions.size} actions, ${plan.safetyEvents.size} safety events",
        )
        return true
    }
}
