package com.mindurset.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.data.prefs.AppLocale
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.ReminderScheduler
import com.mindurset.app.domain.usecase.IsQuietHour
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class NotificationPermissionStatus {
    GRANTED,
    NOT_GRANTED,
    DENIED,
}

data class SettingsUiState(
    val loading: Boolean = true,
    val reminderEnabled: Boolean = false,
    val reminderHour: Int = 19,
    val reminderMinute: Int = 0,
    val quietStartHour: Int = IsQuietHour.START_HOUR,
    val quietEndHour: Int = IsQuietHour.END_HOUR,
    val permissionStatus: NotificationPermissionStatus = NotificationPermissionStatus.GRANTED,
    val showPermissionDeniedExplanation: Boolean = false,
    val language: String = AppLocale.SYSTEM,
    val theme: String = "system",
    val memoryEnabled: Boolean = true,
) {
    val isReminderInQuietHours: Boolean
        get() = IsQuietHour.isQuiet(reminderHour, quietStartHour, quietEndHour)
}

private data class ReminderSettingsSnapshot(
    val enabled: Boolean,
    val hour: Int,
    val minute: Int,
    val quietStartHour: Int,
    val quietEndHour: Int,
)

private data class GeneralSettingsSnapshot(val language: String, val theme: String, val memoryEnabled: Boolean)

private data class PermissionUiState(
    val status: NotificationPermissionStatus = NotificationPermissionStatus.GRANTED,
    val showDeniedExplanation: Boolean = false,
)

object NoOpReminderScheduler : ReminderScheduler {
    override fun scheduleDaily(hour: Int, minute: Int) = Unit

    override fun cancel() = Unit
}

/**
 * Settings are read and written straight through the DataStore-backed
 * [PreferencesStore] and scheduled via [ReminderScheduler]; there are no
 * local-only switches here.
 */
@HiltViewModel
class SettingsViewModel
@Inject
constructor(
    private val preferencesStore: PreferencesStore,
    private val reminderScheduler: ReminderScheduler = NoOpReminderScheduler,
    externalScope: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = externalScope ?: viewModelScope
    private val permissionState = MutableStateFlow(PermissionUiState())

    private val reminderPrefs =
        combine(
            preferencesStore.reminderEnabled,
            preferencesStore.reminderHour,
            preferencesStore.reminderMinute,
            preferencesStore.quietStartHour,
            preferencesStore.quietEndHour,
        ) { enabled, hour, minute, quietStart, quietEnd ->
            ReminderSettingsSnapshot(
                enabled = enabled,
                hour = hour,
                minute = minute,
                quietStartHour = quietStart,
                quietEndHour = quietEnd,
            )
        }

    private val generalPrefs =
        combine(
            preferencesStore.language,
            preferencesStore.theme,
            preferencesStore.memoryEnabled,
        ) { language, theme, memoryEnabled ->
            GeneralSettingsSnapshot(
                language = AppLocale.normalizeStoredLanguage(language),
                theme = theme,
                memoryEnabled = memoryEnabled,
            )
        }

    val uiState: StateFlow<SettingsUiState> =
        combine(
            reminderPrefs,
            generalPrefs,
            permissionState,
        ) { reminder, general, permission ->
            SettingsUiState(
                loading = false,
                reminderEnabled = reminder.enabled,
                reminderHour = reminder.hour,
                reminderMinute = reminder.minute,
                quietStartHour = reminder.quietStartHour,
                quietEndHour = reminder.quietEndHour,
                permissionStatus = permission.status,
                showPermissionDeniedExplanation = permission.showDeniedExplanation,
                language = general.language,
                theme = general.theme,
                memoryEnabled = general.memoryEnabled,
            )
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), SettingsUiState(loading = true))

    fun setReminderEnabled(enabled: Boolean) {
        onReminderToggleRequested(enabled = enabled, hasPermission = true)
    }

    fun onReminderToggleRequested(enabled: Boolean, hasPermission: Boolean) {
        scope.launch {
            if (!enabled) {
                preferencesStore.setReminderEnabled(false)
                reminderScheduler.cancel()
                permissionState.update { it.copy(showDeniedExplanation = false) }
            } else if (hasPermission) {
                permissionState.value = PermissionUiState(
                    status = NotificationPermissionStatus.GRANTED,
                    showDeniedExplanation = false,
                )
                preferencesStore.setReminderEnabled(true)
                val hour = preferencesStore.reminderHour.first()
                val minute = preferencesStore.reminderMinute.first()
                reminderScheduler.scheduleDaily(hour, minute)
            } else {
                permissionState.value = PermissionUiState(
                    status = NotificationPermissionStatus.DENIED,
                    showDeniedExplanation = true,
                )
                preferencesStore.setReminderEnabled(false)
                reminderScheduler.cancel()
            }
        }
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        onReminderToggleRequested(enabled = true, hasPermission = granted)
    }

    fun syncPermissionStatus(granted: Boolean) {
        scope.launch {
            if (granted) {
                permissionState.value = PermissionUiState(
                    status = NotificationPermissionStatus.GRANTED,
                    showDeniedExplanation = false,
                )
            } else {
                val wasEnabled = preferencesStore.reminderEnabled.first()
                if (wasEnabled) {
                    preferencesStore.setReminderEnabled(false)
                    reminderScheduler.cancel()
                }
                permissionState.update { current ->
                    val status =
                        if (wasEnabled || current.status == NotificationPermissionStatus.DENIED) {
                            NotificationPermissionStatus.DENIED
                        } else {
                            NotificationPermissionStatus.NOT_GRANTED
                        }
                    PermissionUiState(
                        status = status,
                        showDeniedExplanation = wasEnabled || current.showDeniedExplanation,
                    )
                }
            }
        }
    }

    fun setReminderHour(hour: Int) {
        scope.launch {
            val minute = preferencesStore.reminderMinute.first()
            updateReminderTime(hour, minute)
        }
    }

    fun setReminderTime(hour: Int, minute: Int) {
        scope.launch {
            updateReminderTime(hour, minute)
        }
    }

    private suspend fun updateReminderTime(hour: Int, minute: Int) {
        val cleanHour = hour.coerceIn(0, 23)
        val cleanMinute = minute.coerceIn(0, 59)
        preferencesStore.setReminderHour(cleanHour)
        preferencesStore.setReminderMinute(cleanMinute)
        if (preferencesStore.reminderEnabled.first()) {
            reminderScheduler.scheduleDaily(cleanHour, cleanMinute)
        }
    }

    fun setQuietStartHour(hour: Int) {
        scope.launch { preferencesStore.setQuietStartHour(hour.coerceIn(0, 23)) }
    }

    fun setQuietEndHour(hour: Int) {
        scope.launch { preferencesStore.setQuietEndHour(hour.coerceIn(0, 23)) }
    }

    fun setLanguage(language: String, onPersisted: () -> Unit = {}) {
        val normalized = AppLocale.normalizeStoredLanguage(language)
        scope.launch {
            preferencesStore.setLanguage(normalized)
            onPersisted()
        }
    }

    fun setMemoryEnabled(enabled: Boolean) {
        scope.launch { preferencesStore.setMemoryEnabled(enabled) }
    }
}
