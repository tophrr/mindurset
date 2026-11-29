package com.mindurset.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

private val Context.journalDraftDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "journal_draft",
)

/**
 * Uncommitted reflection form state persisted locally so it survives process death.
 * Edits of an existing entry key the draft by [entryId] so they never leak into a new entry.
 */
data class JournalDraft(
    val entryId: String? = null,
    val challenge: String = "",
    val reframe: String = "",
    val gratitude: String = "",
    val updatedAtMillis: Long = 0L,
) {
    /** Serialises this draft into a compact JSON string for DataStore persistence. */
    fun toJson(): String = JSONObject().apply {
        if (entryId != null) put(KEY_ENTRY_ID, entryId)
        put(KEY_CHALLENGE, challenge)
        put(KEY_REFRAME, reframe)
        put(KEY_GRATITUDE, gratitude)
        put(KEY_UPDATED_AT, updatedAtMillis)
    }.toString()

    companion object {
        const val MAX_AGE_MILLIS = DRAFT_MAX_AGE_MILLIS

        private const val KEY_ENTRY_ID = "entry_id"
        private const val KEY_CHALLENGE = "challenge"
        private const val KEY_REFRAME = "reframe"
        private const val KEY_GRATITUDE = "gratitude"
        private const val KEY_UPDATED_AT = "updated_at"

        /**
         * Parses a serialised draft. Returns null when the input is blank or malformed.
         */
        fun fromJson(raw: String): JournalDraft? {
            if (raw.isBlank()) return null
            return try {
                val obj = JSONObject(raw)
                val entryId = if (obj.isNull(KEY_ENTRY_ID)) {
                    null
                } else {
                    obj.optString(KEY_ENTRY_ID, "").ifEmpty { null }
                }
                val challenge = if (obj.isNull(KEY_CHALLENGE)) "" else obj.optString(KEY_CHALLENGE, "")
                val reframe = if (obj.isNull(KEY_REFRAME)) "" else obj.optString(KEY_REFRAME, "")
                val gratitude = if (obj.isNull(KEY_GRATITUDE)) "" else obj.optString(KEY_GRATITUDE, "")
                val updatedAt = obj.optLong(KEY_UPDATED_AT, 0L)
                JournalDraft(
                    entryId = entryId,
                    challenge = challenge,
                    reframe = reframe,
                    gratitude = gratitude,
                    updatedAtMillis = updatedAt,
                )
            } catch (_: JSONException) {
                null
            }
        }
    }
}

/** Local store for in-progress reflection form drafts, keyed by entry id (null for a new entry). */
interface JournalDraftStore {
    suspend fun load(entryId: String?, nowMillis: Long): JournalDraft?

    suspend fun save(draft: JournalDraft)

    suspend fun clear(entryId: String?)
}

/**
 * DataStore-backed [JournalDraftStore] using a dedicated `journal_draft` preferences file.
 * Draft content is never logged (NFR-08).
 */
class DataStoreJournalDraftStore internal constructor(private val dataStore: DataStore<Preferences>) :
    JournalDraftStore {
    constructor(context: Context) : this(context.applicationContext.journalDraftDataStore)

    override suspend fun load(entryId: String?, nowMillis: Long): JournalDraft? {
        val key = preferenceKey(entryId)
        val raw = try {
            dataStore.data.first()[key]
        } catch (_: IOException) {
            null
        } ?: return null

        val draft = JournalDraft.fromJson(raw)
        if (draft == null || draft.entryId != entryId || isDraftExpired(draft.updatedAtMillis, nowMillis)) {
            clear(entryId)
            return null
        }
        return draft
    }

    override suspend fun save(draft: JournalDraft) {
        val key = preferenceKey(draft.entryId)
        dataStore.edit { prefs ->
            prefs[key] = draft.toJson()
        }
    }

    override suspend fun clear(entryId: String?) {
        val key = preferenceKey(entryId)
        dataStore.edit { prefs ->
            prefs.remove(key)
        }
    }

    internal companion object {
        fun preferenceKey(entryId: String?): Preferences.Key<String> = if (entryId == null) {
            stringPreferencesKey("journal_draft_new")
        } else {
            stringPreferencesKey("journal_draft_entry_$entryId")
        }
    }
}
