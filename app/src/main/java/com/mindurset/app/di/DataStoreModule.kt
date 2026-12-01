package com.mindurset.app.di

import android.content.Context
import com.mindurset.app.data.local.CheckInDraftStore
import com.mindurset.app.data.local.DataStoreCheckInDraftStore
import com.mindurset.app.data.local.DataStoreJournalDraftStore
import com.mindurset.app.data.local.JournalDraftStore
import com.mindurset.app.data.prefs.DataStorePreferences
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.SessionStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataStoreModule {
    @Provides
    @Singleton
    fun provideDataStorePreferences(@ApplicationContext context: Context): DataStorePreferences =
        DataStorePreferences(context)

    @Provides
    @Singleton
    fun provideSessionStore(preferences: DataStorePreferences): SessionStore = preferences

    @Provides
    @Singleton
    fun providePreferencesStore(preferences: DataStorePreferences): PreferencesStore = preferences

    @Provides
    @Singleton
    fun provideCheckInDraftStore(@ApplicationContext context: Context): CheckInDraftStore =
        DataStoreCheckInDraftStore(context)

    @Provides
    @Singleton
    fun provideJournalDraftStore(@ApplicationContext context: Context): JournalDraftStore =
        DataStoreJournalDraftStore(context)
}
