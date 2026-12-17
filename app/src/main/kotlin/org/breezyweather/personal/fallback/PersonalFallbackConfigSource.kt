package org.breezyweather.personal.fallback

import android.content.Context
import org.breezyweather.R
import org.breezyweather.common.preference.Preference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.Source
import org.breezyweather.personal.settings.PersonalSwitchPreference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Exposes the `"Auto-fill missing metrics (UV, Pressure, Rain %)"` toggle inside
 * Settings -> Weather sources without appearing in weather source pickers.
 */
@Singleton
class PersonalFallbackConfigSource @Inject constructor(
    private val store: WeatherFallbackStore,
) : Source, ConfigurableSource {

    override val id = WeatherFallbackStore.CONFIG_ID
    override val name = "Missing-Metric Fallback (UV, Pressure, Rain %)"

    override val isConfigured: Boolean = true
    override val isRestricted: Boolean = false

    override fun getPreferences(context: Context): List<Preference> {
        return listOf(
            PersonalSwitchPreference(
                titleId = R.string.personal_fallback_enable_title,
                summaryOnId = R.string.personal_fallback_enable_on,
                summaryOffId = R.string.personal_fallback_enable_off,
                checked = store.isEnabled,
                onValueChanged = { store.isEnabled = it }
            )
        )
    }
}
