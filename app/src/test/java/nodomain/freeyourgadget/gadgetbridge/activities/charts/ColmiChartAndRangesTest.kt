package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.graphics.Color
import nodomain.freeyourgadget.gadgetbridge.activities.charts.heartrate.HeartRateChartData
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.AxisSide
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.AxisSpec
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartPoint
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartSeries
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartSpec
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartValueFormat
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.LineCurve
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.SeriesStyle
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ColmiChartAndRangesTest {

    private val baseSpec = ChartSpec(
        series = listOf(
            ChartSeries(
                key = "hr",
                label = "HR",
                points = listOf(
                    ChartPoint(100.0, 62.0),
                    ChartPoint(200.0, 74.0),
                    ChartPoint(300.0, 118.0),
                    ChartPoint(400.0, 68.0),
                ),
                style = SeriesStyle.Line(Color.RED, curve = LineCurve.FLAT_AT_POINTS, showPoints = false, showLine = true, filled = true),
            )
        ),
        xAxis = AxisSpec(format = ChartValueFormat.TIME_OF_DAY, minimum = 0.0, maximum = 500.0),
        yAxis = AxisSpec(format = ChartValueFormat.INTEGER, minimum = 10.0, maximum = 250.0),
    )

    @Test
    fun applyLineStyleSwitchesDotsLinearAndPolynomial() {
        val dots = ColmiChartPrefs.applyLineStyle(baseSpec, ColmiChartPrefs.LineStyle.DOTS_ONLY)
        val dotStyle = dots.series.first().style as SeriesStyle.Line
        assertFalse(dotStyle.showLine)
        assertTrue(dotStyle.showPoints)
        assertFalse(dotStyle.filled)

        val linear = ColmiChartPrefs.applyLineStyle(baseSpec, ColmiChartPrefs.LineStyle.LINEAR)
        val linearStyle = linear.series.first().style as SeriesStyle.Line
        assertTrue(linearStyle.showLine)
        assertTrue(linearStyle.showPoints)
        assertEquals(LineCurve.STRAIGHT, linearStyle.curve)

        val poly = ColmiChartPrefs.applyLineStyle(baseSpec, ColmiChartPrefs.LineStyle.POLYNOMIAL)
        val polyStyle = poly.series.first().style as SeriesStyle.Line
        assertTrue(polyStyle.showLine)
        assertTrue(polyStyle.showPoints)
        assertEquals(LineCurve.SMOOTH, polyStyle.curve)
    }

    @Test
    fun computeVisibleYBoundsTightlyFitsVisibleWindowAndSkipsStages() {
        val fullBounds = ColmiChartPrefs.computeVisibleYBounds(baseSpec, AxisSide.START, 0.0, 500.0)
        assertNotNull(fullBounds)
        // Data spans 62..118, padded slightly below 62 and above 118 without cutting off anything
        assertTrue(fullBounds!!.first < 62.0 && fullBounds.first >= 45.0)
        assertTrue(fullBounds.second > 118.0 && fullBounds.second <= 135.0)

        // Zoomed to [50, 220] only covers 62..74, should zoom way tighter!
        val zoomedBounds = ColmiChartPrefs.computeVisibleYBounds(baseSpec, AxisSide.START, 50.0, 220.0)
        assertNotNull(zoomedBounds)
        assertTrue(zoomedBounds!!.first < 62.0)
        assertTrue(zoomedBounds.second > 74.0 && zoomedBounds.second < 85.0)

        val stageSpec = ChartSpec(
            series = listOf(ChartSeries("stages", "", listOf(ChartPoint(1.0, 1.0)), SeriesStyle.Stages(listOf(Color.BLUE))))
        )
        assertNull(ColmiChartPrefs.computeVisibleYBounds(stageSpec, AxisSide.START, null, null))
    }

    @Test
    fun heartRateChartDataHonorsExplicitMinMaxAxisBounds() {
        val spec = HeartRateChartData.daySpec(
            startTs = 1000L,
            sampleSeconds = longArrayOf(1100L, 1200L),
            bpm = intArrayOf(65, 85),
            maxGapSeconds = 600,
            average = 75,
            showAverage = true,
            label = "HR",
            color = Color.RED,
            averageColor = Color.GRAY,
            yAxisMin = 45.0,
            yAxisMax = 165.0,
        )
        assertEquals(45.0, spec.yAxis.minimum)
        assertEquals(165.0, spec.yAxis.maximum)
    }

    @Test
    fun healthRangesPersonalizesByAgeAndUnit() {
        val profile = ColmiHealthRanges.ProfileContext(
            ageYears = 30,
            gender = 1,
            heightCm = 178,
            weightKg = 74,
            temperatureUnit = TemperatureUnit.FAHRENHEIT,
        )
        assertEquals(187, ColmiHealthRanges.estimatedMaxHeartRate(30))
        val focused = ColmiHealthRanges.buildCards(profile, ColmiHealthRanges.MetricTopic.TEMPERATURE)
        assertEquals(1, focused.size)
        assertEquals(ColmiHealthRanges.MetricTopic.TEMPERATURE, focused.first().topic)
        assertTrue(focused.first().healthyRange.contains("°F"))

        val allCards = ColmiHealthRanges.buildCards(profile, ColmiHealthRanges.MetricTopic.ALL)
        assertEquals(7, allCards.size)
        assertTrue(allCards.any { it.topic == ColmiHealthRanges.MetricTopic.HEART_RATE && it.healthyRange.contains("187 bpm") })
        assertEquals(ColmiHealthRanges.MetricTopic.HRV, ColmiHealthRanges.topicFromWidgetId("hrv"))
        assertEquals(ColmiHealthRanges.StatusTone.IN_RANGE, ColmiHealthRanges.evaluateStatus(allCards.first(), 72.0).second)
    }

    @Test
    fun overlaySpecAddsRightAxisAndMergesTooltips() {
        val overlayData = ColmiChartOverlay.OverlayData(
            metric = ColmiChartPrefs.OverlayMetric.STEPS,
            label = "Steps (interval)",
            unit = "steps",
            color = Color.CYAN,
            format = ChartValueFormat.INTEGER,
            samples = listOf(
                ColmiChartOverlay.OverlaySample(100L, 120.0),
                ColmiChartOverlay.OverlaySample(300L, 450.0),
            ),
        )
        val merged = ColmiChartOverlay.buildOverlaySpec(baseSpec, overlayData)
        assertEquals(2, merged.series.size)
        assertEquals(AxisSide.END, merged.series[1].axis)
        assertNotNull(merged.endYAxis)
        assertEquals("steps", merged.endYAxis?.unit)
        assertFalse(merged.endYAxis!!.showGrid)

        // Overlay line remains intact even when primary chart uses DOTS_ONLY
        val dotsStyled = ColmiChartPrefs.applyLineStyle(merged, ColmiChartPrefs.LineStyle.DOTS_ONLY)
        assertFalse((dotsStyled.series[0].style as SeriesStyle.Line).showLine)
        assertTrue((dotsStyled.series[1].style as SeriesStyle.Line).showLine)

        // Same-metric overlay (HR onto HR) is skipped cleanly
        val sameMetric = ColmiChartOverlay.buildOverlaySpec(
            baseSpec,
            overlayData.copy(metric = ColmiChartPrefs.OverlayMetric.HEART_RATE),
        )
        assertEquals(1, sameMetric.series.size)
        assertNull(sameMetric.endYAxis)

        // Selection tooltip merges nearest overlay reading within 15 minutes
        val wrapped = ColmiChartOverlay.wrapSelection(null, overlayData)
        val sel = wrapped(280.0)
        assertEquals(1, sel.rows.size)
        assertTrue(sel.rows.first().text.contains("450 steps"))
    }
}
