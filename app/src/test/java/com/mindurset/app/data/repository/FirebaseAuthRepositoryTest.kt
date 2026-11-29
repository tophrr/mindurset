package com.mindurset.app.data.repository

import com.mindurset.app.data.local.AccountDao
import com.mindurset.app.data.local.CheckInDao
import com.mindurset.app.data.local.CheckInLogEntity
import com.mindurset.app.data.local.JournalDao
import com.mindurset.app.data.local.JournalEntryEntity
import com.mindurset.app.data.local.ProfileDao
import com.mindurset.app.data.local.UserAccountEntity
import com.mindurset.app.data.local.UserProfileEntity
import com.mindurset.app.domain.auth.AuthErrorCode
import com.mindurset.app.domain.auth.AuthIdentitySnapshot
import com.mindurset.app.domain.auth.AuthResult
import com.mindurset.app.domain.auth.FirebaseIdentityMapper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirebaseAuthRepositoryTest {
    private val accountDao = InMemoryAccountDao()
    private val profileDao = InMemoryProfileDao()
    private val localFallback = AuthRepositoryImpl(
        accountDao = accountDao,
        profileDao = profileDao,
        journalDao = NoopJournalDao(),
        checkInDao = NoopCheckInDao(),
        now = { 1_000L },
    )

    @Test
    fun `anonymous sign-in online returns stable Firebase uid and creates local profile`() = runTest {
        val gateway = FakeFirebaseAuthGateway(anonUid = "fb-anon-42")
        val repo = FirebaseAuthRepository(gateway = gateway, localFallback = localFallback, hasNetwork = { true })

        val first = repo.signInAnonymously() as AuthResult.Success
        val second = repo.signInAnonymously() as AuthResult.Success

        assertEquals("fb-anon-42", first.value.id)
        assertEquals(first.value.id, second.value.id)
        assertTrue(first.value.isAnonymous)
        assertFalse(first.value.isLocalFallback)
        assertNotNull(profileDao.find("fb-anon-42"))
    }

    @Test
    fun `anonymous sign-in offline falls back to local account path without blocking`() = runTest {
        val gateway = FakeFirebaseAuthGateway(anonUid = "fb-anon-42")
        val repo = FirebaseAuthRepository(gateway = gateway, localFallback = localFallback, hasNetwork = { false })

        val result = repo.signInAnonymously() as AuthResult.Success

        assertTrue(result.value.isLocalFallback)
        assertTrue(result.value.isAnonymous)
        assertEquals(FirebaseAuthRepository.LOCAL_GUEST_EMAIL, result.value.email)
        assertFalse(gateway.signInAnonymouslyCalled)
        assertNotNull(accountDao.findByEmail(FirebaseAuthRepository.LOCAL_GUEST_EMAIL))
    }

    @Test
    fun `anonymous sign-in falls back when FirebaseApp is unavailable`() = runTest {
        val gateway = FakeFirebaseAuthGateway(
            anonFailure = AuthResult.Failure(AuthErrorCode.FIREBASE_UNAVAILABLE),
        )
        val repo = FirebaseAuthRepository(gateway = gateway, localFallback = localFallback, hasNetwork = { true })

        val result = repo.signInAnonymously() as AuthResult.Success

        assertTrue(result.value.isLocalFallback)
        assertNotNull(accountDao.findByEmail(FirebaseAuthRepository.LOCAL_GUEST_EMAIL))
    }

    @Test
    fun `anonymous sign-in surfaces provider disabled error without masking it`() = runTest {
        val gateway = FakeFirebaseAuthGateway(
            anonFailure = AuthResult.Failure(
                AuthErrorCode.PROVIDER_DISABLED,
                "ERROR_OPERATION_NOT_ALLOWED: Anonymous auth disabled",
            ),
        )
        val repo = FirebaseAuthRepository(gateway = gateway, localFallback = localFallback, hasNetwork = { true })

        val result = repo.signInAnonymously() as AuthResult.Failure

        assertEquals(AuthErrorCode.PROVIDER_DISABLED, result.code)
        assertTrue(result.detailCode?.contains("ERROR_OPERATION_NOT_ALLOWED") == true)
    }

    @Test
    fun `upgrading anonymous account to email keeps exact uid and sends verification`() = runTest {
        val gateway = FakeFirebaseAuthGateway(anonUid = "fb-anon-99")
        val repo = FirebaseAuthRepository(gateway = gateway, localFallback = localFallback, hasNetwork = { true })
        val anon = (repo.signInAnonymously() as AuthResult.Success).value

        val upgraded = (repo.upgradeWithEmail("user@example.com", "Secret1234!") as AuthResult.Success).value

        assertTrue(FirebaseIdentityMapper.preservesUid(anon.id, upgraded.id))
        assertEquals("fb-anon-99", upgraded.id)
        assertEquals("user@example.com", upgraded.email)
        assertFalse(upgraded.isAnonymous)
        assertFalse(upgraded.emailVerified)
        assertTrue(gateway.verificationSentCount == 1)
        assertTrue(gateway.linkWithEmailCalled)
    }

    @Test
    fun `upgrading anonymous account to Google keeps exact uid`() = runTest {
        val gateway = FakeFirebaseAuthGateway(anonUid = "fb-anon-77")
        val repo = FirebaseAuthRepository(gateway = gateway, localFallback = localFallback, hasNetwork = { true })
        val anon = (repo.signInAnonymously() as AuthResult.Success).value

        val upgraded = (repo.upgradeWithGoogle("fake-id-token") as AuthResult.Success).value

        assertEquals(anon.id, upgraded.id)
        assertFalse(upgraded.isAnonymous)
        assertTrue(upgraded.emailVerified)
        assertTrue(gateway.linkWithGoogleCalled)
    }

    @Test
    fun `credential collision during upgrade fails visibly and never switches accounts`() = runTest {
        val gateway = FakeFirebaseAuthGateway(
            anonUid = "fb-anon-11",
            linkCollision = AuthErrorCode.CREDENTIAL_ALREADY_IN_USE,
        )
        val repo = FirebaseAuthRepository(gateway = gateway, localFallback = localFallback, hasNetwork = { true })
        val anon = (repo.signInAnonymously() as AuthResult.Success).value

        val emailFailure = repo.upgradeWithEmail("taken@example.com", "Secret1234!") as AuthResult.Failure
        val googleFailure = repo.upgradeWithGoogle("taken-google-token") as AuthResult.Failure

        assertEquals(AuthErrorCode.CREDENTIAL_ALREADY_IN_USE, emailFailure.code)
        assertEquals(AuthErrorCode.CREDENTIAL_ALREADY_IN_USE, googleFailure.code)
        assertFalse(gateway.signInWithGoogleCalled)
        assertEquals(anon.id, repo.currentIdentity()?.id)
    }

    @Test
    fun `reload identity observes updated emailVerified flag and password reset delegates`() = runTest {
        val gateway = FakeFirebaseAuthGateway(anonUid = "fb-anon-55")
        val repo = FirebaseAuthRepository(gateway = gateway, localFallback = localFallback, hasNetwork = { true })
        repo.signInAnonymously()
        repo.upgradeWithEmail("user@example.com", "Secret1234!")
        assertFalse(repo.currentIdentity()!!.emailVerified)

        gateway.markVerified()
        val reloaded = (repo.reloadIdentity() as AuthResult.Success).value!!
        assertTrue(reloaded.emailVerified)

        val reset = repo.sendPasswordReset("User@Example.com")
        assertTrue(reset is AuthResult.Success)
        assertEquals("user@example.com", gateway.lastResetEmail)
    }
}

