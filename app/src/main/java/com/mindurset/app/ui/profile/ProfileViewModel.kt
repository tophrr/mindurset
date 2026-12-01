package com.mindurset.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.domain.auth.AuthErrorCode
import com.mindurset.app.domain.auth.AuthResult
import com.mindurset.app.domain.auth.FirebaseIdentityMapper
import com.mindurset.app.domain.auth.ValidateCredentials
import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.repository.AuthRepository
import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.EffortCompletions
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.ProfileRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.usecase.BuildMoodInsights
import com.mindurset.app.domain.usecase.MoodInsights
import com.mindurset.app.ui.auth.AuthErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

enum class ProfileAccountNotice {
    UPGRADED,
    VERIFICATION_SENT,
    STILL_UNVERIFIED,
    RESET_SENT,
}

data class AccountSectionState(
    val busy: Boolean = false,
    val errorKey: String? = null,
    val errorDetail: String? = null,
    val notice: ProfileAccountNotice? = null,
    val showLinkEmailDialog: Boolean = false,
    val linkEmail: String = "",
    val linkPassword: String = "",
    val linkConfirm: String = "",
    val linkEmailErrorKey: String? = null,
    val linkPasswordErrorKey: String? = null,
    val linkConfirmErrorKey: String? = null,
    val linkFormErrorKey: String? = null,
    val linkFormErrorDetail: String? = null,
)

