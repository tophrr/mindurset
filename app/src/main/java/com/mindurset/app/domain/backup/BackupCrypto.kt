package com.mindurset.app.domain.backup

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-JVM client-side encryption for Mind-Ur-Set backups.
 *
 * Keys are derived solely from the user-chosen passphrase and a random 16-byte salt using
 * PBKDF2-HMAC-SHA256 (>= 210,000 iterations). Passphrases and derived keys are never stored,
 * logged, or transmitted.
 */
object BackupCrypto {
    private val random = SecureRandom()

    fun encrypt(
        plaintext: String,
        passphrase: String,
        includesJournal: Boolean,
        createdAtMillis: Long,
        iterations: Int = BackupEnvelope.DEFAULT_ITERATIONS,
    ): BackupResult<BackupEnvelope> {
        if (passphrase.isBlank()) {
            return BackupResult.Failure(BackupErrorCode.PASSPHRASE_REQUIRED)
        }
        require(iterations >= BackupEnvelope.MIN_ITERATIONS) {
            "iterations must be at least ${BackupEnvelope.MIN_ITERATIONS}"
        }

        val salt = ByteArray(BackupEnvelope.SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(BackupEnvelope.IV_BYTES).also(random::nextBytes)
        val keyBytes = deriveKey(passphrase, salt, iterations)
        return try {
            val cipher = Cipher.getInstance(BackupEnvelope.CIPHER_AES_GCM_NO_PADDING)
            val keySpec = SecretKeySpec(keyBytes, "AES")
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(BackupEnvelope.GCM_TAG_BITS, iv))
            val ciphertextBytes = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val encoder = Base64.getEncoder()
            BackupResult.Success(
                BackupEnvelope(
                    version = BackupEnvelope.VERSION_V1,
                    createdAt = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(createdAtMillis)),
                    kdf = BackupEnvelope.KDF_PBKDF2_HMAC_SHA256,
                    iterations = iterations,
                    salt = encoder.encodeToString(salt),
                    cipher = BackupEnvelope.CIPHER_AES_GCM_NO_PADDING,
                    iv = encoder.encodeToString(iv),
                    ciphertext = encoder.encodeToString(ciphertextBytes),
                    includesJournal = includesJournal,
                ),
            )
        } catch (_: GeneralSecurityException) {
            BackupResult.Failure(BackupErrorCode.UNKNOWN)
        } finally {
            keyBytes.fill(0)
        }
    }

    fun decrypt(envelope: BackupEnvelope, passphrase: String): BackupResult<String> {
        if (envelope.version != BackupEnvelope.VERSION_V1 ||
            envelope.kdf != BackupEnvelope.KDF_PBKDF2_HMAC_SHA256 ||
            envelope.cipher != BackupEnvelope.CIPHER_AES_GCM_NO_PADDING
        ) {
            return BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION)
        }
        if (envelope.iterations < BackupEnvelope.MIN_ITERATIONS) {
            return BackupResult.Failure(BackupErrorCode.CORRUPT_BACKUP)
        }
        if (passphrase.isBlank()) {
            return BackupResult.Failure(BackupErrorCode.PASSPHRASE_REQUIRED)
        }

        val decoder = Base64.getDecoder()
        val salt: ByteArray
        val iv: ByteArray
        val ciphertext: ByteArray
        try {
            salt = decoder.decode(envelope.salt)
            iv = decoder.decode(envelope.iv)
            ciphertext = decoder.decode(envelope.ciphertext)
        } catch (_: IllegalArgumentException) {
            return BackupResult.Failure(BackupErrorCode.CORRUPT_BACKUP)
        }
        if (salt.size != BackupEnvelope.SALT_BYTES || iv.size != BackupEnvelope.IV_BYTES || ciphertext.isEmpty()) {
            return BackupResult.Failure(BackupErrorCode.CORRUPT_BACKUP)
        }

        val keyBytes = deriveKey(passphrase, salt, envelope.iterations)
        return try {
            val cipher = Cipher.getInstance(BackupEnvelope.CIPHER_AES_GCM_NO_PADDING)
            val keySpec = SecretKeySpec(keyBytes, "AES")
            cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(BackupEnvelope.GCM_TAG_BITS, iv))
            val plaintextBytes = cipher.doFinal(ciphertext)
            BackupResult.Success(String(plaintextBytes, Charsets.UTF_8))
        } catch (_: AEADBadTagException) {
            BackupResult.Failure(BackupErrorCode.WRONG_PASSPHRASE)
        } catch (_: GeneralSecurityException) {
            BackupResult.Failure(BackupErrorCode.CORRUPT_BACKUP)
        } finally {
            keyBytes.fill(0)
        }
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, BackupEnvelope.KEY_BITS)
        val factory = SecretKeyFactory.getInstance(BackupEnvelope.KDF_PBKDF2_HMAC_SHA256)
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
