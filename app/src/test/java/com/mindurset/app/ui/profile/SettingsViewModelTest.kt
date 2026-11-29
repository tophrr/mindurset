package com.mindurset.app.ui.profile

import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.ReminderScheduler
import com.mindurset.app.domain.usecase.IsQuietHour
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsViewModelTest {
    @Test
    fun `memoryEnabled defaults to true and updates when toggled`() {
        val prefs = FakeSettingsPreferencesStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val vm = SettingsViewModel(prefs, externalScope = scope)
        val collector = scope.launch { vm.uiState.collect {} }

        assertFalse(vm.uiState.value.loading)
        assertTrue(vm.uiState.value.memoryEnabled)

        vm.setMemoryEnabled(false)
        assertFalse(vm.uiState.value.memoryEnabled)

        vm.setMemoryEnabled(true)
        assertTrue(vm.uiState.value.memoryEnabled)

        collector.cancel()
        scope.cancel()
    }

    @Test
    fun `setLanguage persists normalized choice and invokes callback`() {
        val prefs = FakeSettingsPreferencesStore(initialLanguage = "system")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val vm = SettingsViewModel(prefs, externalScope = scope)
        val collector = scope.launch { vm.uiState.collect {} }

        assertEquals("system", vm.uiState.value.language)

        var persistedCalls = 0
        vm.setLanguage("id") { persistedCalls += 1 }
        assertEquals("id", vm.uiState.value.language)
        assertEquals(1, persistedCalls)

        vm.setLanguage("en") { persistedCalls += 1 }
        assertEquals("en", vm.uiState.value.language)
        assertEquals(2, persistedCalls)

        vm.setLanguage("fr") { persistedCalls += 1 }
        assertEquals("system", vm.uiState.value.language)
        assertEquals(3, persistedCalls)

        collector.cancel()
        scope.cancel()
    }

    @Test
    fun `turning reminder off calls cancel on the scheduler`() {
        val prefs = FakeSettingsPreferencesStore(initialReminderEnabled = true)
        val scheduler = FakeReminderScheduler()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val vm = SettingsViewModel(prefs, reminderScheduler = scheduler, externalScope = scope)
        val collector = scope.launch { vm.uiState.collect {} }

        assertTrue(vm.uiState.value.reminderEnabled)

        vm.onReminderToggleRequested(enabled = false, hasPermission = true)

        assertFalse(vm.uiState.value.reminderEnabled)
        assertEquals(1, scheduler.cancelCalls)
        assertTrue(scheduler.scheduledTimes.isEmpty())

        collector.cancel()
        scope.cancel()
    }

    @Test
    fun `enabling reminder with permission granted schedules daily reminder`() {
        val prefs = FakeSettingsPreferencesStore(initialReminderHour = 8, initialReminderMinute = 45)
        val scheduler = FakeReminderScheduler()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val vm = SettingsViewModel(prefs, reminderScheduler = scheduler, externalScope = scope)
        val collector = scope.launch { vm.uiState.collect {} }

        vm.onReminderToggleRequested(enabled = true, hasPermission = true)

        assertTrue(vm.uiState.value.reminderEnabled)
        assertEquals(NotificationPermissionStatus.GRANTED, vm.uiState.value.permissionStatus)
        assertFalse(vm.uiState.value.showPermissionDeniedExplanation)
        assertEquals(listOf(8 to 45), scheduler.scheduledTimes)
        assertEquals(0, scheduler.cancelCalls)

        collector.cancel()
        scope.cancel()
    }

    @Test
    fun `permission denied leaves toggle off and explains why`() {
        val prefs = FakeSettingsPreferencesStore(initialReminderEnabled = false)
        val scheduler = FakeReminderScheduler()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val vm = SettingsViewModel(prefs, reminderScheduler = scheduler, externalScope = scope)
        val collector = scope.launch { vm.uiState.collect {} }

        vm.onNotificationPermissionResult(granted = false)

        assertFalse(vm.uiState.value.reminderEnabled)
        assertEquals(NotificationPermissionStatus.DENIED, vm.uiState.value.permissionStatus)
        assertTrue(vm.uiState.value.showPermissionDeniedExplanation)
        assertTrue(scheduler.scheduledTimes.isEmpty())
        assertEquals(1, scheduler.cancelCalls)

        collector.cancel()
        scope.cancel()
    }

    @Test
    fun `changing reminder time reschedules only when reminders are enabled`() {
        val prefs = FakeSettingsPreferencesStore(initialReminderEnabled = false)
        val scheduler = FakeReminderScheduler()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val vm = SettingsViewModel(prefs, reminderScheduler = scheduler, externalScope = scope)
        val collector = scope.launch { vm.uiState.collect {} }

        vm.setReminderTime(hour = 10, minute = 15)
        assertEquals(10, vm.uiState.value.reminderHour)
        assertEquals(15, vm.uiState.value.reminderMinute)
        assertTrue(scheduler.scheduledTimes.isEmpty())

        vm.onNotificationPermissionResult(granted = true)
        vm.setReminderTime(hour = 21, minute = 5)
        assertEquals(listOf(10 to 15, 21 to 5), scheduler.scheduledTimes)

        collector.cancel()
        scope.cancel()
    }

    @Test
    fun `editing quiet hours updates state and quiet-hours detection`() {
        val prefs = FakeSettingsPreferencesStore(initialReminderHour = 21)
        val scheduler = FakeReminderScheduler()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val vm = SettingsViewModel(prefs, reminderScheduler = scheduler, externalScope = scope)
        val collector = scope.launch { vm.uiState.collect {} }

        assertFalse(vm.uiState.value.isReminderInQuietHours)

        vm.setQuietStartHour(21)
        vm.setQuietEndHour(6)
        assertEquals(21, vm.uiState.value.quietStartHour)
        assertEquals(6, vm.uiState.value.quietEndHour)
        assertTrue(vm.uiState.value.isReminderInQuietHours)

        collector.cancel()
        scope.cancel()
    }
}

