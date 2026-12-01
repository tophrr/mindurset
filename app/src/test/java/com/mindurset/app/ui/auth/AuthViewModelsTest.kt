package com.mindurset.app.ui.auth

import com.mindurset.app.domain.auth.AuthErrorCode
import com.mindurset.app.domain.auth.AuthResult
import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.model.UserAccount
import com.mindurset.app.domain.model.UserProfile
import com.mindurset.app.domain.repository.AuthRepository
import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.ProfileRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.testutil.MainDispatcherRule
import com.mindurset.app.ui.profile.ProfileAccountNotice
import com.mindurset.app.ui.profile.ProfileViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelsTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `login viewmodel preserves provider disabled diagnostic and supports password reset`() = runTest {
        val repo = FakeAuthViewModelRepo(
            signInResult = AuthResult.Failure(
                AuthErrorCode.PROVIDER_DISABLED,
                "ERROR_OPERATION_NOT_ALLOWED: Email sign-in disabled",
            ),
        )
        val vm = LoginViewModel(repo, FakeSessionStore(null))
        vm.onEmailChange("user@example.com")
        vm.onPasswordChange("Password123")

        vm.submit()

        assertEquals(AuthErrors.PROVIDER_DISABLED, vm.uiState.value.formErrorKey)
        assertTrue(vm.uiState.value.formErrorDetail?.contains("ERROR_OPERATION_NOT_ALLOWED") == true)

        vm.prepareResetDialog()
        vm.sendPasswordReset()
        assertTrue(vm.uiState.value.resetSent)
        assertEquals("user@example.com", repo.lastResetEmail)
    }

    @Test
    fun `register viewmodel upgrades anonymous session keeping uid`() = runTest {
        val repo = FakeAuthViewModelRepo(
            registerResult = AuthResult.Success(
                UserAccount("anon-uid-1", "new@example.com", 1_000L, isAnonymous = false, emailVerified = false),
            ),
        )
        val sessionStore = FakeSessionStore(SessionInfo("anon-uid-1", "", isAnonymous = true))
        val vm = RegisterViewModel(repo, sessionStore)

        vm.onEmailChange("new@example.com")
        vm.onPasswordChange("Password123")
        vm.onConfirmChange("Password123")
        vm.submit()

        assertEquals("anon-uid-1", sessionStore.session.value?.userId)
        assertFalse(sessionStore.session.value!!.isAnonymous)
        assertFalse(sessionStore.session.value!!.emailVerified)
    }

    @Test
    fun `profile viewmodel handles email upgrade, collision, and verification refresh`() = runTest {
        val repo = FakeAuthViewModelRepo(
            upgradeEmailResult = AuthResult.Failure(AuthErrorCode.CREDENTIAL_ALREADY_IN_USE),
        )
        val sessionStore = FakeSessionStore(SessionInfo("anon-uid-8", "", isAnonymous = true))
        val vm = ProfileViewModel(
            profileRepository = FakeProfileRepo(),
            authRepository = repo,
            sessionStore = sessionStore,
            preferencesStore = FakePrefs(),
            checkInRepository = FakeCheckInRepo(),
            effortCompletions = FakeEffortCompletions(),
        )
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }

        vm.openLinkEmailDialog()
        vm.onLinkEmailChange("taken@example.com")
        vm.onLinkPasswordChange("Password123")
        vm.onLinkConfirmChange("Password123")
        vm.submitEmailUpgrade()

        assertEquals(AuthErrors.CREDENTIAL_IN_USE, vm.uiState.value.account.linkFormErrorKey)
        assertEquals("anon-uid-8", sessionStore.session.value?.userId)

        // Now succeed and then verify email via reload
        repo.upgradeEmailResult = AuthResult.Success(
            UserAccount("anon-uid-8", "fresh@example.com", 1_000L, isAnonymous = false, emailVerified = false),
        )
        vm.onLinkEmailChange("fresh@example.com")
        vm.submitEmailUpgrade()

        assertEquals(ProfileAccountNotice.UPGRADED, vm.uiState.value.account.notice)
        assertEquals("anon-uid-8", sessionStore.session.value?.userId)
        assertFalse(sessionStore.session.value!!.emailVerified)

        vm.resendVerificationEmail()
        assertEquals(ProfileAccountNotice.VERIFICATION_SENT, vm.uiState.value.account.notice)

        repo.reloadResult = AuthResult.Success(
            UserAccount("anon-uid-8", "fresh@example.com", 1_000L, isAnonymous = false, emailVerified = true),
        )
        vm.refreshVerificationStatus()
        assertTrue(sessionStore.session.value!!.emailVerified)
        assertNull(vm.uiState.value.account.errorKey)

        collector.cancel()
    }
}

