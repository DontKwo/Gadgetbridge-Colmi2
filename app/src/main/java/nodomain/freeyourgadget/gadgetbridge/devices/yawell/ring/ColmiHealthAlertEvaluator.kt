package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHeartRateSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiSpo2SampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiTemperatureSampleProvider
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureUnit
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.LoggerFactory
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Evaluates post-sync Colmi ring health readings against user-configured thresholds,
 * optional personal baselines, bad-reading filters, cooldowns, and quiet hours.
 * Alerts arrive only after sync completion and are explicitly not medical monitoring.
 */
object ColmiHealthAlertEvaluator {

    private val LOG = LoggerFactory.getLogger(ColmiHealthAlertEvaluator::class.java)

    const val METRIC_HR_HIGH = "hr_high"
    const val METRIC_HR_LOW = "hr_low"
    const val METRIC_SPO2_LOW = "spo2_low"
    const val METRIC_TEMP_HIGH = "temp_high"
    const val METRIC_TEMP_LOW = "temp_low"

    val ALL_METRICS = listOf(METRIC_HR_HIGH, METRIC_HR_LOW, METRIC_SPO2_LOW, METRIC_TEMP_HIGH, METRIC_TEMP_LOW)

    const val MIN_BASELINE_SAMPLES = 10
    const val MAX_LATEST_AGE_MS = 24L * 60 * 60 * 1000
    private const val NOTIFICATION_TAG = "colmi_health_alert"
    private const val POST_SYNC_NOTICE = "Post-sync check only — not continuous or medical monitoring."

    data class TimedReading(val value: Double, val timestampMs: Long)

    data class Baseline(val mean: Double, val count: Int)

    data class MetricInput(
        val latestHr: TimedReading? = null,
        val hrBaseline: Baseline? = null,
        val latestSpo2: TimedReading? = null,
        val spo2Baseline: Baseline? = null,
        val latestTempC: TimedReading? = null,
        val tempBaseline: Baseline? = null
    )

    data class TriggeredAlert(
        val metricKey: String,
        val notificationId: Int,
        val title: String,
        val message: String
    )

    @JvmStatic
    fun isValidHeartRate(bpm: Int): Boolean = bpm in 30..220

    @JvmStatic
    fun isValidSpo2(spo2Pct: Int): Boolean = spo2Pct in 50..100

    @JvmStatic
    fun isValidTemperatureC(tempC: Float): Boolean = !tempC.isNaN() && !tempC.isInfinite() && tempC in 25.0f..43.0f

    @JvmStatic
    fun computeBaseline(values: List<Double>): Baseline? {
        if (values.size < MIN_BASELINE_SAMPLES) return null
        val mean = values.sum() / values.size
        return Baseline(mean = mean, count = values.size)
    }