private class FakeReminderScheduler : ReminderScheduler {
    val scheduledTimes = mutableListOf<Pair<Int, Int>>()
    var cancelCalls = 0

    override fun scheduleDaily(hour: Int, minute: Int) {
        scheduledTimes += hour to minute
    }

    override fun cancel() {
        cancelCalls += 1
    }
}

private class FakeSettingsPreferencesStore(
    initialLanguage: String = "en",
    initialReminderEnabled: Boolean = false,
    initialReminderHour: Int = 19,
    initialReminderMinute: Int = 0,
) : PreferencesStore {
    private val _reminderEnabled = MutableStateFlow(initialReminderEnabled)
    private val _reminderHour = MutableStateFlow(initialReminderHour)
    private val _reminderMinute = MutableStateFlow(initialReminderMinute)
    private val _quietStartHour = MutableStateFlow(IsQuietHour.START_HOUR)
    private val _quietEndHour = MutableStateFlow(IsQuietHour.END_HOUR)
    private val _lastReminderEpochDay = MutableStateFlow<Long?>(null)
    private val _language = MutableStateFlow(initialLanguage)
    private val _theme = MutableStateFlow("system")
    private val _memoryEnabled = MutableStateFlow(true)
    private val _onboardingCompleted = MutableStateFlow(false)

    override val reminderEnabled: Flow<Boolean> = _reminderEnabled
    override val reminderHour: Flow<Int> = _reminderHour
    override val reminderMinute: Flow<Int> = _reminderMinute
    override val quietStartHour: Flow<Int> = _quietStartHour
    override val quietEndHour: Flow<Int> = _quietEndHour
    override val lastReminderEpochDay: Flow<Long?> = _lastReminderEpochDay
    override val language: Flow<String> = _language
    override val theme: Flow<String> = _theme
    override val memoryEnabled: Flow<Boolean> = _memoryEnabled
    override val onboardingCompleted: Flow<Boolean> = _onboardingCompleted

    override fun memoryNote(userId: String): Flow<String> = MutableStateFlow("")

    override suspend fun setReminderEnabled(enabled: Boolean) {
        _reminderEnabled.value = enabled
    }

    override suspend fun setReminderHour(hour: Int) {
        _reminderHour.value = hour
    }

    override suspend fun setReminderMinute(minute: Int) {
        _reminderMinute.value = minute
    }

    override suspend fun setQuietStartHour(hour: Int) {
        _quietStartHour.value = hour
    }

    override suspend fun setQuietEndHour(hour: Int) {
        _quietEndHour.value = hour
    }

    override suspend fun setLastReminderEpochDay(epochDay: Long) {
        _lastReminderEpochDay.value = epochDay
    }

    override suspend fun setLanguage(language: String) {
        _language.value = language
    }

    override suspend fun setTheme(theme: String) {
        _theme.value = theme
    }

    override suspend fun setMemoryEnabled(enabled: Boolean) {
        _memoryEnabled.value = enabled
    }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        _onboardingCompleted.value = completed
    }

    override suspend fun setMemoryNote(userId: String, note: String) = Unit
}
