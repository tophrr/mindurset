package com.mindurset.app.di

import android.content.Context
import com.mindurset.app.BuildConfig
import com.mindurset.app.data.local.AccountDao
import com.mindurset.app.data.local.BackupLocalStoreImpl
import com.mindurset.app.data.local.CheckInDao
import com.mindurset.app.data.local.CheckInDraftStore
import com.mindurset.app.data.local.ConsentRecordDao
import com.mindurset.app.data.local.JournalDao
import com.mindurset.app.data.local.JournalDraftStore
import com.mindurset.app.data.local.LocalDataWiperImpl
import com.mindurset.app.data.local.LocalUserIdMigrator
import com.mindurset.app.data.local.MicroActionDao
import com.mindurset.app.data.local.MindUrSetDatabase
import com.mindurset.app.data.local.OnboardingBaselineDao
import com.mindurset.app.data.local.ProfileDao
import com.mindurset.app.data.local.ReframeSessionDao
import com.mindurset.app.data.local.SafetyEventDao
import com.mindurset.app.data.local.SessionMessageDao
import com.mindurset.app.data.local.SessionSummaryDao
import com.mindurset.app.data.local.TrustedContactDao
import com.mindurset.app.data.remote.GenerationClient
import com.mindurset.app.data.remote.SummaryWorker
import com.mindurset.app.data.remote.isNetworkAvailable
import com.mindurset.app.data.repository.AndroidFirebaseAuthGateway
import com.mindurset.app.data.repository.AndroidFirestoreBackupGateway
import com.mindurset.app.data.repository.AssetOfflineExerciseLibrary
import com.mindurset.app.data.repository.AuthRepositoryImpl
import com.mindurset.app.data.repository.CheckInDraftRepositoryImpl
import com.mindurset.app.data.repository.CheckInRepositoryImpl
import com.mindurset.app.data.repository.ConsentRepositoryImpl
import com.mindurset.app.data.repository.DashboardEffortRepository
import com.mindurset.app.data.repository.EncryptedBackupRepositoryImpl
import com.mindurset.app.data.repository.FirebaseAuthGateway
import com.mindurset.app.data.repository.FirebaseAuthRepository
import com.mindurset.app.data.repository.FirestoreBackupGateway
import com.mindurset.app.data.repository.JournalDraftRepositoryImpl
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
import com.mindurset.app.domain.repository.BackupLocalStore
import com.mindurset.app.domain.repository.CheckInDraftRepository
import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.ConsentRepository
import com.mindurset.app.domain.repository.EffortCompletions
import com.mindurset.app.domain.repository.EncryptedBackupRepository
import com.mindurset.app.domain.repository.JournalDraftRepository
import com.mindurset.app.domain.repository.JournalRepository
import com.mindurset.app.domain.repository.LocalDataWiper
import com.mindurset.app.domain.repository.MemoryContextProvider
import com.mindurset.app.domain.repository.MicroActionRepository
import com.mindurset.app.domain.repository.OfflineExerciseLibrary
import com.mindurset.app.domain.repository.OnboardingBaselineRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.ProfileRepository
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.repository.SessionSummaryRepository
import com.mindurset.app.domain.repository.SessionSummaryScheduler
import com.mindurset.app.domain.repository.TrustedContactRepository
import com.mindurset.app.domain.usecase.ExportLocalData
import com.mindurset.app.domain.usecase.FirstRunIdentityProvisioner
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object RepositoryModule {
    @Provides
    @Singleton
    fun provideLocalAuthRepository(
        accountDao: AccountDao,
        profileDao: ProfileDao,
        journalDao: JournalDao,
        checkInDao: CheckInDao,
        sessionSummaryDao: SessionSummaryDao,
        onboardingBaselineDao: OnboardingBaselineDao,
        now: () -> Long,
    ): AuthRepositoryImpl = AuthRepositoryImpl(
        accountDao = accountDao,
        profileDao = profileDao,
        journalDao = journalDao,
        checkInDao = checkInDao,
        sessionSummaryDao = sessionSummaryDao,
        onboardingBaselineDao = onboardingBaselineDao,
        now = now,
    )

    @Provides
    @Singleton
    fun provideLocalUserIdMigrator(
        database: MindUrSetDatabase,
        preferencesStore: PreferencesStore,
    ): LocalUserIdMigrator = LocalUserIdMigrator(database, preferencesStore)

    @Provides
    @Singleton
    fun provideFirebaseAuthGateway(@ApplicationContext context: Context): FirebaseAuthGateway =
        AndroidFirebaseAuthGateway(context)

    @Provides
    @Singleton
    fun provideAuthRepository(
        localAuthRepository: AuthRepositoryImpl,
        gateway: FirebaseAuthGateway,
        localUserIdMigrator: LocalUserIdMigrator,
        @ApplicationContext context: Context,
        now: () -> Long,
    ): AuthRepository = FirebaseAuthRepository(
        gateway = gateway,
        localFallback = localAuthRepository,
        hasNetwork = { isNetworkAvailable(context) },
        localUserIdMigrator = localUserIdMigrator,
        now = now,
    )

    @Provides
    @Singleton
    fun provideJournalRepository(journalDao: JournalDao): JournalRepository = JournalRepositoryImpl(journalDao)

    @Provides
    @Singleton
    fun provideCheckInRepository(checkInDao: CheckInDao): CheckInRepository = CheckInRepositoryImpl(checkInDao)

    @Provides
    @Singleton
    fun provideProfileRepository(profileDao: ProfileDao, now: () -> Long): ProfileRepository =
        ProfileRepositoryImpl(profileDao, now)

    @Provides
    @Singleton
    fun provideSessionRepository(
        sessionDao: ReframeSessionDao,
        messageDao: SessionMessageDao,
        now: () -> Long,
    ): SessionRepository = SessionRepositoryImpl(sessionDao, messageDao, now)

    @Provides
    @Singleton
    fun provideMicroActionRepository(microActionDao: MicroActionDao): MicroActionRepository =
        MicroActionRepositoryImpl(microActionDao)

    @Provides
    @Singleton
    fun provideSessionSummaryRepository(sessionSummaryDao: SessionSummaryDao): SessionSummaryRepository =
        SessionSummaryRepositoryImpl(sessionSummaryDao)

    @Provides
    @Singleton
    fun provideMemoryContextProvider(
        preferencesStore: PreferencesStore,
        checkInRepository: CheckInRepository,
        sessionRepository: SessionRepository,
        microActionRepository: MicroActionRepository,
        summaryRepository: SessionSummaryRepository,
        now: () -> Long,
    ): MemoryContextProvider = MemoryContextProviderImpl(
        preferencesStore = preferencesStore,
        checkInRepository = checkInRepository,
        sessionRepository = sessionRepository,
        microActionRepository = microActionRepository,
        summaryRepository = summaryRepository,
        now = now,
    )

    @Provides
    @Singleton
    fun provideSafetyRepository(safetyEventDao: SafetyEventDao): SafetyRepository = SafetyRepositoryImpl(safetyEventDao)

    @Provides
    @Singleton
    fun provideConsentRepository(consentRecordDao: ConsentRecordDao): ConsentRepository =
        ConsentRepositoryImpl(consentRecordDao)

    @Provides
    @Singleton
    fun provideOnboardingBaselineRepository(
        onboardingBaselineDao: OnboardingBaselineDao,
    ): OnboardingBaselineRepository = OnboardingBaselineRepositoryImpl(onboardingBaselineDao)

    @Provides
    @Singleton
    fun provideTrustedContactRepository(trustedContactDao: TrustedContactDao): TrustedContactRepository =
        TrustedContactRepositoryImpl(trustedContactDao)

    @Provides
    @Singleton
    fun provideCheckInDraftRepository(store: CheckInDraftStore): CheckInDraftRepository =
        CheckInDraftRepositoryImpl(store)

    @Provides
    @Singleton
    fun provideJournalDraftRepository(store: JournalDraftStore): JournalDraftRepository =
        JournalDraftRepositoryImpl(store)

    @Provides
    @Singleton
    fun provideEffortCompletions(
        reframeSessionDao: ReframeSessionDao,
        microActionDao: MicroActionDao,
    ): EffortCompletions = DashboardEffortRepository(reframeSessionDao, microActionDao)

    @Provides
    @Singleton
    fun provideExportLocalData(
        sessionStore: SessionStore,
        profileRepository: ProfileRepository,
        preferencesStore: PreferencesStore,
        checkInRepository: CheckInRepository,
        sessionRepository: SessionRepository,
        journalRepository: JournalRepository,
        microActionRepository: MicroActionRepository,
        sessionSummaryRepository: SessionSummaryRepository,
        trustedContactRepository: TrustedContactRepository,
        safetyRepository: SafetyRepository,
        consentRepository: ConsentRepository,
        now: () -> Long,
    ): ExportLocalData = ExportLocalData(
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
        clock = now,
    )

    @Provides
    @Singleton
    fun provideSummaryWorker(
        generationClient: GenerationClient,
        summaryRepository: SessionSummaryRepository,
        preferencesStore: PreferencesStore,
        sessionStore: SessionStore,
        @AppScope scope: CoroutineScope,
        now: () -> Long,
        @NewId newId: () -> String,
    ): SummaryWorker = SummaryWorker(
        generationClient = generationClient,
        summaryRepository = summaryRepository,
        preferencesStore = preferencesStore,
        scope = scope,
        sessionStore = sessionStore,
        now = now,
        newId = newId,
    )

    @Provides
    @Singleton
    fun provideSessionSummaryScheduler(worker: SummaryWorker): SessionSummaryScheduler = worker

    @Provides
    @Singleton
    fun provideLocalDataWiper(
        database: MindUrSetDatabase,
        preferencesStore: PreferencesStore,
        summaryScheduler: SessionSummaryScheduler,
        reminderScheduler: com.mindurset.app.domain.repository.ReminderScheduler,
    ): LocalDataWiper = LocalDataWiperImpl(
        database = database,
        preferencesStore = preferencesStore,
        summaryScheduler = summaryScheduler,
        reminderScheduler = reminderScheduler,
    )

    @Provides
    @Singleton
    fun provideBackupLocalStore(
        database: MindUrSetDatabase,
        preferencesStore: PreferencesStore,
        now: () -> Long,
    ): BackupLocalStore = BackupLocalStoreImpl(database, preferencesStore, now)

    @Provides
    @Singleton
    fun provideFirestoreBackupGateway(@ApplicationContext context: Context): FirestoreBackupGateway =
        AndroidFirestoreBackupGateway(context)

    @Provides
    @Singleton
    fun provideEncryptedBackupRepository(
        gateway: FirestoreBackupGateway,
        exportLocalData: ExportLocalData,
        localStore: BackupLocalStore,
        sessionStore: SessionStore,
        @ApplicationContext context: Context,
        now: () -> Long,
    ): EncryptedBackupRepository = EncryptedBackupRepositoryImpl(
        gateway = gateway,
        exportLocalData = exportLocalData,
        localStore = localStore,
        sessionStore = sessionStore,
        hasNetwork = { isNetworkAvailable(context) },
        clock = now,
    )

    @Provides
    @Singleton
    fun provideOfflineExerciseLibrary(@ApplicationContext context: Context): OfflineExerciseLibrary =
        AssetOfflineExerciseLibrary(context.assets)

    @Provides
    @Singleton
    fun provideFirstRunIdentityProvisioner(
        authRepository: AuthRepository,
        sessionStore: SessionStore,
        preferencesStore: PreferencesStore,
    ): FirstRunIdentityProvisioner = FirstRunIdentityProvisioner(
        authRepository = authRepository,
        sessionStore = sessionStore,
        preferencesStore = preferencesStore,
    )
}