private class FakeFirebaseAuthGateway(
    private val anonUid: String = "fb-anon-default",
    private val anonFailure: AuthResult.Failure? = null,
    private val linkCollision: AuthErrorCode? = null,
) : FirebaseAuthGateway {
    private var current: AuthIdentitySnapshot? = null
    var signInAnonymouslyCalled = false
    var linkWithEmailCalled = false
    var linkWithGoogleCalled = false
    var signInWithGoogleCalled = false
    var verificationSentCount = 0
    var lastResetEmail: String? = null

    fun markVerified() {
        current = current?.copy(emailVerified = true)
    }

    override suspend fun currentUserSnapshot(): AuthIdentitySnapshot? = current

    override suspend fun signInAnonymously(): AuthResult<AuthIdentitySnapshot> {
        signInAnonymouslyCalled = true
        if (anonFailure != null) return anonFailure
        val snap = current ?: AuthIdentitySnapshot(
            uid = anonUid,
            email = null,
            isAnonymous = true,
            emailVerified = false,
            createdAtMillis = 1_000L,
        ).also { current = it }
        return AuthResult.Success(snap)
    }

    override suspend fun createUserWithEmail(email: String, password: String): AuthResult<AuthIdentitySnapshot> {
        val snap = AuthIdentitySnapshot(
            uid = "fb-email-new",
            email = email,
            isAnonymous = false,
            emailVerified = false,
            createdAtMillis = 2_000L,
        )
        current = snap
        return AuthResult.Success(snap)
    }

    override suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthIdentitySnapshot> =
        AuthResult.Failure(AuthErrorCode.INVALID_CREDENTIALS)

    override suspend fun linkWithEmail(email: String, password: String): AuthResult<AuthIdentitySnapshot> {
        linkWithEmailCalled = true
        if (linkCollision != null) return AuthResult.Failure(linkCollision)
        val existing = current ?: return AuthResult.Failure(AuthErrorCode.USER_NOT_FOUND)
        val linked = existing.copy(email = email, isAnonymous = false, emailVerified = false)
        current = linked
        return AuthResult.Success(linked)
    }

    override suspend fun linkWithGoogle(idToken: String): AuthResult<AuthIdentitySnapshot> {
        linkWithGoogleCalled = true
        if (linkCollision != null) return AuthResult.Failure(linkCollision)
        val existing = current ?: return AuthResult.Failure(AuthErrorCode.USER_NOT_FOUND)
        val linked = existing.copy(email = "google@example.com", isAnonymous = false, emailVerified = true)
        current = linked
        return AuthResult.Success(linked)
    }

    override suspend fun signInWithGoogle(idToken: String): AuthResult<AuthIdentitySnapshot> {
        signInWithGoogleCalled = true
        return AuthResult.Failure(AuthErrorCode.UNKNOWN)
    }

    override suspend fun sendEmailVerification(): AuthResult<Unit> {
        verificationSentCount += 1
        return AuthResult.Success(Unit)
    }

    override suspend fun reloadCurrentUser(): AuthResult<AuthIdentitySnapshot?> = AuthResult.Success(current)

    override suspend fun sendPasswordReset(email: String): AuthResult<Unit> {
        lastResetEmail = email
        return AuthResult.Success(Unit)
    }

    override suspend fun deleteCurrentUser(): AuthResult<Unit> {
        current = null
        return AuthResult.Success(Unit)
    }

    override suspend fun signOut() {
        current = null
    }
}

