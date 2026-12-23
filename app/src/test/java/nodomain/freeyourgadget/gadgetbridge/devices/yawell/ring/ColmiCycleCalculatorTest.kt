package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.Calendar

class ColmiCycleCalculatorTest {

    private fun dayMs(year: Int, monthZeroBased: Int, day: Int): Long {
        return Calendar.getInstance().apply {
            set(year, monthZeroBased, day, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun predictsCycleAndFertileWindowFromLoggedStarts() {
        val s1 = dayMs(2026, Calendar.OCTOBER, 1)
        val s2 = dayMs(2026, Calendar.OCTOBER, 30) // 29d cycle
        val today = dayMs(2026, Calendar.NOVEMBER, 14) // Day 16

        val pred = ColmiCycleCalculator.predict(listOf(s1, s2), defaultCycleLengthDays = 28, periodLengthDays = 5, todayMs = today)
        assertEquals(29, pred.effectiveCycleLengthDays)
        assertEquals(16, pred.currentCycleDay)
        assertNotNull(pred.nextPeriodStartMs)
        assertEquals(ColmiCycleCalculator.addDays(s2, 29), pred.nextPeriodStartMs)
        assertEquals(ColmiCycleCalculator.addDays(pred.nextPeriodStartMs!!, -14), pred.ovulationDayMs)
    }

    @Test
    fun handlesEmptyHistoryGracefully() {
        val pred = ColmiCycleCalculator.predict(emptyList(), 28, 5, dayMs(2026, Calendar.NOVEMBER, 14))
        assertNull(pred.lastPeriodStartMs)
        assertNull(pred.nextPeriodStartMs)
        assertNull(pred.currentCycleDay)
    }
}
