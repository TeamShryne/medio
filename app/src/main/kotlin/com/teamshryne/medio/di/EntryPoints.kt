package com.teamshryne.medio.di

import com.teamshryne.medio.core.cache.SyncRepository
import com.teamshryne.medio.core.db.AppDatabase
import com.teamshryne.medio.core.prefs.AppPrefs
import com.teamshryne.medio.core.session.MedioSession
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppEntryPoint {
    fun medioSession(): MedioSession
    fun prefs(): AppPrefs
    fun syncRepository(): SyncRepository
    fun database(): AppDatabase
}
