package com.mindurset.app.di

import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AppScope

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class NewId

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DeviceLanguage

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class Today
