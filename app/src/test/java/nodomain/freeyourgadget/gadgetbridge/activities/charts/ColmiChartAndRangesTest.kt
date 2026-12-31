package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.content.SharedPreferences
import android.graphics.Color
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.charts.heartrate.HeartRateChartData
import nodomain.freeyourgadget.gadgetbridge.activities.charts.mpchart.ChartDataBuilder
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.AxisSide
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.AxisSpec
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartPoint
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartSeries
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartSpec
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartValueFormat
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.LineCurve
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.SeriesStyle
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.ColmiPersonalMetrics
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureUnit
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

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

    @Test
    fun multiOverlayNormalizesAxisAndAppliesPerOverlayLineStyles() {
        val stepsOv = ColmiChartOverlay.OverlayData(
            metric = ColmiChartPrefs.OverlayMetric.STEPS,
            label = "Steps (interval)",
            unit = "steps",
            color = Color.CYAN,
            format = ChartValueFormat.INTEGER,
            samples = listOf(
                ColmiChartOverlay.OverlaySample(100L, 100.0),
                ColmiChartOverlay.OverlaySample(300L, 500.0),
            ),
        )
        val spo2Ov = ColmiChartOverlay.OverlayData(
            metric = ColmiChartPrefs.OverlayMetric.SPO2,
            label = "SpO2",
            unit = "%",
            color = Color.BLUE,
            format = ChartValueFormat.INTEGER,
            samples = listOf(
                ColmiChartOverlay.OverlaySample(100L, 96.0),
                ColmiChartOverlay.OverlaySample(300L, 99.0),
            ),
        )
        val styles = mapOf(
            ColmiChartPrefs.OverlayMetric.STEPS to ColmiChartPrefs.LineStyle.DOTS_ONLY,
            ColmiChartPrefs.OverlayMetric.SPO2 to ColmiChartPrefs.LineStyle.POLYNOMIAL,
        )
        val merged = ColmiChartOverlay.buildMultiOverlaySpec(baseSpec, listOf(stepsOv, spo2Ov), styles)
        assertEquals(3, merged.series.size)
        assertEquals("%", merged.endYAxis?.unit)
        val s1 = merged.series[1].style as SeriesStyle.Line
        val s2 = merged.series[2].style as SeriesStyle.Line
        assertFalse(s1.showLine)
        assertTrue(s1.showPoints)
        assertTrue(s2.showLine)
        assertEquals(LineCurve.SMOOTH, s2.curve)

        val sel = ColmiChartOverlay.wrapMultiSelection(null, listOf(stepsOv, spo2Ov))(290.0)
        assertEquals(2, sel.rows.size)
        assertTrue(sel.rows[0].text.contains("500 steps"))
        assertTrue(sel.rows[1].text.contains("99 %"))
    }

    @Test
    fun personalMetricsConvertsImperialAndEstimatesStepLength() {
        val fi = ColmiPersonalMetrics.cmToFeetInches(178)
        assertEquals(5, fi.feet)
        assertEquals(10, fi.inches)
        assertEquals(178, ColmiPersonalMetrics.feetInchesToCm(5, 10))
        assertEquals(75, ColmiPersonalMetrics.lbsToKg(165))
        assertEquals(165, ColmiPersonalMetrics.kgToLbs(75))

        val maleCm = ColmiPersonalMetrics.estimateDefaultStepLengthCm(180, 78, ActivityUser.GENDER_MALE, 28)
        val seniorCm = ColmiPersonalMetrics.estimateDefaultStepLengthCm(180, 78, ActivityUser.GENDER_MALE, 80)
        assertTrue(maleCm in 70..80)
        assertTrue(seniorCm < maleCm)
    }

    @Test
    fun healthAnalyzerDetectsStrongCorrelationAndCrossMetricTrends() {
        val corr = ColmiHealthAnalyzer.pearsonCorrelation(
            listOf(10.0, 20.0, 30.0, 40.0, 50.0),
            listOf(65.0, 72.0, 81.0, 90.0, 102.0),
        )
        assertNotNull(corr)
        assertTrue(corr!!.r > 0.98)
        assertTrue(corr.strength.contains("high positive correlation"))
        assertNull(ColmiHealthAnalyzer.pearsonCorrelation(listOf(1.0, 2.0), listOf(3.0, 4.0)))

        val paired = ColmiHealthAnalyzer.pairTimeSeries(
            listOf(100L to 65.0, 500L to 80.0, 900L to 95.0, 1300L to 110.0),
            listOf(120L to 20.0, 520L to 120.0, 910L to 240.0, 1280L to 380.0),
        )
        assertEquals(4, paired.first.size)

        val d0 = LocalDate.of(2026, 12, 1)
        val days = (0 until 6).map { i ->
            ColmiHealthAnalyzer.DailyAggregate(
                date = d0.plusDays(i.toLong()),
                steps = 3000 + i * 1800,
                sleepHours = 6.0 + i * 0.3,
                hrAvg = 68.0 + i * 4.0,
                restingHr = 64.0 - i * 1.5,
                spo2Avg = 98.0,
                spo2Min = 96,
                tempAvgC = 33.2,
                stressAvg = 55.0 - i * 6.0,
                hrvAvg = 38.0 + i * 5.0,
            )
        }
        val pairs = ColmiHealthAnalyzer.findCrossMetricCorrelations(days)
        val stepsHrPair = pairs.first { it.title == "Steps vs Avg Heart Rate" }
        assertTrue(stepsHrPair.stats.r > 0.9)
        assertFalse(stepsHrPair.interpretation.contains("r ="))
        assertTrue(stepsHrPair.interpretation.contains("High positive correlation"))
        assertTrue(stepsHrPair.technicalDetails.contains("r ="))
        assertTrue(pairs.any { it.title == "Stress vs HRV" && it.stats.r < -0.9 })
    }

    @Test
    fun overlayLinearConnectsHalfHourSamplesAndHidesRawRFromBanner() {
        val stepsSpec = ChartSpec(
            series = listOf(
                ChartSeries(
                    key = "steps",
                    label = "Steps",
                    points = (0 until 6).map { i -> ChartPoint(1000.0 + i * 1800.0, 100.0 + i * 150.0) },
                    style = SeriesStyle.Line(Color.CYAN, curve = LineCurve.FLAT_AT_POINTS, showPoints = false, showLine = true),
                )
            ),
            xAxis = AxisSpec(format = ChartValueFormat.TIME_OF_DAY, minimum = 0.0, maximum = 20000.0),
            yAxis = AxisSpec(format = ChartValueFormat.INTEGER, minimum = 0.0, maximum = 1000.0),
        )
        val hrOverlay = ColmiChartOverlay.OverlayData(
            metric = ColmiChartPrefs.OverlayMetric.HEART_RATE,
            label = "Heart Rate",
            unit = "bpm",
            color = Color.RED,
            format = ChartValueFormat.INTEGER,
            // 30-minute spacing (1800s) used to fracture at maxGap=1200s
            samples = (0 until 6).map { i -> ColmiChartOverlay.OverlaySample(1000L + i * 1800L, 62.0 + i * 6.0) },
        )

        val linearMerged = ColmiChartOverlay.buildMultiOverlaySpec(
            stepsSpec,
            listOf(hrOverlay),
            mapOf(ColmiChartPrefs.OverlayMetric.HEART_RATE to ColmiChartPrefs.LineStyle.LINEAR),
        )
        val ovSeries = linearMerged.series.first { it.key == "overlay_heart_rate" }
        val ovStyle = ovSeries.style as SeriesStyle.Line
        assertTrue(ovStyle.showLine)
        assertEquals(LineCurve.STRAIGHT, ovStyle.curve)
        assertNull(ovStyle.maxGap)
        assertEquals(1, ChartDataBuilder.segments(ovSeries).size)

        val corrReport = ColmiChartOverlay.computeOverlayCorrelationReport(stepsSpec, listOf(hrOverlay))!!
        assertTrue(corrReport.summary.contains("High positive correlation"))
        assertFalse(corrReport.summary.contains("r="))
        assertFalse(corrReport.summary.contains("r ="))
        assertTrue(corrReport.details.contains("r ="))
        assertTrue(corrReport.details.contains("paired samples"))
    }

    @Test
    fun syncImperialUnitsOnUpgradeMigratesLegacyMetricPrefsOnce() {
        val backing = mutableMapOf<String, Any?>(
            ColmiPersonalMetrics.PREF_ABOUT_USE_IMPERIAL to true,
            SettingsActivity.PREF_UNIT_DISTANCE to "metric",
            SettingsActivity.PREF_UNIT_TEMPERATURE to "celsius",
            SettingsActivity.PREF_UNIT_WEIGHT to "kilogram",
        )
        val prefs = object : SharedPreferences {
            override fun getAll(): MutableMap<String, *> = backing
            override fun getString(key: String?, defValue: String?) = backing[key] as? String ?: defValue
            override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
            override fun getInt(key: String?, defValue: Int) = backing[key] as? Int ?: defValue
            override fun getLong(key: String?, defValue: Long) = backing[key] as? Long ?: defValue
            override fun getFloat(key: String?, defValue: Float) = backing[key] as? Float ?: defValue
            override fun getBoolean(key: String?, defValue: Boolean) = backing[key] as? Boolean ?: defValue
            override fun contains(key: String?) = backing.containsKey(key)
            override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
                private val pending = mutableMapOf<String, Any?>()
                override fun putString(k: String?, v: String?) = apply { if (k != null) pending[k] = v }
                override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { if (k != null) pending[k] = v }
                override fun putInt(k: String?, v: Int) = apply { if (k != null) pending[k] = v }
                override fun putLong(k: String?, v: Long) = apply { if (k != null) pending[k] = v }
                override fun putFloat(k: String?, v: Float) = apply { if (k != null) pending[k] = v }
                override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) pending[k] = v }
                override fun remove(k: String?) = apply { if (k != null) pending[k] = null }
                override fun clear() = apply { backing.clear(); pending.clear() }
                override fun commit(): Boolean { apply(); return true }
                override fun apply() { pending.forEach { (k, v) -> if (v == null) backing.remove(k) else backing[k] = v } }
            }
            override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
            override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        }

        GBPrefs.syncImperialUnitsOnUpgrade(prefs)
        assertEquals("imperial", prefs.getString(SettingsActivity.PREF_UNIT_DISTANCE, null))
        assertEquals("fahrenheit", prefs.getString(SettingsActivity.PREF_UNIT_TEMPERATURE, null))
        assertEquals("pound", prefs.getString(SettingsActivity.PREF_UNIT_WEIGHT, null))

        // Subsequent manual override in Settings -> Units must be preserved on future restarts
        prefs.edit().putString(SettingsActivity.PREF_UNIT_TEMPERATURE, "celsius").apply()
        GBPrefs.syncImperialUnitsOnUpgrade(prefs)
        assertEquals("celsius", prefs.getString(SettingsActivity.PREF_UNIT_TEMPERATURE, null))
    }

    @Test
    fun currentTimeMarkerAppearsOnlyWithinTodaysTimeOfDayRange() {
        val dayStart = 1700000000.0
        val dayEnd = dayStart + 86400.0
        val insideNow = dayStart + 36000.0

        assertEquals(
            insideNow,
            nodomain.freeyourgadget.gadgetbridge.activities.charts.mpchart.GbChartView.computeCurrentTimeMarkerX(
                ChartValueFormat.TIME_OF_DAY,
                dayStart,
                dayEnd,
                insideNow,
            ),
        )
        // Past day or future day: omitted
        assertNull(
            nodomain.freeyourgadget.gadgetbridge.activities.charts.mpchart.GbChartView.computeCurrentTimeMarkerX(
                ChartValueFormat.TIME_OF_DAY,
                dayStart,
                dayEnd,
                dayEnd + 60.0,
            ),
        )
        // Non-time-of-day (e.g. weekly/date charts): omitted
        assertNull(
            nodomain.freeyourgadget.gadgetbridge.activities.charts.mpchart.GbChartView.computeCurrentTimeMarkerX(
                ChartValueFormat.EPOCH_DAY,
                dayStart,
                dayEnd,
                insideNow,
            ),
        )
    }

    @Test
    fun rateTransformComputesAccurateHourlyAndDailySlopesAndZeroBaseline() {
        // Linear ramp of +12 bpm/hr across 4 hourly samples
        val hourly = listOf(
            0L to 60.0,
            3600L to 72.0,
            7200L to 84.0,
            10800L to 96.0,
        )
        val rates = ColmiRateTransform.computeHourlyRates(hourly)
        assertEquals(4, rates.size)
        for ((_, rate) in rates) {
            assertEquals(12.0, rate, 1e-6)
        }

        // Spec transformation adds zero baseline, signed rate axis, and preserves stages untouched
        val rampSpec = ChartSpec(
            series = listOf(
                ChartSeries(
                    key = "hr",
                    label = "HR",
                    points = listOf(
                        ChartPoint(0.0, 60.0),
                        ChartPoint(1800.0, 80.0),
                        ChartPoint(3600.0, 70.0),
                    ),
                    style = SeriesStyle.Line(Color.RED),
                )
            ),
            xAxis = AxisSpec(format = ChartValueFormat.TIME_OF_DAY, minimum = 0.0, maximum = 3600.0),
            yAxis = AxisSpec(format = ChartValueFormat.INTEGER, unit = "bpm"),
        )
        val rateSpec = ColmiRateTransform.transformSpecToRate(rampSpec)
        assertEquals("bpm/hr", rateSpec.yAxis.unit)
        assertTrue(rateSpec.series.first().label.contains("Δ/hr"))
        assertTrue(rateSpec.limitLines.any { it.value == 0.0 && it.axis == AxisSide.START })
        assertTrue(rateSpec.yAxis.minimum!! < 0.0)
        assertTrue(rateSpec.yAxis.maximum!! > 0.0)

        // Daily rates across consecutive days
        val d0 = LocalDate.of(2026, 6, 1)
        val dailyRates = ColmiRateTransform.computeDailyRates(
            listOf(d0 to 60.0, d0.plusDays(1) to 64.0, d0.plusDays(2) to 62.0)
        )
        assertEquals(2, dailyRates.size)
        assertEquals(4.0, dailyRates[0].second, 1e-6)
        assertEquals(-2.0, dailyRates[1].second, 1e-6)
    }

    @Test
    fun sameMetricValueVsRateOverlayIsAllowedWhileDuplicateValueIsFiltered() {
        val primaryHrSpec = ChartSpec(
            series = listOf(
                ChartSeries(
                    key = "hr",
                    label = "HR",
                    points = listOf(
                        ChartPoint(0.0, 62.0),
                        ChartPoint(1800.0, 76.0),
                        ChartPoint(3600.0, 90.0),
                        ChartPoint(5400.0, 72.0),
                    ),
                    style = SeriesStyle.Line(Color.RED),
                )
            ),
            xAxis = AxisSpec(format = ChartValueFormat.TIME_OF_DAY, minimum = 0.0, maximum = 7200.0),
            yAxis = AxisSpec(format = ChartValueFormat.INTEGER, unit = "bpm"),
        )

        val hrRawOverlay = ColmiChartOverlay.OverlayData(
            metric = ColmiChartPrefs.OverlayMetric.HEART_RATE,
            label = "Heart Rate",
            unit = "bpm",
            color = Color.RED,
            format = ChartValueFormat.INTEGER,
            samples = listOf(
                ColmiChartOverlay.OverlaySample(0L, 62.0),
                ColmiChartOverlay.OverlaySample(1800L, 76.0),
                ColmiChartOverlay.OverlaySample(3600L, 90.0),
                ColmiChartOverlay.OverlaySample(5400L, 72.0),
            ),
            isRate = false,
        )
        // Value HR overlaid on Value HR is filtered out as duplicate
        val duplicateMerged = ColmiChartOverlay.buildMultiOverlaySpec(primaryHrSpec, listOf(hrRawOverlay), primaryIsRate = false)
        assertNull(duplicateMerged.endYAxis)

        // Rate HR overlaid on Value HR succeeds so user can compare HR vs ΔHR/hr directly
        val hrRateOverlay = ColmiRateTransform.transformOverlayToRate(hrRawOverlay)
        val valVsRateMerged = ColmiChartOverlay.buildMultiOverlaySpec(primaryHrSpec, listOf(hrRateOverlay), primaryIsRate = false)
        assertNotNull(valVsRateMerged.endYAxis)
        assertEquals("bpm/hr", valVsRateMerged.endYAxis!!.unit)
        assertTrue(valVsRateMerged.series.any { it.key == "overlay_heart_rate_rate" })
    }

    @Test
    fun healthAnalyzerFindsAllPairsValueAndRateCorrelationsDailyAndIntraday() {
        val d0 = LocalDate.of(2026, 6, 1)
        // Construct 7 days where steps/HR/temp/stress/HRV have clear value and rate-of-change couplings
        val stepsSeq = listOf(4000, 5200, 6800, 9000, 7200, 5000, 8800)
        val hrSeq = listOf(62.0, 66.0, 71.0, 78.0, 72.0, 65.0, 77.0)
        val tempSeq = listOf(36.1, 36.2, 36.4, 36.7, 36.5, 36.2, 36.6)
        val hrvSeq = listOf(68.0, 64.0, 58.0, 49.0, 56.0, 65.0, 51.0)
        val days = stepsSeq.indices.map { i ->
            ColmiHealthAnalyzer.DailyAggregate(
                date = d0.plusDays(i.toLong()),
                steps = stepsSeq[i],
                sleepHours = 7.5 - (hrSeq[i] - 62.0) * 0.08,
                hrAvg = hrSeq[i],
                restingHr = hrSeq[i] - 8.0,
                spo2Avg = 98.0,
                spo2Min = 96,
                tempAvgC = tempSeq[i],
                stressAvg = 25.0 + (hrSeq[i] - 62.0) * 2.1,
                hrvAvg = hrvSeq[i],
            )
        }

        val dailyCorr = ColmiHealthAnalyzer.findCrossMetricCorrelations(days)
        assertTrue(dailyCorr.any { it.pairKind == ColmiHealthAnalyzer.CorrelationPairKind.VALUE_VS_VALUE })
        assertTrue(dailyCorr.any { it.pairKind == ColmiHealthAnalyzer.CorrelationPairKind.RATE_VS_RATE })
        assertTrue(dailyCorr.any { it.pairKind == ColmiHealthAnalyzer.CorrelationPairKind.VALUE_VS_RATE })

        // Intraday all-pairs (Day view)
        val intraday = mapOf(
            "Heart Rate" to listOf(0L to 60.0, 1800L to 72.0, 3600L to 90.0, 5400L to 84.0, 7200L to 66.0, 9000L to 78.0),
            "Stress" to listOf(0L to 22.0, 1800L to 38.0, 3600L to 62.0, 5400L to 54.0, 7200L to 30.0, 9000L to 46.0),
        )
        val intradayCorr = ColmiHealthAnalyzer.findAllPairsIntradayCorrelations(intraday)
        assertTrue(intradayCorr.any { it.scopeLabel == "Intraday" && it.pairKind == ColmiHealthAnalyzer.CorrelationPairKind.VALUE_VS_VALUE })
        assertTrue(intradayCorr.any { it.scopeLabel == "Intraday" && it.pairKind == ColmiHealthAnalyzer.CorrelationPairKind.RATE_VS_RATE })
    }
}
