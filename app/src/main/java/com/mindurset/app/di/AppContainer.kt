package com.mindurset.app.di

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import com.mindurset.app.BuildConfig
import com.mindurset.app.data.local.BackupLocalStoreImpl
import com.mindurset.app.data.local.CheckInDraftStore
import com.mindurset.app.data.local.DataStoreCheckInDraftStore
import com.mindurset.app.data.local.DataStoreJournalDraftStore
import com.mindurset.app.data.local.JournalDraftStore
import com.mindurset.app.data.local.LocalDataWiperImpl
import com.mindurset.app.data.local.LocalUserIdMigrator
import com.mindurset.app.data.local.MindUrSetDatabase
import com.mindurset.app.data.prefs.DataStorePreferences
import com.mindurset.app.data.reminder.WorkManagerReminderScheduler
import com.mindurset.app.data.remote.GenerationClient
import com.mindurset.app.data.remote.SummaryWorker
import com.mindurset.app.data.remote.isNetworkAvailable
import com.mindurset.app.data.repository.AndroidFirebaseAuthGateway
import com.mindurset.app.data.repository.AndroidFirestoreBackupGateway
import com.mindurset.app.data.repository.AuthRepositoryImpl
import com.mindurset.app.data.repository.CheckInRepositoryImpl
import com.mindurset.app.data.repository.ConsentRepositoryImpl
import com.mindurset.app.data.repository.DashboardEffortRepository
import com.mindurset.app.data.repository.EncryptedBackupRepositoryImpl
import com.mindurset.app.data.repository.FirebaseAuthRepository
import com.mindurset.app.data.repository.JournalRepositoryImpl
import com.mindurset.app.data.repository.MemoryContextProviderImpl
import com.mindurset.app.data.repository.MicroActionRepositoryImpl
import com.mindurset.app.data.repository.OnboardingBaselineRepositoryImpl
import com.mindurset.app.data.repository.ProfileRepositoryImpl
import com.mindurset.app.data.repository.SafetyRepositoryImpl
import com.mindurset.app.data.repository.SessionRepositoryImpl
import com.mindurset.app.data.repository.SessionSummaryRepositoryImpl
import com.mindurset.app.data.repository.TrustedContactRepositoryImpl
import com.mindurset.app.domain.repository.AuthRepository
import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.ConsentRepository
import com.mindurset.app.domain.repository.EncryptedBackupRepository
import com.mindurset.app.domain.repository.JournalRepository
import com.mindurset.app.domain.repository.LocalDataWiper
import com.mindurset.app.domain.repository.MemoryContextProvider
import com.mindurset.app.domain.repository.MicroActionRepository
import com.mindurset.app.domain.repository.OnboardingBaselineRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.ProfileRepository
import com.mindurset.app.domain.repository.ReminderScheduler
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.repository.SessionSummaryRepository
import com.mindurset.app.domain.repository.TrustedContactRepository
import com.mindurset.app.domain.usecase.ExportLocalData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual dependency container: one object graph for the whole app, no annotation
 * processor. Screens receive what they need through their ViewModel.
 */
class AppContainer(context: Context) {
    private val database = MindUrSetDatabase.build(context)
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val preferences: DataStorePreferences = DataStorePreferences(context)

    val sessionStore: SessionStore = preferences

    val checkInDraftStore: CheckInDraftStore = DataStoreCheckInDraftStore(context)

    val journalDraftStore: JournalDraftStore = DataStoreJournalDraftStore(context)

    val generationClient: GenerationClient = GenerationClient(BuildConfig.GENERATION_BASE_URL)

    val preferencesStore: PreferencesStore = preferences

    val reminderScheduler: ReminderScheduler = WorkManagerReminderScheduler(context)

    private val localAuthRepository =
        AuthRepositoryImpl(
            accountDao = database.accountDao(),
            profileDao = database.profileDao(),
            journalDao = database.journalDao(),
            checkInDao = database.checkInDao(),
            sessionSummaryDao = database.sessionSummaryDao(),
            onboardingBaselineDao = database.onboardingBaselineDao(),
        )

