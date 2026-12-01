package com.mindurset.app.di

import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.JournalRepository
import com.mindurset.app.domain.repository.LocalDataWiper
import com.mindurset.app.domain.repository.MicroActionRepository
import com.mindurset.app.domain.repository.OnboardingBaselineRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.ReminderScheduler
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.repository.SessionSummaryRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** The preference store MainActivity needs before Hilt field injection has run. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface PreferencesEntryPoint {
    fun preferencesStore(): PreferencesStore
}

/**
 * Dependencies for the debug/demo seed, which runs from a broadcast receiver or the demo
 * Application before any ViewModel exists. The released build compiles none of its callers.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SeedEntryPoint {
    fun sessionStore(): SessionStore

    fun checkInRepository(): CheckInRepository

    fun journalRepository(): JournalRepository

    fun sessionRepository(): SessionRepository

    fun sessionSummaryRepository(): SessionSummaryRepository

    fun microActionRepository(): MicroActionRepository

    fun safetyRepository(): SafetyRepository

    fun onboardingBaselineRepository(): OnboardingBaselineRepository

    fun preferencesStore(): PreferencesStore

    fun reminderScheduler(): ReminderScheduler

    fun localDataWiper(): LocalDataWiper
}

/** The reminder worker reads preferences through Hilt instead of the deleted AppContainer. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface ReminderWorkerEntryPoint {
    fun preferencesStore(): PreferencesStore
}
