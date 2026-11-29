package com.mindurset.app.domain.backup

import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.ConsentRecord
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.MicroAction
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.SessionMessage
import com.mindurset.app.domain.model.SessionSummary
import com.mindurset.app.domain.model.TrustedContact
import com.mindurset.app.domain.usecase.ExportLocalData
import com.mindurset.app.domain.usecase.ExportProfile
import com.mindurset.app.domain.usecase.ExportReframeSession
import com.mindurset.app.domain.usecase.ExportSnapshot
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant

/**
 * Serializes/deserializes [BackupEnvelope] (both JSON and Firestore field maps) and parses the
 * decrypted `mindurset-export-v1` payload into an [ExportSnapshot].
 */
object BackupCodec {
    private val ENVELOPE_FIELDS = setOf(
        "version",
        "createdAt",
        "kdf",
        "iterations",
        "salt",
        "cipher",
        "iv",
        "ciphertext",
        "includesJournal",
    )

    fun envelopeToJson(envelope: BackupEnvelope): String = JSONObject().apply {
        put("version", envelope.version)
        put("createdAt", envelope.createdAt)
        put("kdf", envelope.kdf)
        put("iterations", envelope.iterations)
        put("salt", envelope.salt)
        put("cipher", envelope.cipher)
        put("iv", envelope.iv)
        put("ciphertext", envelope.ciphertext)
        put("includesJournal", envelope.includesJournal)
    }.toString()

    fun envelopeToMap(envelope: BackupEnvelope): Map<String, Any> = mapOf(
        "version" to envelope.version,
        "createdAt" to envelope.createdAt,
        "kdf" to envelope.kdf,
        "iterations" to envelope.iterations,
        "salt" to envelope.salt,
        "cipher" to envelope.cipher,
        "iv" to envelope.iv,
        "ciphertext" to envelope.ciphertext,
        "includesJournal" to envelope.includesJournal,
    )

