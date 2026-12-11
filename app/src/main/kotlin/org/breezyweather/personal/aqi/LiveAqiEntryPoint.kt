package org.breezyweather.personal.aqi

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.breezyweather.sources.SourceManager

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LiveAqiEntryPoint {
    fun liveAqiRepository(): LiveAqiRepository
    fun liveAqiConfigSource(): LiveAqiConfigSource
    fun sourceManager(): SourceManager
}
