package com.mindurset.app.di

import android.content.Context
import com.mindurset.app.data.local.AccountDao
import com.mindurset.app.data.local.CheckInDao
import com.mindurset.app.data.local.ConsentRecordDao
import com.mindurset.app.data.local.JournalDao
import com.mindurset.app.data.local.MicroActionDao
import com.mindurset.app.data.local.MindUrSetDatabase
import com.mindurset.app.data.local.OnboardingBaselineDao
import com.mindurset.app.data.local.ProfileDao
import com.mindurset.app.data.local.ReframeSessionDao
import com.mindurset.app.data.local.SafetyEventDao
import com.mindurset.app.data.local.SessionMessageDao
import com.mindurset.app.data.local.SessionSummaryDao
import com.mindurset.app.data.local.TrustedContactDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): MindUrSetDatabase = MindUrSetDatabase.build(context)

    @Provides
    fun provideAccountDao(database: MindUrSetDatabase): AccountDao = database.accountDao()

    @Provides
    fun provideProfileDao(database: MindUrSetDatabase): ProfileDao = database.profileDao()

    @Provides
    fun provideCheckInDao(database: MindUrSetDatabase): CheckInDao = database.checkInDao()

    @Provides
    fun provideJournalDao(database: MindUrSetDatabase): JournalDao = database.journalDao()

    @Provides
    fun provideReframeSessionDao(database: MindUrSetDatabase): ReframeSessionDao = database.reframeSessionDao()

    @Provides
    fun provideSessionMessageDao(database: MindUrSetDatabase): SessionMessageDao = database.sessionMessageDao()

    @Provides
    fun provideSessionSummaryDao(database: MindUrSetDatabase): SessionSummaryDao = database.sessionSummaryDao()

    @Provides
    fun provideMicroActionDao(database: MindUrSetDatabase): MicroActionDao = database.microActionDao()

    @Provides
    fun provideSafetyEventDao(database: MindUrSetDatabase): SafetyEventDao = database.safetyEventDao()

    @Provides
    fun provideTrustedContactDao(database: MindUrSetDatabase): TrustedContactDao = database.trustedContactDao()

    @Provides
    fun provideConsentRecordDao(database: MindUrSetDatabase): ConsentRecordDao = database.consentRecordDao()

    @Provides
    fun provideOnboardingBaselineDao(database: MindUrSetDatabase): OnboardingBaselineDao =
        database.onboardingBaselineDao()
}
