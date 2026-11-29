package com.mindurset.app.domain.auth

import com.mindurset.app.domain.model.UserAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirebaseIdentityMapperTest {
    @Test
    fun `maps anonymous Firebase snapshot to UserAccount keeping uid`() {
        val snapshot = AuthIdentitySnapshot(
            uid = "fb-uid-001",
            email = null,
            isAnonymous = true,
            emailVerified = false,
            createdAtMillis = 1_700_000_000_000L,
        )

        val account = FirebaseIdentityMapper.toUserAccount(snapshot, fallbackCreatedAt = 999L)

        assertEquals(
            UserAccount(
                id = "fb-uid-001",
                email = "",
                createdAt = 1_700_000_000_000L,
                isAnonymous = true,
                emailVerified = false,
                isLocalFallback = false,
            ),
            account,
        )
    }

    @Test
    fun `normalises email and falls back on createdAt when metadata missing`() {
        val snapshot = AuthIdentitySnapshot(
            uid = "fb-uid-002",
            email = "  User@Example.COM ",
            isAnonymous = false,
            emailVerified = true,
            createdAtMillis = null,
        )

        val account = FirebaseIdentityMapper.toUserAccount(snapshot, fallbackCreatedAt = 5_000L)!!
        assertEquals("fb-uid-002", account.id)
        assertEquals("user@example.com", account.email)
        assertEquals(5_000L, account.createdAt)
        assertFalse(account.isAnonymous)
        assertTrue(account.emailVerified)

        val session = FirebaseIdentityMapper.toSessionInfo(account)
        assertEquals("fb-uid-002", session.userId)
        assertEquals("user@example.com", session.email)
        assertFalse(session.isLocalFallback)
        assertTrue(session.emailVerified)
    }

    @Test
    fun `rejects blank uid`() {
        val snapshot = AuthIdentitySnapshot(
            uid = "   ",
            email = "a@b.com",
            isAnonymous = false,
            emailVerified = false,
            createdAtMillis = 1_000L,
        )

        assertNull(FirebaseIdentityMapper.toUserAccount(snapshot, fallbackCreatedAt = 1_000L))
    }

    @Test
    fun `first-run strategy chooses Firebase anonymous when online and local fallback when offline`() {
        assertEquals(
            FirstRunIdentityChoice.FIREBASE_ANONYMOUS,
            FirebaseIdentityMapper.chooseFirstRunStrategy(isFirebaseAvailable = true, hasNetwork = true),
        )
        assertEquals(
            FirstRunIdentityChoice.LOCAL_FALLBACK,
            FirebaseIdentityMapper.chooseFirstRunStrategy(isFirebaseAvailable = true, hasNetwork = false),
        )
        assertEquals(
            FirstRunIdentityChoice.LOCAL_FALLBACK,
            FirebaseIdentityMapper.chooseFirstRunStrategy(isFirebaseAvailable = false, hasNetwork = true),
        )
    }

    @Test
    fun `maps Firebase Auth error codes cleanly`() {
        assertEquals(
            AuthErrorCode.PROVIDER_DISABLED,
            FirebaseIdentityMapper.mapFirebaseErrorCode("ERROR_OPERATION_NOT_ALLOWED"),
        )
        assertEquals(
            AuthErrorCode.EMAIL_ALREADY_IN_USE,
            FirebaseIdentityMapper.mapFirebaseErrorCode("ERROR_EMAIL_ALREADY_IN_USE"),
        )
        assertEquals(
            AuthErrorCode.CREDENTIAL_ALREADY_IN_USE,
            FirebaseIdentityMapper.mapFirebaseErrorCode("ERROR_CREDENTIAL_ALREADY_IN_USE"),
        )
        assertEquals(
            AuthErrorCode.INVALID_CREDENTIALS,
            FirebaseIdentityMapper.mapFirebaseErrorCode("ERROR_INVALID_CREDENTIAL"),
        )
        assertEquals(
            AuthErrorCode.NETWORK_UNAVAILABLE,
            FirebaseIdentityMapper.mapFirebaseErrorCode(null, isNetworkError = true),
        )
        assertEquals(
            AuthErrorCode.FIREBASE_UNAVAILABLE,
            FirebaseIdentityMapper.mapFirebaseErrorCode("ANY", isFirebaseUnavailable = true),
        )
    }

    @Test
    fun `carries the provider display name through to the session`() {
        val snapshot = AuthIdentitySnapshot(
            uid = "fb-uid-google",
            email = "someone@example.com",
            isAnonymous = false,
            emailVerified = true,
            createdAtMillis = 1_700_000_000_000L,
            displayName = "  Christopher Gijoh  ",
        )

        val account = FirebaseIdentityMapper.toUserAccount(snapshot, fallbackCreatedAt = 0L)!!
        val session = FirebaseIdentityMapper.toSessionInfo(account)

        assertEquals("Christopher Gijoh", session.displayName)
    }

    @Test
    fun `a blank display name becomes null so the email stays the fallback`() {
        val snapshot = AuthIdentitySnapshot(
            uid = "fb-uid-email",
            email = "someone@example.com",
            isAnonymous = false,
            emailVerified = false,
            createdAtMillis = null,
            displayName = "   ",
        )

        val account = FirebaseIdentityMapper.toUserAccount(snapshot, fallbackCreatedAt = 5L)!!

        assertNull(account.displayName)
        assertNull(FirebaseIdentityMapper.toSessionInfo(account).displayName)
    }
}