    fun envelopeFromJson(raw: String): BackupResult<BackupEnvelope> {
        val obj = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            return BackupResult.Failure(BackupErrorCode.CORRUPT_BACKUP)
        }
        val version = obj.nullableString("version")
            ?: return BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION)
        if (version != BackupEnvelope.VERSION_V1) {
            return BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION)
        }
        if (obj.keys().asSequence().toSet() != ENVELOPE_FIELDS) {
            return BackupResult.Failure(BackupErrorCode.CORRUPT_BACKUP)
        }
        val createdAt = obj.nullableString("createdAt")
        val kdf = obj.nullableString("kdf")
        val iterations = obj.optInt("iterations", -1)
        val salt = obj.nullableString("salt")
        val cipher = obj.nullableString("cipher")
        val iv = obj.nullableString("iv")
        val ciphertext = obj.nullableString("ciphertext")
        val includesJournal = if (obj.has("includesJournal") && !obj.isNull("includesJournal")) {
            runCatching { obj.getBoolean("includesJournal") }.getOrNull()
        } else {
            null
        }

        if (createdAt == null || kdf == null || salt == null || cipher == null ||
            iv == null || ciphertext == null || includesJournal == null
        ) {
            return BackupResult.Failure(BackupErrorCode.CORRUPT_BACKUP)
        }
        if (kdf != BackupEnvelope.KDF_PBKDF2_HMAC_SHA256 || cipher != BackupEnvelope.CIPHER_AES_GCM_NO_PADDING) {
            return BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION)
        }
        return BackupResult.Success(
            BackupEnvelope(
                version = version,
                createdAt = createdAt,
                kdf = kdf,
                iterations = iterations,
                salt = salt,
                cipher = cipher,
                iv = iv,
                ciphertext = ciphertext,
                includesJournal = includesJournal,
            ),
        )
    }

    fun envelopeFromMap(data: Map<String, Any?>): BackupResult<BackupEnvelope> {
        val version = data["version"] as? String
            ?: return BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION)
        if (version != BackupEnvelope.VERSION_V1) {
            return BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION)
        }
        val createdAt = data["createdAt"] as? String
        val kdf = data["kdf"] as? String
        val iterations = (data["iterations"] as? Number)?.toInt()
        val salt = data["salt"] as? String
        val cipher = data["cipher"] as? String
        val iv = data["iv"] as? String
        val ciphertext = data["ciphertext"] as? String
        val includesJournal = data["includesJournal"] as? Boolean

        if (createdAt == null || kdf == null || iterations == null || salt == null ||
            cipher == null || iv == null || ciphertext == null || includesJournal == null
        ) {
            return BackupResult.Failure(BackupErrorCode.CORRUPT_BACKUP)
        }
        if (kdf != BackupEnvelope.KDF_PBKDF2_HMAC_SHA256 || cipher != BackupEnvelope.CIPHER_AES_GCM_NO_PADDING) {
            return BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION)
        }
        return BackupResult.Success(
            BackupEnvelope(
                version = version,
                createdAt = createdAt,
                kdf = kdf,
                iterations = iterations,
                salt = salt,
                cipher = cipher,
                iv = iv,
                ciphertext = ciphertext,
                includesJournal = includesJournal,
            ),
        )
    }

    fun parseExportPayload(
        json: String,
        targetUserId: String,
        includesJournal: Boolean,
    ): BackupResult<ExportSnapshot> {
        return try {
            val root = JSONObject(json)
            val format = root.nullableString("format")
            if (format != ExportLocalData.FORMAT_V1) {
                return BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION)
            }
            val profile = if (root.has("profile") && !root.isNull("profile")) {
                parseProfile(root.getJSONObject("profile"))
            } else {
                null
            }
            val checkIns = parseArray(root.optJSONArray("checkIns")) { item ->
                CheckIn(
                    id = item.getString("id"),
                    userId = targetUserId,
                    emotion = Emotion.fromName(item.getString("emotion")),
                    intensity = item.getInt("intensity"),
                    note = item.nullableString("note"),
                    createdAt = parseIsoMillis(item.getString("timestamp")),
                )
            }
            val reframeSessions = parseArray(root.optJSONArray("reframeSessions")) { item ->
                val sessionId = item.getString("id")
                val messages = parseArray(item.optJSONArray("messages")) { msg ->
                    SessionMessage(
                        id = msg.getString("id"),
                        sessionId = sessionId,
                        role = msg.getString("role"),
                        content = msg.getString("content"),
                        sequence = msg.getInt("sequence"),
                        createdAt = parseIsoMillis(msg.getString("timestamp")),
                        promptVersion = msg.nullableString("promptVersion"),
                        modelVersion = msg.nullableString("modelVersion"),
                        sourceIds = parseStringArray(msg.optJSONArray("sourceIds")),
                    )
                }
                val explicitKind = item.nullableString("kind")
                val kind = explicitKind ?: if (messages.any {
                        it.role == "user" || it.role == "assistant"
                    }
                ) {
                    ReframeSession.KIND_COMPANION
                } else {
                    ReframeSession.KIND_REFRAME
                }
                ExportReframeSession(
                    session = ReframeSession(
                        id = sessionId,
                        userId = targetUserId,
                        checkInId = item.nullableString("checkInId"),
                        currentStep = item.getInt("currentStep"),
                        status = item.getString("status"),
                        promptVersion = item.nullableString("promptVersion"),
                        modelVersion = item.nullableString("modelVersion"),
                        startedAt = parseIsoMillis(item.getString("startedAt")),
                        completedAt = item.nullableString("completedAt")?.let(::parseIsoMillis),
                        kind = kind,
                    ),
                    messages = messages,
                )
            }
            // Enforce envelope journal flag: when includesJournal is false, never surface or write journal rows.
            val journalEntries = if (includesJournal) {
                parseArray(root.optJSONArray("journalEntries")) { item ->
                    JournalEntry(
                        id = item.getString("id"),
                        userId = targetUserId,
                        challenge = item.getString("challenge"),
                        reframe = item.getString("reframe"),
                        gratitude = item.getString("gratitude"),
                        createdAt = parseIsoMillis(item.getString("createdAt")),
                        updatedAt = parseIsoMillis(item.getString("updatedAt")),
                    )
                }
            } else {
                emptyList()
            }
            val microActions = parseArray(root.optJSONArray("microActions")) { item ->
                MicroAction(
                    id = item.getString("id"),
                    userId = targetUserId,
                    sessionId = item.nullableString("sessionId"),
                    title = item.getString("title"),
                    minutes = item.getInt("minutes"),
                    done = item.getBoolean("done"),
                    snoozedUntil = item.nullableString("snoozedUntil")?.let(::parseIsoMillis),
                    createdAt = parseIsoMillis(item.getString("createdAt")),
                    completedAt = item.nullableString("completedAt")?.let(::parseIsoMillis),
                )
            }
            val sessionSummaries = parseArray(root.optJSONArray("sessionSummaries")) { item ->
                SessionSummary(
                    id = item.getString("id"),
                    sessionId = item.getString("sessionId"),
                    userId = targetUserId,
                    summary = item.getString("summary"),
                    retentionUntil = parseIsoMillis(item.getString("retentionUntil")),
                    createdAt = parseIsoMillis(item.getString("createdAt")),
                )
            }
            val trustedContacts = parseArray(root.optJSONArray("trustedContacts")) { item ->
                TrustedContact(
                    id = item.getString("id"),
                    userId = targetUserId,
                    name = item.getString("name"),
                    phone = item.getString("phone"),
                    relationship = item.nullableString("relationship"),
                    createdAt = parseIsoMillis(item.getString("createdAt")),
                )
            }
            val consentRecords = parseArray(root.optJSONArray("consentRecords")) { item ->
                ConsentRecord(
                    id = item.getString("id"),
                    userId = targetUserId,
                    kind = item.getString("kind"),
                    policyVersion = item.getString("policyVersion"),
                    grantedAt = parseIsoMillis(item.getString("grantedAt")),
                    revokedAt = item.nullableString("revokedAt")?.let(::parseIsoMillis),
                )
            }
            BackupResult.Success(
                ExportSnapshot(
                    profile = profile,
                    checkIns = checkIns,
                    reframeSessions = reframeSessions,
                    journalEntries = journalEntries,
                    microActions = microActions,
                    sessionSummaries = sessionSummaries,
                    trustedContacts = trustedContacts,
                    safetyEvents = emptyList(),
                    consentRecords = consentRecords,
                ),
            )
        } catch (_: Exception) {
            BackupResult.Failure(BackupErrorCode.CORRUPT_BACKUP)
        }
    }

    fun countsOf(snapshot: ExportSnapshot, includesJournal: Boolean): BackupCounts = BackupCounts(
        checkIns = snapshot.checkIns.size,
        reframeSessions = snapshot.reframeSessions.size,
        sessionSummaries = snapshot.sessionSummaries.size,
        microActions = snapshot.microActions.size,
        journalEntries = if (includesJournal) snapshot.journalEntries.size else 0,
        trustedContacts = snapshot.trustedContacts.size,
        consentRecords = snapshot.consentRecords.size,
    )

    private fun parseProfile(obj: JSONObject): ExportProfile = ExportProfile(
        displayName = obj.getString("displayName"),
        email = obj.nullableString("email"),
        joinedAt = parseIsoMillis(obj.getString("joinedAt")),
        language = obj.getString("language"),
        reminderEnabled = obj.getBoolean("reminderEnabled"),
        reminderHour = obj.getInt("reminderHour"),
        memoryEnabled = obj.getBoolean("memoryEnabled"),
        memoryNote = obj.getString("memoryNote"),
    )

    private inline fun <T> parseArray(array: JSONArray?, mapper: (JSONObject) -> T): List<T> {
        if (array == null) return emptyList()
        return List(array.length()) { index -> mapper(array.getJSONObject(index)) }
    }

    private fun parseStringArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList(array.length()) {
            for (index in 0 until array.length()) {
                val value = array.opt(index) as? String
                if (!value.isNullOrBlank()) add(value)
            }
        }
    }

    private fun parseIsoMillis(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun JSONObject.nullableString(key: String): String? = if (!has(key) || isNull(key)) null else getString(key)
}
