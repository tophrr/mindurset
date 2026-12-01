package com.mindurset.app.di

import com.mindurset.app.domain.usecase.SummariseDashboard
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /**
     * The app-lifetime scope used for work that is not tied to a screen, such as background
     * summarisation. ViewModels keep `viewModelScope` unless a test supplies its own.
     */
    @Provides
    @Singleton
    @AppScope
    fun provideAppScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Production ViewModels pass null here and fall back to `viewModelScope`; the parameter exists
     * so JVM tests can drive them with a test scope.
     */
    @Provides
    fun provideExternalScope(): CoroutineScope? = null

    @Provides
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    fun provideClock(): Clock = Clock.systemDefaultZone()

    @Provides
    fun provideZoneId(): ZoneId = ZoneId.systemDefault()

    @Provides
    fun provideNow(): () -> Long = System::currentTimeMillis

    @Provides
    @NewId
    fun provideNewId(): () -> String = { UUID.randomUUID().toString() }

    @Provides
    @DeviceLanguage
    fun provideDeviceLanguage(): () -> String = { Locale.getDefault().language }

    @Provides
    @Today
    fun provideToday(): () -> LocalDate = LocalDate::now

    @Provides
    fun provideSummariseDashboard(): SummariseDashboard = SummariseDashboard()
}
