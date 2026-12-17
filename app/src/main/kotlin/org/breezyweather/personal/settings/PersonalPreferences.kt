package org.breezyweather.personal.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import org.breezyweather.common.preference.Preference

/**
 * Switch preference item for personal fork configurable sources.
 */
class PersonalSwitchPreference(
    @StringRes override val titleId: Int,
    @StringRes val summaryOnId: Int,
    @StringRes val summaryOffId: Int,
    val checked: Boolean,
    val onValueChanged: (Boolean) -> Unit,
) : Preference

/**
 * Clickable action preference item for personal fork configurable sources (e.g. opening a key signup page).
 */
class PersonalActionPreference(
    @StringRes override val titleId: Int,
    @StringRes val summaryId: Int? = null,
    val onClick: () -> Unit,
) : Preference

fun openExternalUrl(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
