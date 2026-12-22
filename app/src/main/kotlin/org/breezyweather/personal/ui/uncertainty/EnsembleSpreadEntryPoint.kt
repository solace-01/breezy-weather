package org.breezyweather.personal.ui.uncertainty

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.breezyweather.personal.ensemble.EnsembleCacheStore
import org.breezyweather.personal.fallback.WeatherFallbackStore
import org.breezyweather.sources.SourceManager

@EntryPoint
@InstallIn(SingletonComponent::class)
interface EnsembleSpreadEntryPoint {
    fun ensembleCacheStore(): EnsembleCacheStore
    fun sourceManager(): SourceManager
    fun weatherFallbackStore(): WeatherFallbackStore
}
