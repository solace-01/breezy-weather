package org.breezyweather.personal.alerts

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.NotificationManagerCompat.IMPORTANCE_HIGH
import androidx.core.content.ContextCompat
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Weather
import breezyweather.domain.weather.reference.WeatherCode
import org.breezyweather.R
import org.breezyweather.common.extensions.buildNotificationChannel
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.extensions.notificationBuilder
import org.breezyweather.common.extensions.notify
import org.breezyweather.common.extensions.toBitmap
import org.breezyweather.common.utils.helpers.IntentHelper
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.ui.theme.resource.ResourceHelper
import org.breezyweather.ui.theme.resource.ResourcesProviderFactory
import org.breezyweather.unit.formatting.UnitWidth
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Renders Google Weather–style clean notifications for 12-hour threshold alerts (and optional
 * compact Today/Tomorrow forecast summaries):
 * - Bold natural-language headline
 * - Single compact scannable subtitle with micro-emoji & location
 * - Crisp full-color large weather icon on the right + monochrome status-bar icon
 * - Rich expanded details (peak window, dual-model breakdown, honest source attribution)
 */
object ThresholdAlertNotifier {

    const val CHANNEL_ID = "threshold_alerts_12h"
    private const val DEFAULT_GROUP_ID = "group_breezy_weather"
    private const val GROUP_KEY_THRESHOLD_ALERTS = "breezy_solace_threshold_alerts_group"
    private const val ID_BASE = 41000
    private const val ID_RANGE = 8000
    private const val ID_DAILY_SUMMARY_BASE = 49100
    private const val ID_TEST = 49999

    fun createChannel(context: Context, groupId: String? = DEFAULT_GROUP_ID) {
        val channel = buildNotificationChannel(CHANNEL_ID, IMPORTANCE_HIGH) {
            setName(context.getString(R.string.personal_alerts_channel_name))
            setDescription(context.getString(R.string.personal_alerts_channel_description))
            if (!groupId.isNullOrEmpty()) {
                setGroup(groupId)
            }
        }
        NotificationManagerCompat.from(context).createNotificationChannelsCompat(listOf(channel))
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
    }

