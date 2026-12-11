package org.breezyweather.personal.alerts

import breezyweather.data.location.LocationRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.breezyweather.sources.SourceManager

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ThresholdAlertEntryPoint {
    fun thresholdAlertStore(): ThresholdAlertStore
    fun thresholdAlertRunner(): ThresholdAlertRunner
    fun locationRepository(): LocationRepository
    fun sourceManager(): SourceManager
}
