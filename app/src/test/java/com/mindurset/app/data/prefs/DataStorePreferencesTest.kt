package com.mindurset.app.data.prefs

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mindurset.app.domain.recommend.RecommendationChecks
import com.mindurset.app.domain.recommend.RecommendationIds
import com.mindurset.app.domain.usecase.IsQuietHour
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStorePreferencesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    /**
     * DataStore keeps a process-wide set of active files, and cancelling a scope releases its
     * entry asynchronously. Creating the next store before that happens throws, which is how this
     * test failed once on a loaded CI runner and never on a laptop. Joining the job closes the
     * window instead of hoping the scheduler is fast.
     */
    private suspend fun closeStore(scope: CoroutineScope) {
        scope.coroutineContext.job.cancelAndJoin()
    }

    @Test
    fun `language defaults to system when unset`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = tempFolder.newFile("default_lang.preferences_pb")
            val ds = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            val prefs = DataStorePreferences(ds)

            assertEquals("system", prefs.language.first())
        } finally {
            closeStore(scope)
        }
    }

    @Test
    fun `chosen language survives being written and read back across store reopen`() = runTest {
        val file = tempFolder.newFile("persisted_lang.preferences_pb")

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds1 = PreferenceDataStoreFactory.create(scope = scope1, produceFile = { file })
            val prefs1 = DataStorePreferences(ds1)
            prefs1.setLanguage("id")
            assertEquals("id", prefs1.language.first())
        } finally {
            closeStore(scope1)
        }

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds2 = PreferenceDataStoreFactory.create(scope = scope2, produceFile = { file })
            val prefs2 = DataStorePreferences(ds2)
            assertEquals("id", prefs2.language.first())

            prefs2.setLanguage("en")
            assertEquals("en", prefs2.language.first())
        } finally {
            closeStore(scope2)
        }

        val scope3 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds3 = PreferenceDataStoreFactory.create(scope = scope3, produceFile = { file })
            val prefs3 = DataStorePreferences(ds3)
            assertEquals("en", prefs3.language.first())

            prefs3.setLanguage("system")
            assertEquals("system", prefs3.language.first())
        } finally {
            closeStore(scope3)
        }
    }

    @Test
    fun `unsupported language tag falls back to system on write and read`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = tempFolder.newFile("unsupported_lang.preferences_pb")
            val ds = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            val prefs = DataStorePreferences(ds)

            prefs.setLanguage("fr")
            assertEquals("system", prefs.language.first())

            ds.edit { it[stringPreferencesKey("language")] = "xx-YY" }
            assertEquals("system", prefs.language.first())
        } finally {
            closeStore(scope)
        }
    }

    @Test
    fun `reminder schedule and quiet hours default and persist cleanly`() = runTest {
        val file = tempFolder.newFile("reminder_prefs.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            val prefs = DataStorePreferences(ds)

            assertEquals(false, prefs.reminderEnabled.first())
            assertEquals(19, prefs.reminderHour.first())
            assertEquals(0, prefs.reminderMinute.first())
            assertEquals(IsQuietHour.START_HOUR, prefs.quietStartHour.first())
            assertEquals(IsQuietHour.END_HOUR, prefs.quietEndHour.first())
            assertEquals(null, prefs.lastReminderEpochDay.first())

            prefs.setReminderEnabled(true)
            prefs.setReminderHour(8)
            prefs.setReminderMinute(45)
            prefs.setQuietStartHour(21)
            prefs.setQuietEndHour(6)
            prefs.setLastReminderEpochDay(20_786L)

            assertEquals(true, prefs.reminderEnabled.first())
            assertEquals(8, prefs.reminderHour.first())
            assertEquals(45, prefs.reminderMinute.first())
            assertEquals(21, prefs.quietStartHour.first())
            assertEquals(6, prefs.quietEndHour.first())
            assertEquals(20_786L, prefs.lastReminderEpochDay.first())
        } finally {
            closeStore(scope)
        }
    }

    @Test
    fun `recommendation ticks persist for the day and reset on the next day`() = runTest {
        val file = tempFolder.newFile("recommend_checks.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            val prefs = DataStorePreferences(ds)

            assertEquals(RecommendationChecks.EMPTY, prefs.recommendationChecks().first())

            prefs.toggleRecommendationCheck(20_000L, RecommendationIds.READ_ONE_CHAPTER)
            prefs.toggleRecommendationCheck(20_000L, RecommendationIds.COOK_A_RECIPE)
            assertEquals(
                setOf(RecommendationIds.READ_ONE_CHAPTER, RecommendationIds.COOK_A_RECIPE),
                prefs.recommendationChecks().first().checkedOn(20_000L),
            )

            // A new day reads as unchecked even though the store still holds yesterday's row.
            assertEquals(emptySet<String>(), prefs.recommendationChecks().first().checkedOn(20_001L))

            prefs.toggleRecommendationCheck(20_001L, RecommendationIds.MEDITATE_AND_GRATITUDE)
            val today = prefs.recommendationChecks().first()
            assertEquals(20_001L, today.epochDay)
            assertEquals(setOf(RecommendationIds.MEDITATE_AND_GRATITUDE), today.checkedOn(20_001L))
        } finally {
            closeStore(scope)
        }
    }
}
