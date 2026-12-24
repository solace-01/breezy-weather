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

        val tz = location.timeZone
        val twelveHour = context.is12Hour
        val peakTimeText = ThresholdAlertEvaluator.formatNaturalHour(
            epochMs = trigger.peakTimestampEpochMs,
            timeZone = tz,
            twelveHour = twelveHour
        )
        val timeWindowText = formatTimeWindow(context, tz, twelveHour, trigger, peakTimeText)
        val headline = ThresholdAlertEvaluator.formatGoogleHeadline(
            trigger = trigger,
            peakTimeText = peakTimeText,
            timeZone = tz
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
                    .bigText(expandedBody)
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
        val twelveHour = context.is12Hour
        val samplePeakTs = ThresholdAlertEvaluator.roundToNearestHourMs(
            System.currentTimeMillis() + 3L * ThresholdAlertEvaluator.HOUR_MS
        )
        val sampleEndTs = samplePeakTs + 2L * ThresholdAlertEvaluator.HOUR_MS

        val cleanPrimaryName = ThresholdAlertEvaluator.humanModelName(primaryModelName)
        val cleanSecondaryName = secondaryModelName?.takeIf { it.isNotBlank() }?.let {
            ThresholdAlertEvaluator.humanModelName(it)
        }

        val primaryReading = RainModelPeakReading(
            modelId = LocationAlertConfig.DEFAULT_RAIN_PRIMARY_MODEL_ID,
            modelName = cleanPrimaryName,
            shortName = ThresholdAlertEvaluator.shortModelLabel(cleanPrimaryName),
            peakIntensityMmH = 4.2,
            peakProbPct = 80,
            probSourceName = ThresholdAlertRunner.OPEN_METEO_FALLBACK_LABEL,
            peakTimestampEpochMs = samplePeakTs,
            triggered = true
        )
        val secondaryReading = cleanSecondaryName?.let { secName ->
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
            modelName = cleanPrimaryName,
            peakValue = 4.2,
            secondaryPeakValue = 80.0,
            peakTimestampEpochMs = samplePeakTs,
            isCurrent = false,
            windowStartEpochMs = samplePeakTs,
            windowEndEpochMs = sampleEndTs,
            matchedRuleText = "",
            rainPrimaryReading = primaryReading,
            rainSecondaryReading = secondaryReading,
            dualModelMode = if (secondaryReading != null) DualModelTriggerMode.EITHER else null,
            postPeakHint = "then cloudy",
            honestSourceAttribution = cleanPrimaryName
        )
        val peakTimeText = ThresholdAlertEvaluator.formatNaturalHour(samplePeakTs, tz, twelveHour)
        val timeWindowText = formatTimeWindow(context, tz, twelveHour, sampleTrigger, peakTimeText)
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
                    .setBigContentTitle(headline)
                    .bigText(expandedBody)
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
            val t = ThresholdAlertEvaluator.formatNaturalHour(
                epochMs = nextRainHour.date.time,
                timeZone = location.timeZone,
                twelveHour = context.is12Hour
            )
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

    /**
     * Renders a crisp, vivid full-color Google Weather–style ARGB_8888 bitmap for
     * `setLargeIcon(...)` so the right-side notification icon always pops cleanly on both light
     * and dark Xiaomi/HyperOS notification cards regardless of active icon pack.
     */
    private fun renderWeatherLargeIcon(
        weatherCode: WeatherCode,
        daytime: Boolean,
    ): Bitmap? {
        return runCatching {
            val size = 144
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

            // Soft circular tint backdrop for strong contrast on both light and dark HyperOS shades
            val badgeColors = when (weatherCode) {
                WeatherCode.CLEAR -> if (daytime) {
                    intArrayOf(0xFFFFF8E1.toInt(), 0xFFFFE082.toInt())
                } else {
                    intArrayOf(0xFF283593.toInt(), 0xFF1A237E.toInt())
                }
                WeatherCode.THUNDERSTORM, WeatherCode.THUNDER ->
                    intArrayOf(0xFF37474F.toInt(), 0xFF263238.toInt())
                WeatherCode.RAIN, WeatherCode.SLEET, WeatherCode.HAIL ->
                    intArrayOf(0xFFE3F2FD.toInt(), 0xFFBBDEFB.toInt())
                WeatherCode.HAZE, WeatherCode.FOG ->
                    intArrayOf(0xFFE0F2F1.toInt(), 0xFFB2DFDB.toInt())
                else ->
                    intArrayOf(0xFFE1F5FE.toInt(), 0xFFB3E5FC.toInt())
            }
            paint.shader = android.graphics.LinearGradient(
                0f, 0f, size.toFloat(), size.toFloat(),
                badgeColors[0], badgeColors[1],
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawCircle(size / 2f, size / 2f, size * 0.47f, paint)
            paint.shader = null

            fun drawSun(cx: Float, cy: Float, radius: Float) {
                paint.shader = android.graphics.RadialGradient(
                    cx - radius * 0.2f, cy - radius * 0.2f, radius * 1.25f,
                    intArrayOf(0xFFFFEE58.toInt(), 0xFFFFB300.toInt(), 0xFFFB8C00.toInt()),
                    floatArrayOf(0f, 0.65f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, radius, paint)
                paint.shader = null
            }

            fun drawCloud(cx: Float, cy: Float, scale: Float, darkStorm: Boolean = false) {
                val topColor = if (darkStorm) 0xFF78909C.toInt() else 0xFFFFFFFF.toInt()
                val bottomColor = if (darkStorm) 0xFF455A64.toInt() else 0xFFCFD8DC.toInt()
                paint.shader = android.graphics.LinearGradient(
                    cx, cy - 28f * scale, cx, cy + 20f * scale,
                    topColor, bottomColor,
                    android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx - 22f * scale, cy + 4f * scale, 18f * scale, paint)
                canvas.drawCircle(cx - 4f * scale, cy - 8f * scale, 24f * scale, paint)
                canvas.drawCircle(cx + 20f * scale, cy + 2f * scale, 17f * scale, paint)
                canvas.drawRoundRect(
                    cx - 38f * scale, cy + 2f * scale,
                    cx + 36f * scale, cy + 22f * scale,
                    12f * scale, 12f * scale,
                    paint
                )
                paint.shader = null
            }

            fun drawRaindrop(cx: Float, topY: Float, radius: Float) {
                val path = android.graphics.Path().apply {
                    moveTo(cx, topY)
                    quadTo(cx + radius * 1.4f, topY + radius * 1.6f, cx, topY + radius * 2.5f)
                    quadTo(cx - radius * 1.4f, topY + radius * 1.6f, cx, topY)
                    close()
                }
                paint.shader = android.graphics.LinearGradient(
                    cx, topY, cx, topY + radius * 2.5f,
                    0xFF42A5F5.toInt(), 0xFF1565C0.toInt(),
                    android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawPath(path, paint)
                paint.shader = null
            }

            when (weatherCode) {
                WeatherCode.CLEAR -> {
                    if (daytime) {
                        paint.color = 0x55FFD54F
                        canvas.drawCircle(size / 2f, size / 2f, 44f, paint)
                        drawSun(size / 2f, size / 2f, 34f)
                    } else {
                        paint.color = 0xFFFFE082.toInt()
                        canvas.drawCircle(size * 0.48f, size * 0.50f, 30f, paint)
                        paint.color = badgeColors[0]
                        canvas.drawCircle(size * 0.60f, size * 0.42f, 24f, paint)
                    }
                }
                WeatherCode.RAIN, WeatherCode.SLEET, WeatherCode.HAIL -> {
                    drawCloud(size * 0.50f, size * 0.42f, scale = 1.02f, darkStorm = false)
                    drawRaindrop(size * 0.34f, size * 0.66f, 8.5f)
                    drawRaindrop(size * 0.50f, size * 0.70f, 9.0f)
                    drawRaindrop(size * 0.66f, size * 0.66f, 8.5f)
                }
                WeatherCode.THUNDERSTORM, WeatherCode.THUNDER -> {
                    drawCloud(size * 0.50f, size * 0.40f, scale = 1.02f, darkStorm = true)
                    val bolt = android.graphics.Path().apply {
                        moveTo(size * 0.54f, size * 0.54f)
                        lineTo(size * 0.41f, size * 0.72f)
                        lineTo(size * 0.51f, size * 0.72f)
                        lineTo(size * 0.44f, size * 0.89f)
                        lineTo(size * 0.63f, size * 0.67f)
                        lineTo(size * 0.53f, size * 0.67f)
                        close()
                    }
                    paint.color = 0xFFFFD600.toInt()
                    canvas.drawPath(bolt, paint)
                    drawRaindrop(size * 0.30f, size * 0.67f, 7.0f)
                    drawRaindrop(size * 0.71f, size * 0.67f, 7.0f)
                }
                WeatherCode.HAZE, WeatherCode.FOG -> {
                    drawCloud(size * 0.50f, size * 0.40f, scale = 0.96f, darkStorm = false)
                    paint.strokeCap = android.graphics.Paint.Cap.ROUND
                    paint.strokeWidth = 8f
                    paint.color = 0xFF26A69A.toInt()
                    canvas.drawLine(size * 0.24f, size * 0.68f, size * 0.76f, size * 0.68f, paint)
                    paint.color = 0xFFFFB74D.toInt()
                    canvas.drawLine(size * 0.30f, size * 0.79f, size * 0.70f, size * 0.79f, paint)
                }
                else -> {
                    drawSun(size * 0.63f, size * 0.38f, 24f)
                    drawCloud(size * 0.46f, size * 0.55f, scale = 0.96f, darkStorm = false)
                }
            }
            bmp
        }.getOrNull()
    }

    private fun formatTimeWindow(
        context: Context,
        timeZone: TimeZone,
        twelveHour: Boolean,
        trigger: ThresholdAlertTrigger,
        peakTimeText: String,
    ): String {
        if (trigger.isCurrent) {
            if (ThresholdAlertEvaluator.shouldShowOngoingEndTime(trigger)) {
                val endText = ThresholdAlertEvaluator.formatNaturalHour(
                    epochMs = trigger.windowEndEpochMs,
                    timeZone = timeZone,
                    twelveHour = twelveHour
                )
                if (endText.isNotBlank() && endText != peakTimeText) {
                    return context.getString(R.string.personal_alerts_time_now_until, endText)
                }
            }
            return context.getString(R.string.personal_alerts_time_now)
        }
        return if (trigger.windowEndEpochMs > trigger.windowStartEpochMs) {
            ThresholdAlertEvaluator.formatNaturalHourWindow(
                startEpochMs = trigger.windowStartEpochMs,
                endEpochMs = trigger.windowEndEpochMs,
                timeZone = timeZone,
                twelveHour = twelveHour
            )
        } else {
            peakTimeText
        }
    }

    internal fun notificationId(locationId: String, metricType: ThresholdMetricType): Int {
        val hash = ((locationId.hashCode() * 31 + metricType.ordinal) and 0x7fffffff) % ID_RANGE
        return ID_BASE + hash
    }
}
