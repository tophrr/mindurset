package com.mindurset.app.domain.backup

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class BackupCryptoAndCodecTest {
    private val fixedMillis = 1_764_316_800_000L // 2025-11-28T08:00:00Z

    @Test
    fun `round trip preserves payload for passphrase with spaces and non-ASCII characters`() {
        val passphrase = "kopi pagi dengan keluarga ☕ 日本語"
        val payload = "{\"hello\":\"dunia — selamat pagi 🌿\"}"

        val encrypted = BackupCrypto.encrypt(
            plaintext = payload,
            passphrase = passphrase,
            includesJournal = false,
            createdAtMillis = fixedMillis,
        ) as BackupResult.Success

        val envelope = encrypted.value
        assertEquals(BackupEnvelope.VERSION_V1, envelope.version)
        assertEquals("2025-11-28T08:00:00Z", envelope.createdAt)
        assertEquals(BackupEnvelope.KDF_PBKDF2_HMAC_SHA256, envelope.kdf)
        assertTrue(envelope.iterations >= BackupEnvelope.MIN_ITERATIONS)
        assertEquals(BackupEnvelope.CIPHER_AES_GCM_NO_PADDING, envelope.cipher)
        assertEquals(BackupEnvelope.SALT_BYTES, Base64.getDecoder().decode(envelope.salt).size)
        assertEquals(BackupEnvelope.IV_BYTES, Base64.getDecoder().decode(envelope.iv).size)
        assertFalse(envelope.includesJournal)

        val json = BackupCodec.envelopeToJson(envelope)
        val jsonKeys = JSONObject(json).keys().asSequence().toSet()
        assertEquals(
            setOf(
                "version",
                "createdAt",
                "kdf",
                "iterations",
                "salt",
                "cipher",
                "iv",
                "ciphertext",
                "includesJournal",
            ),
            jsonKeys,
        )

        val parsed = (BackupCodec.envelopeFromJson(json) as BackupResult.Success).value
        val decrypted = BackupCrypto.decrypt(parsed, passphrase) as BackupResult.Success
        assertEquals(payload, decrypted.value)
    }

    @Test
    fun `wrong passphrase maps GCM tag failure to WRONG_PASSPHRASE without throwing`() {
        val encrypted = (
            BackupCrypto.encrypt(
                plaintext = "{\"data\":123}",
                passphrase = "right passphrase",
                includesJournal = false,
                createdAtMillis = fixedMillis,
            ) as BackupResult.Success
            ).value

        val result = BackupCrypto.decrypt(encrypted, "wrong passphrase")
        assertEquals(BackupResult.Failure(BackupErrorCode.WRONG_PASSPHRASE), result)
    }

    @Test
    fun `two backups of identical data use fresh salt and iv, differ in ciphertext, and both decrypt`() {
        val passphrase = "same passphrase"
        val payload = "{\"same\":\"payload\"}"

        val first = (
            BackupCrypto.encrypt(
                plaintext = payload,
                passphrase = passphrase,
                includesJournal = true,
                createdAtMillis = fixedMillis,
            ) as BackupResult.Success
            ).value
        val second = (
            BackupCrypto.encrypt(
                plaintext = payload,
                passphrase = passphrase,
                includesJournal = true,
                createdAtMillis = fixedMillis,
            ) as BackupResult.Success
            ).value

        assertNotEquals(first.salt, second.salt)
        assertNotEquals(first.iv, second.iv)
        assertNotEquals(first.ciphertext, second.ciphertext)

        assertEquals(BackupResult.Success(payload), BackupCrypto.decrypt(first, passphrase))
        assertEquals(BackupResult.Success(payload), BackupCrypto.decrypt(second, passphrase))
    }

    @Test
    fun `iterations and salt from envelope control key derivation`() {
        val passphrase = "key derivation test"
        val payload = "{\"kdf\":\"check\"}"
        val customIterations = BackupEnvelope.MIN_ITERATIONS + 5_000

        val envelope = (
            BackupCrypto.encrypt(
                plaintext = payload,
                passphrase = passphrase,
                includesJournal = false,
                createdAtMillis = fixedMillis,
                iterations = customIterations,
            ) as BackupResult.Success
            ).value

        assertEquals(customIterations, envelope.iterations)
        assertEquals(BackupResult.Success(payload), BackupCrypto.decrypt(envelope, passphrase))

        val alteredIterations = envelope.copy(iterations = customIterations + 1)
        assertEquals(
            BackupResult.Failure(BackupErrorCode.WRONG_PASSPHRASE),
            BackupCrypto.decrypt(alteredIterations, passphrase),
        )

        val otherSalt = Base64.getEncoder().encodeToString(ByteArray(BackupEnvelope.SALT_BYTES) { 7 })
        val alteredSalt = envelope.copy(
            salt = if (envelope.salt ==
                otherSalt
            ) {
                Base64.getEncoder().encodeToString(ByteArray(16) { 8 })
            } else {
                otherSalt
            },
        )
        assertEquals(
            BackupResult.Failure(BackupErrorCode.WRONG_PASSPHRASE),
            BackupCrypto.decrypt(alteredSalt, passphrase),
        )
    }

    @Test
    fun `unknown envelope version is rejected rather than guessed`() {
        val encrypted = (
            BackupCrypto.encrypt(
                plaintext = "{}",
                passphrase = "secret",
                includesJournal = false,
                createdAtMillis = fixedMillis,
            ) as BackupResult.Success
            ).value

        val futureEnvelope = encrypted.copy(version = "mindurset-backup-v2")
        assertEquals(
            BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION),
            BackupCrypto.decrypt(futureEnvelope, "secret"),
        )

        val futureJson = JSONObject(BackupCodec.envelopeToJson(encrypted)).apply {
            put("version", "mindurset-backup-v99")
        }.toString()
        assertEquals(
            BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION),
            BackupCodec.envelopeFromJson(futureJson),
        )

        val futureMap = BackupCodec.envelopeToMap(encrypted).toMutableMap().apply {
            this["version"] = "unknown-format"
        }
        assertEquals(
            BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION),
            BackupCodec.envelopeFromMap(futureMap),
        )
    }
}
