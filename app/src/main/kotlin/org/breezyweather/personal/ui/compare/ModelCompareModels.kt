package org.breezyweather.personal.ui.compare

enum class CompareHorizon(val hours: Int) {
    HOURS_24(24),
    HOURS_48(48),
}

enum class CompareMetric {
    PRECIPITATION,
    TEMPERATURE,
    WIND,
    UV,
    AIR_QUALITY,
}

enum class PrecipSubMode {
    AMOUNT_MM,
    PROBABILITY_PCT,
}

enum class ModelAgreementLevel {
    HIGH,
    MODERATE,
    LOW,
    INSUFFICIENT_DATA,
}

data class CompareModelOption(
    val compareId: String,
    val sourceId: String,
    val displayName: String,
    val isConfigured: Boolean,
    val supportsForecast: Boolean,
    val supportsAirQuality: Boolean,
    val parameterOverrides: Map<String, String> = emptyMap(),
)

data class RawModelHourlyPoint(
    val timestampEpochMs: Long,
    val temperatureC: Double? = null,
    val precipitationMm: Double? = null,
    val precipitationProbPct: Double? = null,
    val windSpeedMs: Double? = null,
    val uvIndex: Double? = null,
    val aqiIndex: Double? = null,
)

data class CachedModelForecast(
    val compareId: String,
    val fetchedAtEpochMs: Long,
    val points: List<RawModelHourlyPoint>,
)

sealed interface ModelFetchStatus {
    data object Idle : ModelFetchStatus
    data object Loading : ModelFetchStatus
    data class Loaded(
        val forecast: CachedModelForecast,
        val fromCache: Boolean,
    ) : ModelFetchStatus

    data class Error(
        val message: String,
        val needsConfig: Boolean = false,
    ) : ModelFetchStatus
}

data class AlignedModelSeries(
    val compareId: String,
    val displayName: String,
    val colorIndex: Int,
    val hourlyValues: Map<Long, Double>,
)

data class ModelSummaryRow(
    val compareId: String,
    val displayName: String,
    val colorIndex: Int,
    val next12hPeak: Double?,
    val next12hTotal: Double?,
    val next12hMin: Double?,
    val next12hSecondaryPeak: Double?,
    val next24hPeak: Double?,
    val next24hTotal: Double?,
    val next24hMin: Double?,
    val next24hSecondaryPeak: Double?,
)

data class AgreementSummary(
    val level: ModelAgreementLevel,
    val averageHourlySpread: Double?,
    val overlapHours: Int,
)

data class ModelCompareSnapshot(
    val windowStartMs: Long,
    val windowEndMs: Long,
    val canonicalSlotsMs: List<Long>,
    val alignedSeries: List<AlignedModelSeries>,
    val summaryRows: List<ModelSummaryRow>,
    val agreement: AgreementSummary,
)