private class InMemoryAccountDao : AccountDao {
    private val rows = mutableListOf<UserAccountEntity>()

    override suspend fun findByEmail(email: String): UserAccountEntity? = rows.firstOrNull { it.email == email }

    override suspend fun findById(id: String): UserAccountEntity? = rows.firstOrNull { it.id == id }

    override suspend fun insert(account: UserAccountEntity) {
        rows.removeAll { it.id == account.id }
        rows += account
    }

    override suspend fun delete(id: String) {
        rows.removeAll { it.id == id }
    }
}

private class InMemoryProfileDao : ProfileDao {
    private val rows = mutableMapOf<String, UserProfileEntity>()

    override fun observe(userId: String): Flow<UserProfileEntity?> = MutableStateFlow(rows[userId])

    override suspend fun find(userId: String): UserProfileEntity? = rows[userId]

    override suspend fun upsert(profile: UserProfileEntity) {
        rows[profile.userId] = profile
    }

    override suspend fun delete(userId: String) {
        rows.remove(userId)
    }
}

private class NoopJournalDao : JournalDao {
    override fun observeAll(userId: String): Flow<List<JournalEntryEntity>> = flowOf(emptyList())
    override fun observeById(id: String): Flow<JournalEntryEntity?> = flowOf(null)
    override suspend fun findById(id: String): JournalEntryEntity? = null
    override fun count(userId: String): Flow<Int> = flowOf(0)
    override suspend fun upsert(entry: JournalEntryEntity) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun deleteForUser(userId: String) = Unit
}

private class NoopCheckInDao : CheckInDao {
    override fun observeAll(userId: String): Flow<List<CheckInLogEntity>> = flowOf(emptyList())
    override fun observeRecent(userId: String, since: Long): Flow<List<CheckInLogEntity>> = flowOf(emptyList())
    override fun count(userId: String): Flow<Int> = flowOf(0)
    override suspend fun insert(checkIn: CheckInLogEntity) = Unit
    override suspend fun deleteForUser(userId: String) = Unit
}