private class FakeAuthViewModelRepo(
    var signInResult: AuthResult<UserAccount> = AuthResult.Failure(AuthErrorCode.INVALID_CREDENTIALS),
    var registerResult: AuthResult<UserAccount> = AuthResult.Failure(AuthErrorCode.UNKNOWN),
    var upgradeEmailResult: AuthResult<UserAccount> = AuthResult.Failure(AuthErrorCode.UNKNOWN),
    var reloadResult: AuthResult<UserAccount?> = AuthResult.Success(null),
) : AuthRepository {
    var lastResetEmail: String? = null

    override suspend fun findAccount(email: String): UserAccount? = null
    override suspend fun register(email: String, password: String): UserAccount = error("unused")
    override suspend fun signIn(email: String, password: String): UserAccount? = null
    override suspend fun deleteAccount(userId: String) = Unit
    override suspend fun signInWithEmail(email: String, password: String): AuthResult<UserAccount> = signInResult
    override suspend fun registerWithEmail(email: String, password: String): AuthResult<UserAccount> = registerResult
    override suspend fun upgradeWithEmail(email: String, password: String): AuthResult<UserAccount> = upgradeEmailResult
    override suspend fun sendEmailVerification(): AuthResult<Unit> = AuthResult.Success(Unit)
    override suspend fun reloadIdentity(): AuthResult<UserAccount?> = reloadResult
    override suspend fun sendPasswordReset(email: String): AuthResult<Unit> {
        lastResetEmail = email
        return AuthResult.Success(Unit)
    }
}

private class FakeSessionStore(initial: SessionInfo?) : SessionStore {
    private val state = MutableStateFlow(initial)
    override val session = state.asStateFlow()
    override suspend fun current(): SessionInfo? = state.value
    override suspend fun signIn(session: SessionInfo) {
        state.value = session
    }
    override suspend fun signOut() {
        state.value = null
    }
}

private class FakeProfileRepo : ProfileRepository {
    override fun observe(userId: String): Flow<UserProfile?> = flowOf(null)
    override suspend fun upsert(profile: UserProfile) = Unit
    override suspend fun ensureProfile(userId: String, email: String) = Unit
}

private class FakeCheckInRepo : CheckInRepository {
    override fun observeAll(userId: String): Flow<List<CheckIn>> = flowOf(emptyList())
    override fun observeRecent(userId: String, sinceEpochMillis: Long): Flow<List<CheckIn>> = flowOf(emptyList())
    override fun count(userId: String): Flow<Int> = flowOf(0)
    override suspend fun insert(checkIn: CheckIn) = Unit
}

private class FakePrefs : PreferencesStore {
    override val reminderEnabled: Flow<Boolean> = flowOf(false)
    override val reminderHour: Flow<Int> = flowOf(19)
    override val language: Flow<String> = flowOf("en")
    override val theme: Flow<String> = flowOf("light")
    override val memoryEnabled: Flow<Boolean> = flowOf(true)
    override val onboardingCompleted: Flow<Boolean> = flowOf(false)
    override fun memoryNote(userId: String): Flow<String> = flowOf("")
    override suspend fun setReminderEnabled(enabled: Boolean) = Unit
    override suspend fun setReminderHour(hour: Int) = Unit
    override suspend fun setLanguage(language: String) = Unit
    override suspend fun setTheme(theme: String) = Unit
    override suspend fun setMemoryEnabled(enabled: Boolean) = Unit
    override suspend fun setOnboardingCompleted(completed: Boolean) = Unit
    override suspend fun setMemoryNote(userId: String, note: String) = Unit
}

private class FakeEffortCompletions : com.mindurset.app.domain.repository.EffortCompletions {
    override fun observeCompletionTimestamps(
        userId: String,
        since: Long,
    ): kotlinx.coroutines.flow.Flow<Pair<List<Long>, List<Long>>> =
        kotlinx.coroutines.flow.flowOf(emptyList<Long>() to emptyList())
}
