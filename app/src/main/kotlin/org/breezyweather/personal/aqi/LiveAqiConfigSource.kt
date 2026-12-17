package org.breezyweather.personal.aqi

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.breezyweather.BuildConfig
import org.breezyweather.R
import org.breezyweather.common.preference.EditTextPreference
import org.breezyweather.common.preference.ListPreference
import org.breezyweather.common.preference.Preference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.Source
import org.breezyweather.domain.settings.SourceConfigStore
import org.breezyweather.personal.settings.PersonalActionPreference
import org.breezyweather.personal.settings.openExternalUrl
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Settings holder for optional real-time AQI station API keys (WAQI, OpenAQ v3, IQAir)
 * and search radius. Registered in [org.breezyweather.sources.SourceManager] so it appears
 * automatically under Settings -> Weather sources without polluting weather/AQI source pickers.
 */
@Singleton
class LiveAqiConfigSource @Inject constructor(
    @ApplicationContext context: Context,
) : Source, ConfigurableSource {

    override val id = "live_aqi_personal_config"
    override val name = "Live AQI Stations (Actual vs. Forecast)"

    private val config = SourceConfigStore(context, id)

    var waqiToken: String
        get() = config.getString(KEY_WAQI_TOKEN, null)?.trim() ?: ""
        set(value) {
            config.edit().putString(KEY_WAQI_TOKEN, value.trim()).apply()
        }

    var openAqApiKey: String
        get() = config.getString(KEY_OPENAQ_KEY, null)?.trim() ?: ""
        set(value) {
            config.edit().putString(KEY_OPENAQ_KEY, value.trim()).apply()
        }

    var iqAirApiKey: String
        get() = config.getString(KEY_IQAIR_KEY, null)?.trim() ?: ""
        set(value) {
            config.edit().putString(KEY_IQAIR_KEY, value.trim()).apply()
        }

    var searchRadiusKmKey: String
        get() = config.getString(KEY_RADIUS_KM, null)
            ?.takeIf { it in VALID_RADIUS_KEYS }
            ?: DEFAULT_RADIUS_KM
        set(value) {
            config.edit().putString(KEY_RADIUS_KM, value).apply()
        }

    fun getWaqiTokenOrDefault(): String {
        return waqiToken.ifBlank { BuildConfig.WAQI_PERSONAL_TOKEN.trim() }
    }

    fun getOpenAqKeyOrDefault(): String {
        return openAqApiKey.ifBlank { BuildConfig.OPENAQ_PERSONAL_KEY.trim() }
    }

    fun getIqAirKeyOrDefault(): String {
        return iqAirApiKey.ifBlank { BuildConfig.IQAIR_PERSONAL_KEY.trim() }
    }

    fun getPrimaryRadiusKm(): Int {
        return searchRadiusKmKey.toIntOrNull()?.takeIf { it in listOf(25, 50, 100) } ?: 50
    }

    fun getFallbackRadiusKm(): Int {
        return when (getPrimaryRadiusKm()) {
            25 -> 50
            50 -> 100
            else -> 100
        }
    }

    fun configFingerprint(): String {
        return listOf(
            getWaqiTokenOrDefault().isNotBlank(),
            getOpenAqKeyOrDefault().isNotBlank(),
            getIqAirKeyOrDefault().isNotBlank(),
            getPrimaryRadiusKm()
        ).joinToString("_")
    }

    override val isConfigured: Boolean = true
    override val isRestricted: Boolean = false

    override fun getPreferences(context: Context): List<Preference> {
        return listOf(
            EditTextPreference(
                titleId = R.string.personal_live_aqi_waqi_token,
                summary = ::maskedSummary,
                content = waqiToken,
                onValueChanged = { waqiToken = it }
            ),
            EditTextPreference(
                titleId = R.string.personal_live_aqi_openaq_key,
                summary = ::maskedSummary,
                content = openAqApiKey,
                onValueChanged = { openAqApiKey = it }
            ),
            EditTextPreference(
                titleId = R.string.personal_live_aqi_iqair_key,
                summary = { c, content ->
                    if (content.trim().isEmpty()) {
                        c.getString(R.string.personal_live_aqi_iqair_summary)
                    } else {
                        "••••••••"
                    }
                },
                content = iqAirApiKey,
                placeholder = context.getString(R.string.personal_live_aqi_iqair_placeholder),
                onValueChanged = { iqAirApiKey = it }
            ),
            PersonalActionPreference(
                titleId = R.string.personal_live_aqi_get_iqair_key_title,
                summaryId = R.string.personal_live_aqi_get_iqair_key_summary,
                onClick = { openExternalUrl(context, IQAIR_DASHBOARD_URL) }
            ),
            ListPreference(
                titleId = R.string.personal_live_aqi_radius,
                valueArrayId = R.array.personal_live_aqi_radius_values,
                nameArrayId = R.array.personal_live_aqi_radius_names,
                selectedKey = searchRadiusKmKey,
                onValueChanged = { searchRadiusKmKey = it }
            )
        )
    }

    private fun maskedSummary(context: Context, content: String): String {
        return if (content.trim().isEmpty()) {
            context.getString(R.string.personal_source_not_configured)
        } else {
            "••••••••"
        }
    }

    companion object {
        private const val KEY_WAQI_TOKEN = "waqi_token"
        private const val KEY_OPENAQ_KEY = "openaq_key"
        private const val KEY_IQAIR_KEY = "iqair_key"
        private const val KEY_RADIUS_KM = "search_radius_km"
        private const val DEFAULT_RADIUS_KM = "50"
        private const val IQAIR_DASHBOARD_URL = "https://dashboard.iqair.com/"
        private val VALID_RADIUS_KEYS = setOf("25", "50", "100")
    }
}