    @JvmStatic
    fun isInQuietHours(
        nowMillis: Long,
        startHHmm: String,
        endHHmm: String,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Boolean {
        val startMin = parseHHmmMinutes(startHHmm) ?: return false
        val endMin = parseHHmmMinutes(endHHmm) ?: return false
        if (startMin == endMin) return false

        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
        val curMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return if (startMin < endMin) {
            curMin in startMin until endMin
        } else {
            curMin >= startMin || curMin < endMin
        }
    }

    private fun parseHHmmMinutes(hhmm: String): Int? {
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    @JvmStatic
    @JvmOverloads
    fun evaluateMetrics(
        nowMillis: Long,
        config: ColmiHealthAlertPrefs.Config,
        input: MetricInput,
        lastAlertTimestamps: Map<String, Long>,
        timeZone: TimeZone = TimeZone.getDefault(),
        useFahrenheit: Boolean = false
    ): List<TriggeredAlert> {
        if (!config.enabled) return emptyList()
        if (config.quietHoursEnabled && isInQuietHours(nowMillis, config.quietStart, config.quietEnd, timeZone)) {
            return emptyList()
        }

        val cooldownMs = config.cooldownMinutes.coerceAtLeast(1) * 60_000L
        val alerts = mutableListOf<TriggeredAlert>()

        fun inCooldown(metric: String): Boolean {
            val prev = lastAlertTimestamps[metric] ?: 0L
            return prev > 0L && (nowMillis - prev) < cooldownMs
        }

        fun isFresh(reading: TimedReading?): Boolean {
            return reading != null && reading.timestampMs <= nowMillis + 60_000L && (nowMillis - reading.timestampMs) <= MAX_LATEST_AGE_MS
        }

        // Heart rate
        val hrReading = input.latestHr
        if (hrReading != null && isFresh(hrReading)) {
            val bpm = hrReading.value.toInt()
            if (isValidHeartRate(bpm)) {
                val baseHr = input.hrBaseline
                val aboveBaseline = config.baselineEnabled && baseHr != null && bpm >= (baseHr.mean + config.hrBaselineDeltaBpm)
                val belowBaseline = config.baselineEnabled && baseHr != null && bpm <= (baseHr.mean - config.hrBaselineDeltaBpm)

                if ((bpm >= config.hrHighBpm || aboveBaseline) && !inCooldown(METRIC_HR_HIGH)) {
                    val reason = buildString {
                        if (bpm >= config.hrHighBpm) append("threshold >= ${config.hrHighBpm} bpm")
                        if (aboveBaseline) {
                            if (isNotEmpty()) append(" & ")
                            append(String.format(Locale.US, "%.0f bpm baseline + %d", baseHr!!.mean, config.hrBaselineDeltaBpm))
                        }
                    }
                    alerts.add(
                        TriggeredAlert(
                            metricKey = METRIC_HR_HIGH,
                            notificationId = 41001,
                            title = "High ring heart rate: $bpm bpm",
                            message = "Triggered by $reason. $POST_SYNC_NOTICE"
                        )
                    )
                }

                if ((bpm <= config.hrLowBpm || belowBaseline) && !inCooldown(METRIC_HR_LOW)) {
                    val reason = buildString {
                        if (bpm <= config.hrLowBpm) append("threshold <= ${config.hrLowBpm} bpm")
                        if (belowBaseline) {
                            if (isNotEmpty()) append(" & ")
                            append(String.format(Locale.US, "%.0f bpm baseline - %d", baseHr!!.mean, config.hrBaselineDeltaBpm))
                        }
                    }
                    alerts.add(
                        TriggeredAlert(
                            metricKey = METRIC_HR_LOW,
                            notificationId = 41002,
                            title = "Low ring heart rate: $bpm bpm",
                            message = "Triggered by $reason. $POST_SYNC_NOTICE"
                        )
                    )
                }
            }
        }

        // SpO2
        val spo2Reading = input.latestSpo2
        if (spo2Reading != null && isFresh(spo2Reading)) {
            val spo2 = spo2Reading.value.toInt()
            if (isValidSpo2(spo2)) {
                val baseSpo2 = input.spo2Baseline
                val belowBaseline = config.baselineEnabled && baseSpo2 != null && spo2 <= (baseSpo2.mean - config.spo2BaselineDeltaPct)
                if ((spo2 <= config.spo2LowPct || belowBaseline) && !inCooldown(METRIC_SPO2_LOW)) {
                    val reason = buildString {
                        if (spo2 <= config.spo2LowPct) append("threshold <= ${config.spo2LowPct}%")
                        if (belowBaseline) {
                            if (isNotEmpty()) append(" & ")
                            append(String.format(Locale.US, "%.1f%% baseline - %d%%", baseSpo2!!.mean, config.spo2BaselineDeltaPct))
                        }
                    }
                    alerts.add(
                        TriggeredAlert(
                            metricKey = METRIC_SPO2_LOW,
                            notificationId = 41003,
                            title = "Low ring SpO2: $spo2%",
                            message = "Triggered by $reason. $POST_SYNC_NOTICE"
                        )
                    )
                }
            }
        }

        // Skin Temperature (C)
        val tempReading = input.latestTempC
        if (tempReading != null && isFresh(tempReading)) {
            val tempC = tempReading.value.toFloat()
            if (isValidTemperatureC(tempC)) {
                val baseTemp = input.tempBaseline
                val delta = if (config.baselineEnabled && baseTemp != null) abs(tempC - baseTemp.mean) else 0.0
                val aboveBaseline = config.baselineEnabled && baseTemp != null && (tempC - baseTemp.mean) >= config.tempBaselineDeltaC
                val belowBaseline = config.baselineEnabled && baseTemp != null && (baseTemp.mean - tempC) >= config.tempBaselineDeltaC

                val tempUnitSuffix = if (useFahrenheit) "°F" else "°C"
                val displayTemp = if (useFahrenheit) tempC * 9f / 5f + 32f else tempC
                val displayHigh = if (useFahrenheit) config.tempHighC * 9f / 5f + 32f else config.tempHighC
                val displayLow = if (useFahrenheit) config.tempLowC * 9f / 5f + 32f else config.tempLowC
                val displayDelta = if (useFahrenheit) delta * 9.0 / 5.0 else delta
                val displayBase = if (useFahrenheit && baseTemp != null) baseTemp.mean * 9.0 / 5.0 + 32.0 else (baseTemp?.mean ?: 0.0)

                if ((tempC >= config.tempHighC || aboveBaseline) && !inCooldown(METRIC_TEMP_HIGH)) {
                    val reason = buildString {
                        if (tempC >= config.tempHighC) append(String.format(Locale.US, "threshold >= %.1f %s", displayHigh, tempUnitSuffix))
                        if (aboveBaseline) {
                            if (isNotEmpty()) append(" & ")
                            append(String.format(Locale.US, "+%.1f %s vs %.1f %s baseline", displayDelta, tempUnitSuffix, displayBase, tempUnitSuffix))
                        }
                    }
                    alerts.add(
                        TriggeredAlert(
                            metricKey = METRIC_TEMP_HIGH,
                            notificationId = 41004,
                            title = String.format(Locale.US, "High ring skin temp: %.1f %s", displayTemp, tempUnitSuffix),
                            message = "Triggered by $reason. $POST_SYNC_NOTICE"
                        )
                    )
                }

                if ((tempC <= config.tempLowC || belowBaseline) && !inCooldown(METRIC_TEMP_LOW)) {
                    val reason = buildString {
                        if (tempC <= config.tempLowC) append(String.format(Locale.US, "threshold <= %.1f %s", displayLow, tempUnitSuffix))
                        if (belowBaseline) {
                            if (isNotEmpty()) append(" & ")
                            append(String.format(Locale.US, "-%.1f %s vs %.1f %s baseline", displayDelta, tempUnitSuffix, displayBase, tempUnitSuffix))
                        }
                    }
                    alerts.add(
                        TriggeredAlert(
                            metricKey = METRIC_TEMP_LOW,
                            notificationId = 41005,
                            title = String.format(Locale.US, "Low ring skin temp: %.1f %s", displayTemp, tempUnitSuffix),
                            message = "Triggered by $reason. $POST_SYNC_NOTICE"
                        )
                    )
                }
            }
        }

        return alerts
    }

    @JvmStatic
    fun evaluateAfterSync(context: Context?, device: GBDevice?) {
        if (context == null || device == null) return
        val config = ColmiHealthAlertPrefs.loadConfig(device)
        if (!config.enabled) return

        val now = System.currentTimeMillis()
        val windowStart = now - config.baselineDays * 24L * 60 * 60 * 1000L

        val input = try {
            GBApplication.acquireDB().use { db ->
                val session = db.daoSession

                val hrSamples = ColmiHeartRateSampleProvider(device, session)
                    .getAllSamples(windowStart, now)
                    .filter { isValidHeartRate(it.heartRate) }
                val latestHr = hrSamples.maxByOrNull { it.timestamp }?.let {
                    TimedReading(it.heartRate.toDouble(), it.timestamp)
                }
                val hrBaseline = computeBaseline(hrSamples.map { it.heartRate.toDouble() })

                val spo2Samples = ColmiSpo2SampleProvider(device, session)
                    .getAllSamples(windowStart, now)
                    .filter { isValidSpo2(it.spo2) }
                val latestSpo2 = spo2Samples.maxByOrNull { it.timestamp }?.let {
                    TimedReading(it.spo2.toDouble(), it.timestamp)
                }
                val spo2Baseline = computeBaseline(spo2Samples.map { it.spo2.toDouble() })

                val tempSamples = ColmiTemperatureSampleProvider(device, session)
                    .getAllSamples(windowStart, now)
                    .filter { isValidTemperatureC(it.temperature) }
                val latestTemp = tempSamples.maxByOrNull { it.timestamp }?.let {
                    TimedReading(it.temperature.toDouble(), it.timestamp)
                }
                val tempBaseline = computeBaseline(tempSamples.map { it.temperature.toDouble() })

                MetricInput(
                    latestHr = latestHr,
                    hrBaseline = hrBaseline,
                    latestSpo2 = latestSpo2,
                    spo2Baseline = spo2Baseline,
                    latestTempC = latestTemp,
                    tempBaseline = tempBaseline
                )
            }
        } catch (e: Exception) {
            LOG.warn("Failed querying DB for Colmi health alert evaluation", e)
            return
        }

        val lastSent = ColmiHealthAlertPrefs.getLastAlertTimestamps(device)
        val useFahrenheit = try {
            GBApplication.getPrefs().temperatureUnit == TemperatureUnit.FAHRENHEIT
        } catch (_: Exception) {
            false
        }
        val triggered = evaluateMetrics(now, config, input, lastSent, TimeZone.getDefault(), useFahrenheit)
        if (triggered.isEmpty()) return

        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, ControlCenterv2::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        for (alert in triggered) {
            val notification = NotificationCompat.Builder(context, GB.NOTIFICATION_CHANNEL_ID_DEVICE_WARNINGS)
                .setSmallIcon(R.drawable.ic_warning)
                .setContentTitle(alert.title)
                .setContentText(alert.message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(alert.message))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            GB.notify(NOTIFICATION_TAG, alert.notificationId, notification, context)
            ColmiHealthAlertPrefs.recordAlertSent(device, alert.metricKey, now)
            LOG.info("Posted post-sync Colmi health alert [{}]: {}", alert.metricKey, alert.title)
        }
    }
}
