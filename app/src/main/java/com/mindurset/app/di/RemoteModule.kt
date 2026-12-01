package com.mindurset.app.di

import com.mindurset.app.BuildConfig
import com.mindurset.app.data.remote.GenerationClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object RemoteModule {
    @Provides
    @Singleton
    fun provideGenerationClient(): GenerationClient = GenerationClient(
        baseUrl = BuildConfig.GENERATION_BASE_URL,
        clientToken = BuildConfig.CLIENT_TOKEN,
    )
}
