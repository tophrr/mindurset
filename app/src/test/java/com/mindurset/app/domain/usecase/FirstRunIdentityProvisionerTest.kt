package com.mindurset.app.domain.usecase

import com.mindurset.app.domain.auth.AuthErrorCode
import com.mindurset.app.domain.auth.AuthResult
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.model.UserAccount
import com.mindurset.app.domain.repository.AuthRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.SessionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstRunIdentityProvisionerTest {
    @Test
    fun `first run online provisions Firebase anonymous session without offline notice`() = runTest {
        val auth = StubAuthRepo(
            AuthResult.Success(UserAccount("fb-uid-1", "", 1_000L, isAnonymous = true, isLocalFallback = false)),
        )
        val sessionStore = InMemorySessionStore(null)
        val prefs = InMemoryPrefsStore()

        val result = FirstRunIdentityProvisioner(auth, sessionStore, prefs).ensureIfNeeded()

        assertTrue(result is FirstRunProvisionResult.SignedIn)
        result as FirstRunProvisionResult.SignedIn
        assertEquals("fb-uid-1", result.session.userId)
        assertTrue(result.session.isAnonymous)
        assertFalse(result.showOfflineNoticeOnce)
    }

    @Test
    fun `first run offline shows notice once and never loops on relaunch`() = runTest {
        val auth = StubAuthRepo(
            AuthResult.Success(
                UserAccount("local-1", "guest@mindurset.local", 1_000L, isAnonymous = true, isLocalFallback = true),
            ),
        )
        val sessionStore = InMemorySessionStore(null)
        val prefs = InMemoryPrefsStore()
        val provisioner = FirstRunIdentityProvisioner(auth, sessionStore, prefs)

        val first = provisioner.ensureIfNeeded() as FirstRunProvisionResult.SignedIn
        assertTrue(first.showOfflineNoticeOnce)
        assertTrue(prefs.noticeShown.value)

        // Simulate relaunch with session cleared or kept: notice never shows a second time.
        sessionStore.signOut()
        val second = provisioner.ensureIfNeeded() as FirstRunProvisionResult.SignedIn
        assertFalse(second.showOfflineNoticeOnce)
    }

    @Test
    fun `explicit sign-out keeps user on login screen instead of re-provisioning`() = runTest {
        val auth = StubAuthRepo(
            AuthResult.Success(UserAccount("fb-uid-1", "", 1_000L, isAnonymous = true)),
        )
        val sessionStore = InMemorySessionStore(null)
        val prefs = InMemoryPrefsStore(initialExplicitSignOut = true)

        val result = FirstRunIdentityProvisioner(auth, sessionStore, prefs).ensureIfNeeded()

        assertEquals(FirstRunProvisionResult.StaySignedOut, result)
    }

    @Test
    fun `provider disabled failure is surfaced verbatim`() = runTest {
        val auth = StubAuthRepo(
            AuthResult.Failure(AuthErrorCode.PROVIDER_DISABLED, "ERROR_OPERATION_NOT_ALLOWED"),
        )
        val sessionStore = InMemorySessionStore(null)
        val prefs = InMemoryPrefsStore()

        val result = FirstRunIdentityProvisioner(auth, sessionStore, prefs).ensureIfNeeded()

        assertEquals(
            FirstRunProvisionResult.Failed(AuthErrorCode.PROVIDER_DISABLED, "ERROR_OPERATION_NOT_ALLOWED"),
            result,
        )
    }
}

private class StubAuthRepo(private val anonResult: AuthResult<UserAccount>) : AuthRepository {
    override suspend fun findAccount(email: String): UserAccount? = null
    override suspend fun register(email: String, password: String): UserAccount = error("unused")
    override suspend fun signIn(email: String, password: String): UserAccount? = null
    override suspend fun deleteAccount(userId: String) = Unit
    override suspend fun signInAnonymously(): AuthResult<UserAccount> = anonResult
}

private class InMemorySessionStore(initial: SessionInfo?) : SessionStore {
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

private class InMemoryPrefsStore(initialExplicitSignOut: Boolean = false) : PreferencesStore {
    val noticeShown = MutableStateFlow(false)
    private val explicitSignOutState = MutableStateFlow(initialExplicitSignOut)

    override val reminderEnabled: Flow<Boolean> = flowOf(false)
    override val reminderHour: Flow<Int> = flowOf(19)
    override val language: Flow<String> = flowOf("en")
    override val theme: Flow<String> = flowOf("light")
    override val memoryEnabled: Flow<Boolean> = flowOf(true)
    override val onboardingCompleted: Flow<Boolean> = flowOf(false)
    override val offlineFallbackNoticeShown: Flow<Boolean> = noticeShown
    override val explicitSignOut: Flow<Boolean> = explicitSignOutState
    override fun memoryNote(userId: String): Flow<String> = flowOf("")
    override suspend fun setReminderEnabled(enabled: Boolean) = Unit
    override suspend fun setReminderHour(hour: Int) = Unit
    override suspend fun setLanguage(language: String) = Unit
    override suspend fun setTheme(theme: String) = Unit
    override suspend fun setMemoryEnabled(enabled: Boolean) = Unit
    override suspend fun setOnboardingCompleted(completed: Boolean) = Unit
    override suspend fun setOfflineFallbackNoticeShown(shown: Boolean) {
        noticeShown.value = shown
    }
    override suspend fun setExplicitSignOut(signedOut: Boolean) {
        explicitSignOutState.value = signedOut
    }
    override suspend fun setMemoryNote(userId: String, note: String) = Unit
}
