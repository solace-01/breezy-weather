package org.breezyweather.sources.personal.googleweather

import android.content.Context
import androidx.annotation.StringRes
import dagger.hilt.android.qualifiers.ApplicationContext
import org.breezyweather.BuildConfig
import org.breezyweather.R
import org.breezyweather.common.preference.EditTextPreference
import org.breezyweather.common.preference.ListPreference
import org.breezyweather.domain.settings.SourceConfigStore
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared configuration store for both [GoogleWeatherNextService] (`google_weathernext`)
 * and [GoogleMetNetService] (`google_metnet`), backed by the legacy `google_weather_personal`
 * store ID so existing saved API keys continue working with zero re-entry.
 */
@Singleton
class GoogleWeatherSharedConfig @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val config = SourceConfigStore(context, SHARED_CONFIG_ID)

    var apikey: String
        get() = config.getString(KEY_API_KEY, null)?.trim() ?: ""
        set(value) {
            config.edit().putString(KEY_API_KEY, value.trim()).apply()
        }

    var aiFallbackMode: String
        get() = config.getString(KEY_AI_FALLBACK, null)
            ?.takeIf { it in VALID_FALLBACK_MODES }
            ?: FALLBACK_ECMWF_AIFS
        set(value) {
            config.edit().putString(KEY_AI_FALLBACK, value).apply()
        }

    fun isAiFallbackEnabled(): Boolean = aiFallbackMode != FALLBACK_DISABLED

    fun getApiKeyOrDefault(): String {
        return apikey.ifBlank { BuildConfig.GOOGLE_WEATHER_PERSONAL_KEY.trim() }
    }

    fun buildApiKeyPreference(
        context: Context,
        @StringRes titleId: Int = R.string.personal_google_weather_api_key,
        @StringRes emptySummaryId: Int = R.string.personal_google_weather_demo_key_summary,
    ): EditTextPreference {
        return EditTextPreference(
            titleId = titleId,
            summary = { c, content ->
                if (content.trim().isEmpty()) {
                    c.getString(emptySummaryId)
                } else {
                    "••••••••"
                }
            },
            content = apikey,
            placeholder = context.getString(R.string.personal_google_weather_demo_key_placeholder),
            onValueChanged = { apikey = it }
        )
    }

    fun buildAiFallbackPreference(): ListPreference {
        return ListPreference(
            titleId = R.string.personal_google_weather_ai_backup,
            valueArrayId = R.array.personal_google_weather_ai_backup_values,
            nameArrayId = R.array.personal_google_weather_ai_backup_names,
            selectedKey = aiFallbackMode,
            onValueChanged = { aiFallbackMode = it }
        )
    }

    companion object {
        const val SHARED_CONFIG_ID = "google_weather_personal"
        const val GOOGLE_WEATHER_BASE_URL = "https://weather.googleapis.com/v1/"
        private const val KEY_API_KEY = "apikey"
        private const val KEY_AI_FALLBACK = "ai_fallback_mode"
        private const val FALLBACK_ECMWF_AIFS = "ecmwf_aifs"
        private const val FALLBACK_DISABLED = "disabled"
        private val VALID_FALLBACK_MODES = setOf(FALLBACK_ECMWF_AIFS, FALLBACK_DISABLED)

        fun migrateLegacySourceId(id: String): String {
            return if (id == SHARED_CONFIG_ID) GoogleWeatherNextService.SOURCE_ID else id
        }
    }
}
