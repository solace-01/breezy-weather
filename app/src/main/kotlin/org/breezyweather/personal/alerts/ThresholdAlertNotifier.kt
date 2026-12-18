package org.breezyweather.personal.alerts

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.NotificationManagerCompat.IMPORTANCE_HIGH
import androidx.core.content.ContextCompat
import breezyweather.domain.location.model.Location
import org.breezyweather.R
import org.breezyweather.common.extensions.buildNotificationChannel
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.extensions.notificationBuilder
import org.breezyweather.common.extensions.notify
import org.breezyweather.common.utils.helpers.IntentHelper
import org.breezyweather.domain.location.model.getPlace
import java.util.Date

object ThresholdAlertNotifier {

    const val CHANNEL_ID = "threshold_alerts_12h"
    private const val DEFAULT_GROUP_ID = "group_breezy_weather"
    private const val GROUP_KEY_THRESHOLD_ALERTS = "breezy_solace_threshold_alerts_group"
    private const val ID_BASE = 41000
    private const val ID_RANGE = 8000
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
        val collapsedSummary = ThresholdAlertEvaluator.formatCollapsedSummary(trigger, peakTimeText)
        val expandedBody = ThresholdAlertEvaluator.formatExpandedBody(trigger, timeWindowText)

        val titleRes = when (trigger.metricType) {
            ThresholdMetricType.RAIN -> R.string.personal_alerts_notif_title_rain
            ThresholdMetricType.UV -> R.string.personal_alerts_notif_title_uv
            ThresholdMetricType.AQI -> R.string.personal_alerts_notif_title_aqi
        }
        val iconRes = when (trigger.metricType) {
            ThresholdMetricType.RAIN -> R.drawable.ic_precipitation
            ThresholdMetricType.UV -> R.drawable.ic_uv
            ThresholdMetricType.AQI -> R.drawable.ic_factory
        }

        val notificationId = notificationId(location.formattedId, trigger.metricType)
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            IntentHelper.buildMainActivityIntent(location),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = context.notificationBuilder(CHANNEL_ID) {
            setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            setSmallIcon(iconRes)
            setContentTitle(context.getString(titleRes, trigger.locationName))
            setContentText(collapsedSummary)
            setStyle(
                NotificationCompat.BigTextStyle()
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
        modelName: String,
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        createChannel(context)

        val placeName = location?.getPlace(context) ?: "Santo Tomas"
        val samplePeakTs = System.currentTimeMillis() + 3L * ThresholdAlertEvaluator.HOUR_MS
        val sampleEndTs = samplePeakTs + 2L * ThresholdAlertEvaluator.HOUR_MS
        val sampleTrigger = ThresholdAlertTrigger(
            locationId = location?.formattedId ?: "test",
            locationName = placeName,
            metricType = ThresholdMetricType.RAIN,
            modelName = modelName,
            peakValue = 12.4,
            secondaryPeakValue = 85.0,
            peakTimestampEpochMs = samplePeakTs,
            isCurrent = false,
            windowStartEpochMs = samplePeakTs,
            windowEndEpochMs = sampleEndTs,
            matchedRuleText = "Threshold: ≥ 5.0 mm/h within 12h"
        )
        val peakTimeText = Date(samplePeakTs).getFormattedTime(
            location = location,
            context = context,
            twelveHour = context.is12Hour
        )
        val timeWindowText = formatTimeWindow(context, location, sampleTrigger, peakTimeText)
        val collapsedSummary = ThresholdAlertEvaluator.formatCollapsedSummary(sampleTrigger, peakTimeText)
        val expandedBody = ThresholdAlertEvaluator.formatExpandedBody(sampleTrigger, timeWindowText)

        val pendingIntent = PendingIntent.getActivity(
            context,
            ID_TEST,
            IntentHelper.buildMainActivityIntent(location),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = context.notificationBuilder(CHANNEL_ID) {
            setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            setSmallIcon(R.drawable.ic_precipitation)
            setContentTitle(context.getString(R.string.personal_alerts_notif_title_test, placeName))
            setContentText(collapsedSummary)
            setStyle(
                NotificationCompat.BigTextStyle()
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
