package com.mindurset.app.data.repository

import com.mindurset.app.domain.backup.BackupEnvelope
import com.mindurset.app.domain.backup.BackupErrorCode
import com.mindurset.app.domain.backup.BackupPreview
import com.mindurset.app.domain.backup.BackupResult
import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.ConsentRecord
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.MicroAction
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.model.SessionMessage
import com.mindurset.app.domain.model.SessionSummary
import com.mindurset.app.domain.model.TrustedContact
import com.mindurset.app.domain.model.UserProfile
import com.mindurset.app.domain.repository.BackupLocalStore
import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.ConsentRepository
import com.mindurset.app.domain.repository.JournalRepository
import com.mindurset.app.domain.repository.MicroActionRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.ProfileRepository
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.repository.SessionSummaryRepository
import com.mindurset.app.domain.repository.TrustedContactRepository
import com.mindurset.app.domain.usecase.ExportLocalData
import com.mindurset.app.domain.usecase.ExportSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedBackupRepositoryTest {
    private val fixedClock = 1_764_316_800_000L

    @Test
    fun `journal entries are excluded by default and included only when flag is set`() = runTest {
        val harness = BackupHarness(
            uid = "uid-1",
            checkIns = listOf(CheckIn("c-1", "uid-1", Emotion.CALM, 3, "Walk", 100L)),
            journals = listOf(JournalEntry("j-1", "uid-1", "Ch", "Rf", "Gr", 200L, 210L)),
            actions = listOf(MicroAction("a-1", "uid-1", null, "Breathe", 2, false, null, 300L, null)),
            sessions = listOf(ReframeSession("s-1", "uid-1", "c-1", 3, "completed", "p1", "m1", 400L, 450L)),
            messages = mapOf("s-1" to listOf(SessionMessage("m-1", "s-1", "thought", "Busy", 0, 410L))),
            summaries = listOf(SessionSummary("sum-1", "s-1", "uid-1", "Steady progress", 900_000L, 500L)),
            contacts = listOf(TrustedContact("tc-1", "uid-1", "Sam", "+628123", "Sister", 600L)),
            consents = listOf(ConsentRecord("con-1", "uid-1", "local_processing", "1.0", 50L, null)),
        )
        val repo = harness.repository()

        // Default excludes journal
        val defaultReceipt = (repo.createAndUploadBackup("pass phrase 1") as BackupResult.Success).value
        assertFalse(defaultReceipt.includesJournal)
        assertEquals(0, defaultReceipt.counts.journalEntries)
        assertFalse(harness.gateway.storedEnvelope!!.includesJournal)

        val defaultPreview = (repo.fetchAndDecryptPreview("pass phrase 1") as BackupResult.Success).value
        assertFalse(defaultPreview.includesJournal)
        assertEquals(0, defaultPreview.counts.journalEntries)
        assertTrue(defaultPreview.snapshot.journalEntries.isEmpty())

        // Applying restore with includesJournal = false inserts zero journal rows
        repo.applyRestore(defaultPreview)
        assertTrue(harness.localStore.journals.isEmpty())
        assertEquals(1, harness.localStore.checkIns.size)
        assertEquals(1, harness.localStore.microActions.size)
        assertEquals(1, harness.localStore.sessions.size)
        assertEquals(1, harness.localStore.messages.size)
        assertEquals(1, harness.localStore.summaries.size)
        assertEquals(1, harness.localStore.contacts.size)
        assertEquals(1, harness.localStore.consents.size)

        // Opting in includes journal
        val withJournalReceipt = (
            repo.createAndUploadBackup("pass phrase 1", includeJournal = true) as BackupResult.Success
            ).value
        assertTrue(withJournalReceipt.includesJournal)
        assertEquals(1, withJournalReceipt.counts.journalEntries)
        assertTrue(harness.gateway.storedEnvelope!!.includesJournal)

        val withJournalPreview = (repo.fetchAndDecryptPreview("pass phrase 1") as BackupResult.Success).value
        assertTrue(withJournalPreview.includesJournal)
        assertEquals(1, withJournalPreview.counts.journalEntries)

        repo.applyRestore(withJournalPreview)
        assertEquals(listOf("j-1"), harness.localStore.journals.keys.toList())
    }

    @Test
    fun `restore never writes journal rows when envelope has includesJournal false even if snapshot carries one`() =
        runTest {
            val harness = BackupHarness(uid = "uid-1")
            val repo = harness.repository()
            val forgedPreview = BackupPreview(
                createdAt = "2025-11-28T08:00:00Z",
                includesJournal = false,
                counts = com.mindurset.app.domain.backup.BackupCounts(0, 0, 0, 0, 0, 0, 0),
                snapshot = ExportSnapshot(
                    profile = null,
                    checkIns = emptyList(),
                    reframeSessions = emptyList(),
                    journalEntries = listOf(JournalEntry("j-injected", "uid-1", "a", "b", "c", 1L, 1L)),
                    microActions = emptyList(),
                    sessionSummaries = emptyList(),
                    trustedContacts = emptyList(),
                    safetyEvents = emptyList(),
                    consentRecords = emptyList(),
                ),
            )

            repo.applyRestore(forgedPreview)
            assertTrue(harness.localStore.journals.isEmpty())
        }

    @Test
    fun `size guard refuses payloads whose base64 ciphertext exceeds 900 KB without uploading or truncating`() =
        runTest {
            // Incompressible-ish note (~720 KB raw text -> >950 KB base64 ciphertext)
            val largeChars = CharArray(720_000) { idx -> ' ' + (idx * 37 + idx / 13) % 90 }
            val hugeNote = String(largeChars)
            val harness = BackupHarness(
                uid = "uid-1",
                checkIns = listOf(CheckIn("c-huge", "uid-1", Emotion.LOW, 5, hugeNote, 100L)),
            )
            val repo = harness.repository()

            val result = repo.createAndUploadBackup("strong passphrase")
            assertEquals(BackupResult.Failure(BackupErrorCode.PAYLOAD_TOO_LARGE), result)
            assertEquals(0, harness.gateway.uploadCount)
            assertNull(harness.gateway.storedEnvelope)
        }

    @Test
    fun `restore keeps existing rows by id untouched, never deletes device rows, and requires confirm`() = runTest {
        val harness = BackupHarness(
            uid = "uid-old",
            checkIns = listOf(
                CheckIn("ci-shared", "uid-old", Emotion.HAPPY, 9, "Backup version", 100L),
                CheckIn("ci-new", "uid-old", Emotion.CALM, 4, "From backup", 200L),
            ),
            summaries = listOf(
                SessionSummary("sum-1", "s-1", "uid-old", "Backup summary", 900_000L, 300L),
            ),
        )
        val repo = harness.repository()
        repo.createAndUploadBackup("my secret")

        // New device already has ci-shared with different local edits, plus ci-local-only and sum-local-only.
        harness.localStore.checkIns["ci-shared"] =
            CheckIn("ci-shared", "uid-old", Emotion.ANXIOUS, 6, "Local edits", 100L)
        harness.localStore.checkIns["ci-local"] = CheckIn("ci-local", "uid-old", Emotion.LOW, 5, "Only on device", 150L)
        harness.localStore.summaries["sum-local"] =
            SessionSummary("sum-local", "s-local", "uid-old", "Local summary", 900_000L, 400L)

        // Fetching and decrypting returns counts without mutating local store yet.
        val preview = (repo.fetchAndDecryptPreview("my secret") as BackupResult.Success).value
        assertEquals(2, preview.counts.checkIns)
        assertEquals(1, preview.counts.sessionSummaries)
        assertEquals(2, harness.localStore.checkIns.size)
        assertFalse(harness.localStore.checkIns.containsKey("ci-new"))

        // Explicit confirm merges missing rows and leaves existing rows untouched.
        repo.applyRestore(preview)
        assertEquals(3, harness.localStore.checkIns.size)
        assertEquals("Local edits", harness.localStore.checkIns["ci-shared"]?.note)
        assertEquals("From backup", harness.localStore.checkIns["ci-new"]?.note)
        assertNotNull(harness.localStore.checkIns["ci-local"])
        assertEquals(2, harness.localStore.summaries.size)
        assertNotNull(harness.localStore.summaries["sum-local"])
        assertNotNull(harness.localStore.summaries["sum-1"])
    }

    @Test
    fun `honest failures for missing firebase config, offline, missing doc, wrong passphrase, and unknown version`() =
        runTest {
            // No Firebase config
            val noFirebase = BackupHarness(uid = "uid-1", firebaseAvailable = false).repository()
            assertEquals(
                BackupResult.Failure(BackupErrorCode.FIREBASE_UNAVAILABLE),
                noFirebase.createAndUploadBackup("pass"),
            )
            assertEquals(
                BackupResult.Failure(BackupErrorCode.FIREBASE_UNAVAILABLE),
                noFirebase.fetchAndDecryptPreview("pass"),
            )

            // Offline
            val offline = BackupHarness(uid = "uid-1", online = false).repository()
            assertEquals(
                BackupResult.Failure(BackupErrorCode.NETWORK_UNAVAILABLE),
                offline.createAndUploadBackup("pass"),
            )
            assertEquals(
                BackupResult.Failure(BackupErrorCode.NETWORK_UNAVAILABLE),
                offline.fetchAndDecryptPreview("pass"),
            )

            // No backup document
            val emptyCloud = BackupHarness(uid = "uid-1")
            val emptyRepo = emptyCloud.repository()
            assertEquals(
                BackupResult.Failure(BackupErrorCode.NO_BACKUP_FOUND),
                emptyRepo.fetchAndDecryptPreview("pass"),
            )

            // Wrong passphrase -> no partial writes
            emptyRepo.createAndUploadBackup("correct pass")
            assertEquals(
                BackupResult.Failure(BackupErrorCode.WRONG_PASSPHRASE),
                emptyRepo.fetchAndDecryptPreview("wrong pass"),
            )
            assertTrue(emptyCloud.localStore.checkIns.isEmpty())

            // Unknown version
            emptyCloud.gateway.storedEnvelope =
                emptyCloud.gateway.storedEnvelope!!.copy(version = "mindurset-backup-v99")
            assertEquals(
                BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION),
                emptyRepo.fetchAndDecryptPreview("correct pass"),
            )
        }

    private inner class BackupHarness(
        private val uid: String,
        firebaseAvailable: Boolean = true,
        private val online: Boolean = true,
        private val checkIns: List<CheckIn> = emptyList(),
        private val sessions: List<ReframeSession> = emptyList(),
        private val messages: Map<String, List<SessionMessage>> = emptyMap(),
        private val journals: List<JournalEntry> = emptyList(),
        private val actions: List<MicroAction> = emptyList(),
        private val summaries: List<SessionSummary> = emptyList(),
        private val contacts: List<TrustedContact> = emptyList(),
        private val consents: List<ConsentRecord> = emptyList(),
    ) {
        val gateway = FakeFirestoreBackupGateway(firebaseAvailable = firebaseAvailable, currentUidValue = uid)
        val localStore = InMemoryBackupLocalStore()

        fun repository(): EncryptedBackupRepositoryImpl {
            val sessionStore = object : SessionStore {
                private val state = MutableStateFlow<SessionInfo?>(
                    SessionInfo(userId = uid, email = "test@example.com", isAnonymous = false, emailVerified = true),
                )
                override val session: StateFlow<SessionInfo?> = state.asStateFlow()
                override suspend fun current(): SessionInfo? = state.value
                override suspend fun signIn(session: SessionInfo) = Unit
                override suspend fun signOut() = Unit
            }
            val exporter = ExportLocalData(
                sessionStore = sessionStore,
                profileRepository = object : ProfileRepository {
                    override fun observe(userId: String): Flow<UserProfile?> =
                        flowOf(UserProfile(uid, "Alex", 10L, 19, false, "en"))
                    override suspend fun upsert(profile: UserProfile) = Unit
                    override suspend fun ensureProfile(userId: String, email: String) = Unit
                },
                preferencesStore = object : PreferencesStore {
                    override val reminderEnabled: Flow<Boolean> = flowOf(false)
                    override val reminderHour: Flow<Int> = flowOf(19)
                    override val language: Flow<String> = flowOf("en")
                    override val theme: Flow<String> = flowOf("light")
                    override val memoryEnabled: Flow<Boolean> = flowOf(true)
                    override val onboardingCompleted: Flow<Boolean> = flowOf(true)
                    override fun memoryNote(userId: String): Flow<String> = flowOf("")
                    override suspend fun setReminderEnabled(enabled: Boolean) = Unit
                    override suspend fun setReminderHour(hour: Int) = Unit
                    override suspend fun setLanguage(language: String) = Unit
                    override suspend fun setTheme(theme: String) = Unit
                    override suspend fun setMemoryEnabled(enabled: Boolean) = Unit
                    override suspend fun setOnboardingCompleted(completed: Boolean) = Unit
                    override suspend fun setMemoryNote(userId: String, note: String) = Unit
                },
                checkInRepository = object : CheckInRepository {
                    override fun observeAll(userId: String) = flowOf(checkIns)
                    override fun observeRecent(userId: String, sinceEpochMillis: Long) = flowOf(checkIns)
                    override fun count(userId: String) = flowOf(checkIns.size)
                    override suspend fun insert(checkIn: CheckIn) = Unit
                },
                sessionRepository = object : SessionRepository {
                    override suspend fun start(userId: String, checkInId: String?, now: Long) = error("unused")
                    override suspend fun findActive(userId: String): ReframeSession? = null
                    override suspend fun findById(id: String): ReframeSession? = null
                    override suspend fun all(userId: String): List<ReframeSession> = sessions
                    override suspend fun save(session: ReframeSession) = Unit
                    override suspend fun appendMessage(message: SessionMessage) = Unit
                    override suspend fun messages(sessionId: String): List<SessionMessage> =
                        messages[sessionId].orEmpty()
                },
                journalRepository = object : JournalRepository {
                    override fun observeAll(userId: String) = flowOf(journals)
                    override fun observeById(id: String) = flowOf(null)
                    override fun count(userId: String) = flowOf(journals.size)
                    override suspend fun upsert(entry: JournalEntry) = Unit
                    override suspend fun delete(id: String) = Unit
                },
                microActionRepository = object : MicroActionRepository {
                    override fun observeOpen(userId: String) = flowOf(actions)
                    override fun observeAll(userId: String) = flowOf(actions)
                    override suspend fun add(action: MicroAction) = Unit
                    override suspend fun markDone(id: String, at: Long) = Unit
                    override suspend fun snooze(id: String, until: Long) = Unit
                },
                sessionSummaryRepository = object : SessionSummaryRepository {
                    override fun observe(userId: String) = flowOf(summaries)
                    override suspend fun latest(userId: String, now: Long) = summaries
                    override suspend fun saveAndTrim(summary: SessionSummary, now: Long) = Unit
                    override suspend fun updateText(id: String, summary: String) = Unit
                    override suspend fun delete(id: String) = Unit
                    override suspend fun deleteAll(userId: String) = Unit
                    override suspend fun purgeExpired(now: Long) = Unit
                },
                trustedContactRepository = object : TrustedContactRepository {
                    override fun observe(userId: String) = flowOf(contacts)
                    override suspend fun upsert(contact: TrustedContact) = Unit
                    override suspend fun delete(id: String) = Unit
                },
                safetyRepository = object : SafetyRepository {
                    override suspend fun record(event: SafetyEvent) = Unit
                    override suspend fun countSince(userId: String, since: Long) = 0
                },
                consentRepository = object : ConsentRepository {
                    override fun observeAll(userId: String) = flowOf(consents)
                    override suspend fun find(userId: String, kind: String) = consents.firstOrNull()
                    override suspend fun grant(record: ConsentRecord) = Unit
                    override suspend fun revoke(id: String, at: Long) = Unit
                },
                appVersionName = "0.1.0",
                clock = { fixedClock },
            )
            return EncryptedBackupRepositoryImpl(
                gateway = gateway,
                exportLocalData = exporter,
                localStore = localStore,
                sessionStore = sessionStore,
                hasNetwork = { online },
                clock = { fixedClock },
                cpuDispatcher = Dispatchers.Unconfined,
            )
        }
    }
}

