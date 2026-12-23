package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ColmiHealthAlertEvaluatorTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun utcTime(hour: Int, minute: Int): Long {
        return Calendar.getInstance(utc).apply {
            set(2026, Calendar.JUNE, 15, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun filtersOutObviousBadReadings() {
        val now = utcTime(14, 0)
        val cfg = ColmiHealthAlertPrefs.Config(enabled = true, quietHoursEnabled = false)
        val badInput = ColmiHealthAlertEvaluator.MetricInput(
            latestHr = ColmiHealthAlertEvaluator.TimedReading(0.0, now),
            latestSpo2 = ColmiHealthAlertEvaluator.TimedReading(105.0, now),
            latestTempC = ColmiHealthAlertEvaluator.TimedReading(12.0, now)
        )
        assertTrue(ColmiHealthAlertEvaluator.evaluateMetrics(now, cfg, badInput, emptyMap(), utc).isEmpty())

        assertFalse(ColmiHealthAlertEvaluator.isValidHeartRate(25))
        assertFalse(ColmiHealthAlertEvaluator.isValidHeartRate(240))
        assertFalse(ColmiHealthAlertEvaluator.isValidSpo2(45))
        assertFalse(ColmiHealthAlertEvaluator.isValidTemperatureC(19.0f))
        assertFalse(ColmiHealthAlertEvaluator.isValidTemperatureC(45.0f))
    }

    @Test
    fun triggersAbsoluteThresholdAlertsWithPostSyncDisclaimer() {
        val now = utcTime(14, 0)
        val cfg = ColmiHealthAlertPrefs.Config(
            enabled = true,
            hrHighBpm = 120,
            hrLowBpm = 45,
            spo2LowPct = 90,
            tempHighC = 37.8f,
            quietHoursEnabled = false
        )
        val input = ColmiHealthAlertEvaluator.MetricInput(
            latestHr = ColmiHealthAlertEvaluator.TimedReading(135.0, now - 60_000L),
            latestSpo2 = ColmiHealthAlertEvaluator.TimedReading(88.0, now - 60_000L),
            latestTempC = ColmiHealthAlertEvaluator.TimedReading(38.1, now - 60_000L)
        )
        val alerts = ColmiHealthAlertEvaluator.evaluateMetrics(now, cfg, input, emptyMap(), utc)
        assertEquals(3, alerts.size)
        assertEquals(
            setOf(
                ColmiHealthAlertEvaluator.METRIC_HR_HIGH,
                ColmiHealthAlertEvaluator.METRIC_SPO2_LOW,
                ColmiHealthAlertEvaluator.METRIC_TEMP_HIGH
            ),
            alerts.map { it.metricKey }.toSet()
        )
        assertTrue(alerts.all { it.message.contains("not continuous or medical monitoring", ignoreCase = true) })
    }

    @Test
    fun personalBaselineTriggersOnlyWithAtLeastTenSamples() {
        val now = utcTime(14, 0)
        val cfg = ColmiHealthAlertPrefs.Config(
            enabled = true,
            hrHighBpm = 150,
            baselineEnabled = true,
            hrBaselineDeltaBpm = 20,
            quietHoursEnabled = false
        )

        assertNull(ColmiHealthAlertEvaluator.computeBaseline(List(9) { 62.0 }))
        val baseline = ColmiHealthAlertEvaluator.computeBaseline(List(12) { 62.0 })
        val input = ColmiHealthAlertEvaluator.MetricInput(
            latestHr = ColmiHealthAlertEvaluator.TimedReading(85.0, now),
            hrBaseline = baseline
        )
        val alerts = ColmiHealthAlertEvaluator.evaluateMetrics(now, cfg, input, emptyMap(), utc)
        assertEquals(1, alerts.size)
        assertEquals(ColmiHealthAlertEvaluator.METRIC_HR_HIGH, alerts[0].metricKey)
        assertTrue(alerts[0].message.contains("baseline"))
    }

    @Test
    fun respectsPerMetricCooldownAndQuietHours() {
        val cfg = ColmiHealthAlertPrefs.Config(
            enabled = true,
            hrHighBpm = 120,
            cooldownMinutes = 60,
            quietHoursEnabled = true,
            quietStart = "22:00",
            quietEnd = "07:00"
        )
        val nightNow = utcTime(23, 30)
        val dayNow = utcTime(10, 0)
        val inputNight = ColmiHealthAlertEvaluator.MetricInput(
            latestHr = ColmiHealthAlertEvaluator.TimedReading(135.0, nightNow)
        )
        assertTrue(ColmiHealthAlertEvaluator.evaluateMetrics(nightNow, cfg, inputNight, emptyMap(), utc).isEmpty())

        val inputDay = ColmiHealthAlertEvaluator.MetricInput(
            latestHr = ColmiHealthAlertEvaluator.TimedReading(135.0, dayNow)
        )
        val recentCooldown = mapOf(ColmiHealthAlertEvaluator.METRIC_HR_HIGH to (dayNow - 30 * 60_000L))
        assertTrue(ColmiHealthAlertEvaluator.evaluateMetrics(dayNow, cfg, inputDay, recentCooldown, utc).isEmpty())

        val expiredCooldown = mapOf(ColmiHealthAlertEvaluator.METRIC_HR_HIGH to (dayNow - 65 * 60_000L))
        assertEquals(1, ColmiHealthAlertEvaluator.evaluateMetrics(dayNow, cfg, inputDay, expiredCooldown, utc).size)
    }

    @Test
    fun ignoresStaleReadingsOlderThan24Hours() {
        val now = utcTime(14, 0)
        val cfg = ColmiHealthAlertPrefs.Config(enabled = true, hrHighBpm = 120, quietHoursEnabled = false)
        val stale = ColmiHealthAlertEvaluator.MetricInput(
            latestHr = ColmiHealthAlertEvaluator.TimedReading(145.0, now - ColmiHealthAlertEvaluator.MAX_LATEST_AGE_MS - 10_000L)
        )
        assertTrue(ColmiHealthAlertEvaluator.evaluateMetrics(now, cfg, stale, emptyMap(), utc).isEmpty())
    }
}