/** Everything the profile screen shows, derived from the live session, Room and check-ins. */
data class ProfileUiState(
    val loading: Boolean = true,
    val signedOut: Boolean = false,
    val displayName: String = "",
    val email: String = "",
    val isAnonymous: Boolean = false,
    val emailVerified: Boolean = false,
    val isLocalFallback: Boolean = false,
    val joinedAt: Long? = null,
    val year: Int = 0,
    val monthValue: Int = 0,
    /** Day-of-month -> dominant emotion recorded that day, for the current month only. */
    val dayEmotions: Map<Int, Emotion> = emptyMap(),
    val weeklyTrend: MoodInsights = MoodInsights.empty(BuildMoodInsights.WEEKLY_WINDOW_DAYS),
    val breakdownWindowDays: Int = BuildMoodInsights.WEEKLY_WINDOW_DAYS,
    val breakdown: MoodInsights = MoodInsights.empty(BuildMoodInsights.WEEKLY_WINDOW_DAYS),
    /** Effort for each day of the visible month: check-ins, completed reframes, completed actions. */
    val dayEffort: Map<Int, Int> = emptyMap(),
    val account: AccountSectionState = AccountSectionState(),
)

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileViewModel
@Inject
constructor(
    private val profileRepository: ProfileRepository,
    private val authRepository: AuthRepository,
    private val sessionStore: SessionStore,
    private val preferencesStore: PreferencesStore,
    private val checkInRepository: CheckInRepository,
    private val effortCompletions: EffortCompletions,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {
    /** Flips to true once sign-out has actually completed, so the screen can navigate. */
    private val _loggedOut = MutableStateFlow(false)
    val loggedOut: StateFlow<Boolean> = _loggedOut.asStateFlow()

    private val selectedBreakdownWindow = MutableStateFlow(BuildMoodInsights.WEEKLY_WINDOW_DAYS)
    private val accountState = MutableStateFlow(AccountSectionState())

    private val today: LocalDate = Instant.ofEpochMilli(clock.millis()).atZone(clock.zone).toLocalDate()

    /** The month the calendar renders: the current local month, fixed for the VM's lifetime. */
    private val month: YearMonth = YearMonth.from(today)
    private val monthStartMillis: Long =
        month
            .atDay(1)
            .atStartOfDay(clock.zone)
            .toInstant()
            .toEpochMilli()
    private val thirtyDayStartMillis: Long =
        today
            .minusDays(BuildMoodInsights.MONTHLY_WINDOW_DAYS - 1L)
            .atStartOfDay(clock.zone)
            .toInstant()
            .toEpochMilli()
    private val observeSinceMillis: Long = minOf(monthStartMillis, thirtyDayStartMillis)

    val uiState: StateFlow<ProfileUiState> =
        sessionStore.session
            .flatMapLatest { session ->
                if (session == null) {
                    flowOf(ProfileUiState(loading = false, signedOut = true))
                } else {
                    combine(
                        profileRepository.observe(session.userId),
                        checkInRepository.observeRecent(session.userId, observeSinceMillis),
                        selectedBreakdownWindow,
                        accountState,
                        effortCompletions.observeCompletionTimestamps(session.userId, observeSinceMillis),
                    ) { profile, checkIns, windowDays, account, completions ->
                        ProfileUiState(
                            loading = false,
                            signedOut = false,
                            displayName =
                            profile?.displayName?.takeIf { it.isNotBlank() }
                                ?: session.displayName?.takeIf { it.isNotBlank() }
                                ?: session.email.substringBefore('@'),
                            email = session.email,
                            isAnonymous = session.isAnonymous,
                            emailVerified = session.emailVerified,
                            isLocalFallback = session.isLocalFallback,
                            joinedAt = profile?.joinedAt,
                            year = month.year,
                            monthValue = month.monthValue,
                            dayEmotions = dominantPerDay(checkIns, month),
                            weeklyTrend =
                            BuildMoodInsights.build(
                                checkIns = checkIns,
                                windowDays = BuildMoodInsights.WEEKLY_WINDOW_DAYS,
                                clock = clock,
                            ),
                            breakdownWindowDays = windowDays,
                            breakdown =
                            BuildMoodInsights.build(
                                checkIns = checkIns,
                                windowDays = windowDays,
                                clock = clock,
                            ),
                            dayEffort =
                            CalendarEffort.dayCounts(
                                timestamps =
                                checkIns.map { it.createdAt } +
                                    completions.first +
                                    completions.second,
                                month = month,
                                zoneId = clock.zone,
                            ),
                            account = account,
                        )
                    }
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileUiState(loading = true))

    init {
        // Guarantees a Room profile row for the signed-in account (e.g. after "skip"),
        // so the header never has to fall back to invented data.
        viewModelScope.launch {
            sessionStore.session.collect { session ->
                if (session != null) {
                    profileRepository.ensureProfile(session.userId, session.email)
                }
            }
        }
    }

    /** Switches the breakdown window between 7 and 30 days. */
    fun selectBreakdownWindow(days: Int) {
        if (days == BuildMoodInsights.WEEKLY_WINDOW_DAYS || days == BuildMoodInsights.MONTHLY_WINDOW_DAYS) {
            selectedBreakdownWindow.value = days
        }
    }

    fun openLinkEmailDialog() {
        accountState.update {
            it.copy(
                showLinkEmailDialog = true,
                linkEmailErrorKey = null,
                linkPasswordErrorKey = null,
                linkConfirmErrorKey = null,
                linkFormErrorKey = null,
                linkFormErrorDetail = null,
                errorKey = null,
                errorDetail = null,
                notice = null,
            )
        }
    }

    fun dismissLinkEmailDialog() {
        accountState.update { it.copy(showLinkEmailDialog = false) }
    }

    fun onLinkEmailChange(value: String) {
        accountState.update {
            it.copy(linkEmail = value, linkEmailErrorKey = null, linkFormErrorKey = null, linkFormErrorDetail = null)
        }
    }

    fun onLinkPasswordChange(value: String) {
        accountState.update {
            it.copy(
                linkPassword = value,
                linkPasswordErrorKey = null,
                linkConfirmErrorKey = null,
                linkFormErrorKey = null,
                linkFormErrorDetail = null,
            )
        }
    }

    fun onLinkConfirmChange(value: String) {
        accountState.update {
            it.copy(
                linkConfirm = value,
                linkConfirmErrorKey = null,
                linkFormErrorKey = null,
                linkFormErrorDetail = null,
            )
        }
    }

    fun submitEmailUpgrade() {
        val current = accountState.value
        if (current.busy) return
        val validation = ValidateCredentials.forRegister(current.linkEmail, current.linkPassword, current.linkConfirm)
        if (!validation.isValid) {
            accountState.update {
                it.copy(
                    linkEmailErrorKey = validation.errors[ValidateCredentials.Field.EMAIL],
                    linkPasswordErrorKey = validation.errors[ValidateCredentials.Field.PASSWORD],
                    linkConfirmErrorKey = validation.errors[ValidateCredentials.Field.CONFIRM],
                )
            }
            return
        }

        accountState.update {
            it.copy(busy = true, linkFormErrorKey = null, linkFormErrorDetail = null, notice = null)
        }
        viewModelScope.launch {
            when (val result = authRepository.upgradeWithEmail(current.linkEmail.trim(), current.linkPassword)) {
                is AuthResult.Success -> {
                    sessionStore.signIn(FirebaseIdentityMapper.toSessionInfo(result.value))
                    accountState.update {
                        it.copy(
                            busy = false,
                            showLinkEmailDialog = false,
                            linkPassword = "",
                            linkConfirm = "",
                            notice = ProfileAccountNotice.UPGRADED,
                        )
                    }
                }

                is AuthResult.Failure -> {
                    when (result.code) {
                        AuthErrorCode.EMAIL_ALREADY_IN_USE,
                        AuthErrorCode.CREDENTIAL_ALREADY_IN_USE,
                        -> {
                            accountState.update {
                                it.copy(busy = false, linkFormErrorKey = AuthErrors.CREDENTIAL_IN_USE)
                            }
                        }

                        AuthErrorCode.WEAK_PASSWORD -> {
                            accountState.update {
                                it.copy(busy = false, linkPasswordErrorKey = AuthErrors.WEAK_PASSWORD)
                            }
                        }

                        else -> {
                            accountState.update {
                                it.copy(
                                    busy = false,
                                    linkFormErrorKey = AuthErrors.fromCode(result.code),
                                    linkFormErrorDetail = if (result.code == AuthErrorCode.PROVIDER_DISABLED) {
                                        result.detailCode
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun upgradeWithGoogle(idToken: String) {
        if (accountState.value.busy) return
        accountState.update { it.copy(busy = true, errorKey = null, errorDetail = null, notice = null) }
        viewModelScope.launch {
            when (val result = authRepository.upgradeWithGoogle(idToken)) {
                is AuthResult.Success -> {
                    sessionStore.signIn(FirebaseIdentityMapper.toSessionInfo(result.value))
                    accountState.update { it.copy(busy = false, notice = ProfileAccountNotice.UPGRADED) }
                }

                is AuthResult.Failure -> {
                    accountState.update {
                        it.copy(
                            busy = false,
                            errorKey = AuthErrors.fromCode(result.code),
                            errorDetail = if (result.code == AuthErrorCode.PROVIDER_DISABLED) {
                                result.detailCode
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }

    fun reportGoogleError(code: AuthErrorCode, detailCode: String?) {
        if (code == AuthErrorCode.CANCELLED) return
        accountState.update {
            it.copy(
                errorKey = AuthErrors.fromCode(code),
                errorDetail = if (code == AuthErrorCode.PROVIDER_DISABLED) detailCode else null,
                notice = null,
            )
        }
    }

    fun resendVerificationEmail() {
        if (accountState.value.busy) return
        accountState.update { it.copy(busy = true, errorKey = null, errorDetail = null, notice = null) }
        viewModelScope.launch {
            when (val result = authRepository.sendEmailVerification()) {
                is AuthResult.Success -> {
                    accountState.update { it.copy(busy = false, notice = ProfileAccountNotice.VERIFICATION_SENT) }
                }

                is AuthResult.Failure -> {
                    accountState.update {
                        it.copy(
                            busy = false,
                            errorKey = AuthErrors.fromCode(result.code),
                            errorDetail = if (result.code == AuthErrorCode.PROVIDER_DISABLED) {
                                result.detailCode
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }

    fun refreshVerificationStatus() {
        if (accountState.value.busy) return
        accountState.update { it.copy(busy = true, errorKey = null, errorDetail = null, notice = null) }
        viewModelScope.launch {
            when (val result = authRepository.reloadIdentity()) {
                is AuthResult.Success -> {
                    val refreshed = result.value
                    if (refreshed != null) {
                        sessionStore.signIn(FirebaseIdentityMapper.toSessionInfo(refreshed))
                        accountState.update {
                            it.copy(
                                busy = false,
                                notice = if (refreshed.emailVerified) null else ProfileAccountNotice.STILL_UNVERIFIED,
                            )
                        }
                    } else {
                        accountState.update { it.copy(busy = false) }
                    }
                }

                is AuthResult.Failure -> {
                    accountState.update {
                        it.copy(
                            busy = false,
                            errorKey = AuthErrors.fromCode(result.code),
                            errorDetail = if (result.code == AuthErrorCode.PROVIDER_DISABLED) {
                                result.detailCode
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }

    fun sendPasswordResetForCurrentUser() {
        val email = uiState.value.email
        if (accountState.value.busy || email.isBlank()) return
        accountState.update { it.copy(busy = true, errorKey = null, errorDetail = null, notice = null) }
        viewModelScope.launch {
            when (val result = authRepository.sendPasswordReset(email)) {
                is AuthResult.Success -> {
                    accountState.update { it.copy(busy = false, notice = ProfileAccountNotice.RESET_SENT) }
                }

                is AuthResult.Failure -> {
                    accountState.update {
                        it.copy(
                            busy = false,
                            errorKey = AuthErrors.fromCode(result.code),
                            errorDetail = if (result.code == AuthErrorCode.PROVIDER_DISABLED) {
                                result.detailCode
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }

    /**
     * Signs out for real. When [deleteLocalData] is true the account row and all of
     * its journal/check-in/profile data are deleted first; otherwise the data stays.
     */
    fun logout(deleteLocalData: Boolean) {
        viewModelScope.launch {
            val session = sessionStore.current()
            if (deleteLocalData && session != null) {
                authRepository.deleteAccount(session.userId)
                preferencesStore.setMemoryNote(session.userId, "")
            } else if (session != null && !session.isAnonymous) {
                authRepository.signOutRemote()
            }
            preferencesStore.setExplicitSignOut(true)
            sessionStore.signOut()
            _loggedOut.value = true
        }
    }

    /** Picks the most frequent emotion per calendar day within [month]. */
    private fun dominantPerDay(checkIns: List<CheckIn>, month: YearMonth): Map<Int, Emotion> {
        val zone = clock.zone
        return checkIns
            .mapNotNull { checkIn ->
                val date = Instant.ofEpochMilli(checkIn.createdAt).atZone(zone).toLocalDate()
                if (YearMonth.from(date) == month) date.dayOfMonth to checkIn.emotion else null
            }.groupBy({ it.first }, { it.second })
            .mapValues { (_, emotions) ->
                emotions
                    .groupingBy { it }
                    .eachCount()
                    .maxByOrNull { it.value }!!
                    .key
            }
    }
}