private class FakeFirestoreBackupGateway(
    private val firebaseAvailable: Boolean,
    private val currentUidValue: String?,
) : FirestoreBackupGateway {
    var storedEnvelope: BackupEnvelope? = null
    var uploadCount = 0

    override suspend fun isFirebaseAvailable(): Boolean = firebaseAvailable

    override suspend fun currentUid(): String? = if (firebaseAvailable) currentUidValue else null

    override suspend fun uploadLatestBackup(uid: String, envelope: BackupEnvelope): BackupResult<Unit> {
        uploadCount += 1
        storedEnvelope = envelope
        return BackupResult.Success(Unit)
    }

    override suspend fun fetchLatestBackup(uid: String): BackupResult<BackupEnvelope> {
        val env = storedEnvelope ?: return BackupResult.Failure(BackupErrorCode.NO_BACKUP_FOUND)
        if (env.version != BackupEnvelope.VERSION_V1) {
            return BackupResult.Failure(BackupErrorCode.UNSUPPORTED_VERSION)
        }
        return BackupResult.Success(env)
    }
}

private class InMemoryBackupLocalStore : BackupLocalStore {
    val checkIns = linkedMapOf<String, CheckIn>()
    val microActions = linkedMapOf<String, MicroAction>()
    val sessions = linkedMapOf<String, ReframeSession>()
    val messages = linkedMapOf<String, SessionMessage>()
    val summaries = linkedMapOf<String, SessionSummary>()
    val contacts = linkedMapOf<String, TrustedContact>()
    val consents = linkedMapOf<String, ConsentRecord>()
    val journals = linkedMapOf<String, JournalEntry>()

    override suspend fun insertMissing(userId: String, snapshot: ExportSnapshot, includeJournal: Boolean) {
        snapshot.checkIns.forEach { checkIns.putIfAbsent(it.id, it.copy(userId = userId)) }
        snapshot.microActions.forEach { microActions.putIfAbsent(it.id, it.copy(userId = userId)) }
        snapshot.reframeSessions.forEach { item ->
            sessions.putIfAbsent(item.session.id, item.session.copy(userId = userId))
            item.messages.forEach { messages.putIfAbsent(it.id, it) }
        }
        snapshot.sessionSummaries.forEach { summaries.putIfAbsent(it.id, it.copy(userId = userId)) }
        snapshot.trustedContacts.forEach { contacts.putIfAbsent(it.id, it.copy(userId = userId)) }
        snapshot.consentRecords.forEach { consents.putIfAbsent(it.id, it.copy(userId = userId)) }
        if (includeJournal) {
            snapshot.journalEntries.forEach { journals.putIfAbsent(it.id, it.copy(userId = userId)) }
        }
    }
}
