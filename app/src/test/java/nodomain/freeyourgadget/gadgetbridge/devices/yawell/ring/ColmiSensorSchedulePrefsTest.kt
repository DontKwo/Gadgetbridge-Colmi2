package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ColmiSensorSchedulePrefsTest {

    @Test
    fun computeDueMetrics_respectsIntervalsAndLastRunTimes() {
        val nowMs = 10_000_000L
        val intervals = mapOf(
            ColmiSensorSchedulePrefs.Metric.HEART_RATE to 0,
            ColmiSensorSchedulePrefs.Metric.SPO2 to 30,
            ColmiSensorSchedulePrefs.Metric.STRESS to 60,
            ColmiSensorSchedulePrefs.Metric.HRV to 15,
            ColmiSensorSchedulePrefs.Metric.TEMPERATURE to 60
        )
        val lastRuns = mapOf(
            ColmiSensorSchedulePrefs.Metric.HEART_RATE to 0L,
            ColmiSensorSchedulePrefs.Metric.SPO2 to nowMs - (31 * 60_000L),      // due
            ColmiSensorSchedulePrefs.Metric.STRESS to nowMs - (10 * 60_000L),    // not due
            ColmiSensorSchedulePrefs.Metric.HRV to 0L,                           // never run -> due
            ColmiSensorSchedulePrefs.Metric.TEMPERATURE to nowMs - (60 * 60_000L) // exact boundary -> due
        )

        val due = ColmiSensorSchedulePrefs.computeDueMetrics(nowMs, intervals, lastRuns)
        assertEquals(
            listOf(
                ColmiSensorSchedulePrefs.Metric.SPO2,
                ColmiSensorSchedulePrefs.Metric.HRV,
                ColmiSensorSchedulePrefs.Metric.TEMPERATURE
            ),
            due
        )
    }

    @Test
    fun computeDueMetrics_returnsEmptyWhenAllOff() {
        val due = ColmiSensorSchedulePrefs.computeDueMetrics(
            10_000_000L,
            ColmiSensorSchedulePrefs.Metric.entries.associateWith { 0 },
            emptyMap()
        )
        assertTrue(due.isEmpty())
    }
}