    fun notifyTrigger(
        context: Context,
        location: Location,
        trigger: ThresholdAlertTrigger,
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        createChannel(context)

        val peakTimeText = Date(trigger.peakTimestampEpochMs).getFormattedTime(
            location = location,
            context = context,
            twelveHour = context.is12Hour
        )
        val timeWindowText = formatTimeWindow(context, location, trigger, peakTimeText)
        val headline = ThresholdAlertEvaluator.formatGoogleHeadline(
            trigger = trigger,
            peakTimeText = peakTimeText,
            timeZone = location.timeZone
        )
        val subtitle = ThresholdAlertEvaluator.formatGoogleSubtitle(
            trigger = trigger,
            timeWindowText = timeWindowText
        )
        val expandedBody = ThresholdAlertEvaluator.formatExpandedBody(trigger, timeWindowText)

        val smallIconRes = when (trigger.metricType) {
            ThresholdMetricType.RAIN -> R.drawable.ic_precipitation
            ThresholdMetricType.UV -> R.drawable.ic_uv
            ThresholdMetricType.AQI -> R.drawable.ic_factory
        }
        val largeWeatherCode = when (trigger.metricType) {
            ThresholdMetricType.RAIN -> if (trigger.peakValue >= 15.0) WeatherCode.THUNDERSTORM else WeatherCode.RAIN
            ThresholdMetricType.UV -> WeatherCode.CLEAR
            ThresholdMetricType.AQI -> WeatherCode.HAZE
        }
        val largeIconBitmap = renderWeatherLargeIcon(largeWeatherCode, daytime = true)

        val notificationId = notificationId(location.formattedId, trigger.metricType)
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            IntentHelper.buildMainActivityIntent(location),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = context.notificationBuilder(CHANNEL_ID) {
            setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            setSmallIcon(smallIconRes)
            if (largeIconBitmap != null) {
                setLargeIcon(largeIconBitmap)
            }
            setContentTitle(headline)
            setContentText(subtitle)
            setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(headline)
                    .bigText("$subtitle\n\n$expandedBody")
            )
            setGroup(GROUP_KEY_THRESHOLD_ALERTS)
            setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)
            setAutoCancel(true)
            setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)
            setContentIntent(pendingIntent)
        }.build()

        context.notify(notificationId, notification)
        return true
    }

    fun sendTestNotification(
        context: Context,
        location: Location?,
        primaryModelName: String,
        secondaryModelName: String? = "Google MetNet Global",
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        createChannel(context)

        val placeName = location?.getPlace(context) ?: "Santo Tomas"
        val tz = location?.timeZone ?: TimeZone.getDefault()
        val samplePeakTs = System.currentTimeMillis() + 3L * ThresholdAlertEvaluator.HOUR_MS
        val sampleEndTs = samplePeakTs + 2L * ThresholdAlertEvaluator.HOUR_MS

        val primaryReading = RainModelPeakReading(
            modelId = LocationAlertConfig.DEFAULT_RAIN_PRIMARY_MODEL_ID,
            modelName = primaryModelName,
            shortName = ThresholdAlertEvaluator.shortModelLabel(primaryModelName),
            peakIntensityMmH = 4.2,
            peakProbPct = 80,
            probSourceName = ThresholdAlertRunner.OPEN_METEO_FALLBACK_LABEL,
            peakTimestampEpochMs = samplePeakTs,
            triggered = true
        )
        val secondaryReading = secondaryModelName?.takeIf { it.isNotBlank() }?.let { secName ->
            RainModelPeakReading(
                modelId = LocationAlertConfig.DEFAULT_RAIN_SECONDARY_MODEL_ID,
                modelName = secName,
                shortName = ThresholdAlertEvaluator.shortModelLabel(secName),
                peakIntensityMmH = 3.1,
                peakProbPct = 75,
                peakTimestampEpochMs = samplePeakTs,
                triggered = true
            )
        }

        val sampleTrigger = ThresholdAlertTrigger(
            locationId = location?.formattedId ?: "test",
            locationName = placeName,
            metricType = ThresholdMetricType.RAIN,
            modelName = primaryModelName,
            peakValue = 4.2,
            secondaryPeakValue = 80.0,
            peakTimestampEpochMs = samplePeakTs,
            isCurrent = false,
            windowStartEpochMs = samplePeakTs,
            windowEndEpochMs = sampleEndTs,
            matchedRuleText = "Threshold: ≥ 5.0 mm/h or ≥ 70% within 12h · Mode: Either model warns",
            rainPrimaryReading = primaryReading,
            rainSecondaryReading = secondaryReading,
            dualModelMode = if (secondaryReading != null) DualModelTriggerMode.EITHER else null,
            postPeakHint = "then cloudy",
            honestSourceAttribution = if (secondaryReading != null) {
                "$primaryModelName + ${secondaryReading.modelName} · Rain %: ${ThresholdAlertRunner.OPEN_METEO_FALLBACK_LABEL}"
            } else {
                "$primaryModelName (mm/h) · ${ThresholdAlertRunner.OPEN_METEO_FALLBACK_LABEL} (Rain %)"
            }
        )
        val peakTimeText = Date(samplePeakTs).getFormattedTime(
            location = location,
            context = context,
            twelveHour = context.is12Hour
        )
        val timeWindowText = formatTimeWindow(context, location, sampleTrigger, peakTimeText)
        val headline = ThresholdAlertEvaluator.formatGoogleHeadline(sampleTrigger, peakTimeText, tz)
        val subtitle = ThresholdAlertEvaluator.formatGoogleSubtitle(sampleTrigger, timeWindowText)
        val expandedBody = ThresholdAlertEvaluator.formatExpandedBody(sampleTrigger, timeWindowText)
        val largeIconBitmap = renderWeatherLargeIcon(WeatherCode.RAIN, daytime = true)

        val pendingIntent = PendingIntent.getActivity(
            context,
            ID_TEST,
            IntentHelper.buildMainActivityIntent(location),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = context.notificationBuilder(CHANNEL_ID) {
            setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            setSmallIcon(R.drawable.ic_precipitation)
            if (largeIconBitmap != null) {
                setLargeIcon(largeIconBitmap)
            }
            setContentTitle(headline)
            setContentText(subtitle)
            setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle("$headline (Preview)")
                    .bigText("$subtitle\n\n$expandedBody")
            )
            setGroup(GROUP_KEY_THRESHOLD_ALERTS)
            setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)
            setAutoCancel(true)
            setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)
            setContentIntent(pendingIntent)
        }.build()

        context.notify(ID_TEST, notification)
        return true
    }

    /**
     * Optional Google Weather–style compact Today / Tomorrow forecast summary notification.
     */
    fun notifyCompactDailySummary(
        context: Context,
        location: Location,
        weather: Weather,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        val todayIndex = weather.todayIndex ?: 0
        val today = weather.dailyForecast.getOrNull(todayIndex) ?: return false
        val tomorrow = weather.dailyForecast.getOrNull(todayIndex + 1)
        createChannel(context)

        val tempUnit = SettingsManager.getInstance(context).getTemperatureUnit(context)
        val place = location.getPlace(context)

        val todayHigh = today.day?.temperature?.temperature
            ?.formatMeasure(context, tempUnit, UnitWidth.NARROW, UnitWidth.NARROW)
        val todayLow = today.night?.temperature?.temperature
            ?.formatMeasure(context, tempUnit, UnitWidth.NARROW, UnitWidth.NARROW)
        val todayCond = today.day?.weatherText?.takeIf { it.isNotBlank() }
            ?: weather.current?.weatherText?.takeIf { it.isNotBlank() }
            ?: "Forecast"

        val nextRainHour = weather.hourlyForecast
            .firstOrNull {
                it.date.time in nowEpochMs..(nowEpochMs + 12L * ThresholdAlertEvaluator.HOUR_MS) &&
                    (it.precipitation?.total?.inMillimeters ?: 0.0) >= 0.5
            }
        val headline = if (nextRainHour != null) {
            val t = nextRainHour.date.getFormattedTime(location, context, context.is12Hour)
            "$todayCond · Rain around $t"
        } else {
            "$todayCond today in $place"
        }

        val tempRange = listOfNotNull(todayHigh, todayLow).joinToString(" / ")
        val maxRainProb = today.day?.precipitationProbability?.total?.inPercent?.toInt()
        val subtitleParts = buildList {
            if (tempRange.isNotEmpty()) add("🌡️ $tempRange")
            if (maxRainProb != null && maxRainProb > 0) add("💧 $maxRainProb%")
            add(place)
        }
        val subtitle = subtitleParts.joinToString(" · ")

        val expandedLines = buildList {
            add("Today: ${tempRange.ifEmpty { "—" }} · $todayCond")
            if (tomorrow != null) {
                val tomHigh = tomorrow.day?.temperature?.temperature
                    ?.formatMeasure(context, tempUnit, UnitWidth.NARROW, UnitWidth.NARROW)
                val tomLow = tomorrow.night?.temperature?.temperature
                    ?.formatMeasure(context, tempUnit, UnitWidth.NARROW, UnitWidth.NARROW)
                val tomRange = listOfNotNull(tomHigh, tomLow).joinToString(" / ")
                val tomCond = tomorrow.day?.weatherText?.takeIf { it.isNotBlank() } ?: ""
                val tomProb = tomorrow.day?.precipitationProbability?.total?.inPercent?.toInt()
                val tomDetail = buildList {
                    if (tomRange.isNotEmpty()) add(tomRange)
                    if (tomCond.isNotEmpty()) add(tomCond)
                    if (tomProb != null && tomProb > 0) add("💧 $tomProb%")
                }.joinToString(" · ")
                if (tomDetail.isNotEmpty()) {
                    add("Tomorrow: $tomDetail")
                }
            }
        }

        val weatherCode = nextRainHour?.weatherCode
            ?: today.day?.weatherCode
            ?: weather.current?.weatherCode
            ?: WeatherCode.PARTLY_CLOUDY
        val largeIcon = renderWeatherLargeIcon(weatherCode, daytime = true)
        val notifId = ID_DAILY_SUMMARY_BASE + ((location.formattedId.hashCode() and 0x7fffffff) % 800)
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            IntentHelper.buildMainActivityIntent(location),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = context.notificationBuilder(CHANNEL_ID) {
            setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            setSmallIcon(R.drawable.ic_cloud)
            if (largeIcon != null) {
                setLargeIcon(largeIcon)
            }
            setContentTitle(headline)
            setContentText(subtitle)
            setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(headline)
                    .bigText(expandedLines.joinToString("\n"))
            )
            setGroup(GROUP_KEY_THRESHOLD_ALERTS)
            setAutoCancel(true)
            setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)
            setContentIntent(pendingIntent)
        }.build()

        context.notify(notifId, notification)
        return true
    }

    private fun renderWeatherLargeIcon(
        weatherCode: WeatherCode,
        daytime: Boolean,
    ): Bitmap? {
        return runCatching {
            val provider = ResourcesProviderFactory.newInstance
            ResourceHelper.getWidgetNotificationIcon(
                provider = provider,
                code = weatherCode,
                dayTime = daytime,
                minimal = false,
                darkText = false
            ).toBitmap(128, 128)
        }.getOrNull()
    }

    private fun formatTimeWindow(
        context: Context,
        location: Location?,
        trigger: ThresholdAlertTrigger,
        peakTimeText: String,
    ): String {
        if (trigger.isCurrent) {
            if (ThresholdAlertEvaluator.shouldShowOngoingEndTime(trigger)) {
                val endText = Date(trigger.windowEndEpochMs).getFormattedTime(
                    location = location,
                    context = context,
                    twelveHour = context.is12Hour
                )
                if (endText.isNotBlank() && endText != peakTimeText) {
                    return context.getString(R.string.personal_alerts_time_now_until, endText)
                }
            }
            return context.getString(R.string.personal_alerts_time_now)
        }
        return if (trigger.windowEndEpochMs > trigger.windowStartEpochMs) {
            val startText = Date(trigger.windowStartEpochMs).getFormattedTime(
                location = location,
                context = context,
                twelveHour = context.is12Hour
            )
            val endText = Date(trigger.windowEndEpochMs).getFormattedTime(
                location = location,
                context = context,
                twelveHour = context.is12Hour
            )
            "$startText – $endText"
        } else {
            peakTimeText
        }
    }

    internal fun notificationId(locationId: String, metricType: ThresholdMetricType): Int {
        val hash = ((locationId.hashCode() * 31 + metricType.ordinal) and 0x7fffffff) % ID_RANGE
        return ID_BASE + hash
    }
}