    private val localUserIdMigrator = LocalUserIdMigrator(database = database, preferencesStore = preferences)

    val authRepository: AuthRepository =
        FirebaseAuthRepository(
            gateway = AndroidFirebaseAuthGateway(context),
            localFallback = localAuthRepository,
            hasNetwork = { isNetworkAvailable(context) },
            localUserIdMigrator = localUserIdMigrator,
        )

    val journalRepository: JournalRepository = JournalRepositoryImpl(database.journalDao())

    val checkInRepository: CheckInRepository = CheckInRepositoryImpl(database.checkInDao())

    val profileRepository: ProfileRepository = ProfileRepositoryImpl(database.profileDao())

    val sessionRepository: SessionRepository =
        SessionRepositoryImpl(
            sessionDao = database.reframeSessionDao(),
            messageDao = database.sessionMessageDao(),
        )

    val microActionRepository: MicroActionRepository = MicroActionRepositoryImpl(database.microActionDao())

    val sessionSummaryRepository: SessionSummaryRepository =
        SessionSummaryRepositoryImpl(database.sessionSummaryDao())

    val memoryContextProvider: MemoryContextProvider =
        MemoryContextProviderImpl(
            preferencesStore = preferencesStore,
            checkInRepository = checkInRepository,
            sessionRepository = sessionRepository,
            microActionRepository = microActionRepository,
            summaryRepository = sessionSummaryRepository,
        )

    val summaryWorker: SummaryWorker =
        SummaryWorker(
            generationClient = generationClient,
            summaryRepository = sessionSummaryRepository,
            preferencesStore = preferencesStore,
            scope = backgroundScope,
            sessionStore = sessionStore,
        )

    val dashboardEffortRepository: DashboardEffortRepository =
        DashboardEffortRepository(database.reframeSessionDao(), database.microActionDao())

    val safetyRepository: SafetyRepository = SafetyRepositoryImpl(database.safetyEventDao())

    val consentRepository: ConsentRepository = ConsentRepositoryImpl(database.consentRecordDao())

    val onboardingBaselineRepository: OnboardingBaselineRepository =
        OnboardingBaselineRepositoryImpl(database.onboardingBaselineDao())

    val trustedContactRepository: TrustedContactRepository =
        TrustedContactRepositoryImpl(database.trustedContactDao())

    val exportLocalData: ExportLocalData =
        ExportLocalData(
            sessionStore = sessionStore,
            profileRepository = profileRepository,
            preferencesStore = preferencesStore,
            checkInRepository = checkInRepository,
            sessionRepository = sessionRepository,
            journalRepository = journalRepository,
            microActionRepository = microActionRepository,
            sessionSummaryRepository = sessionSummaryRepository,
            trustedContactRepository = trustedContactRepository,
            safetyRepository = safetyRepository,
            consentRepository = consentRepository,
            appVersionName = BuildConfig.VERSION_NAME,
        )

    val localDataWiper: LocalDataWiper =
        LocalDataWiperImpl(
            database = database,
            preferencesStore = preferencesStore,
            summaryScheduler = summaryWorker,
            reminderScheduler = reminderScheduler,
        )

    private val backupLocalStore =
        BackupLocalStoreImpl(
            database = database,
            preferencesStore = preferencesStore,
        )

    val encryptedBackupRepository: EncryptedBackupRepository =
        EncryptedBackupRepositoryImpl(
            gateway = AndroidFirestoreBackupGateway(context),
            exportLocalData = exportLocalData,
            localStore = backupLocalStore,
            sessionStore = sessionStore,
            hasNetwork = { isNetworkAvailable(context) },
        )
}

val LocalAppContainer =
    staticCompositionLocalOf<AppContainer> {
        error("AppContainer is not provided")
    }
