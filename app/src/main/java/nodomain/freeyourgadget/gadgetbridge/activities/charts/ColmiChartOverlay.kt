package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.content.Context
import android.os.Handler
import android.os.Looper
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.charts.mpchart.ChartSelection
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.AxisSide
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.AxisSpec
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartPoint
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartSeries
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartSpec
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartValueFormat
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.LineCurve
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.SeriesStyle
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHeartRateSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHrvValueSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiSpo2SampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiStressSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiTemperatureSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiHealthAlertEvaluator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureUnit
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Dual-axis chart correlation helper that overlays a secondary ring metric onto any
 * single-day [ChartValueFormat.TIME_OF_DAY] [ChartSpec] using [AxisSide.END].
 */
object ColmiChartOverlay {

    private const val OVERLAY_KEY_PREFIX = "overlay_"
    private const val MAX_MATCH_DELTA_SEC = 900L
    const val ACTION_OVERLAY_CORRELATION = "nodomain.freeyourgadget.gadgetbridge.COLMI_OVERLAY_CORRELATION"
    const val EXTRA_CORRELATION_SUMMARY = "extra_correlation_summary"
    const val EXTRA_CORRELATION_DETAILS = "extra_correlation_details"

    data class OverlayCorrelationReport(
        val summary: String,
        val details: String,
    )

    private const val COLOR_STEPS = 0xFF26A69A.toInt()       // Teal
    private const val COLOR_HR = 0xFFF43F5E.toInt()          // Rose
    private const val COLOR_SPO2 = 0xFF38BDF8.toInt()        // Sky Blue
    private const val COLOR_TEMP = 0xFFF59E0B.toInt()        // Amber
    private const val COLOR_STRESS = 0xFFA855F7.toInt()      // Violet
    private const val COLOR_HRV = 0xFF10B981.toInt()         // Emerald

    @JvmStatic
    fun colorForMetric(metric: ColmiChartPrefs.OverlayMetric): Int {
        return when (metric) {
            ColmiChartPrefs.OverlayMetric.STEPS -> COLOR_STEPS
            ColmiChartPrefs.OverlayMetric.HEART_RATE -> COLOR_HR
            ColmiChartPrefs.OverlayMetric.SPO2 -> COLOR_SPO2
            ColmiChartPrefs.OverlayMetric.TEMPERATURE -> COLOR_TEMP
            ColmiChartPrefs.OverlayMetric.STRESS -> COLOR_STRESS
            ColmiChartPrefs.OverlayMetric.HRV -> COLOR_HRV
            ColmiChartPrefs.OverlayMetric.NONE -> COLOR_STEPS
        }
    }

    private val loaderExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ColmiChartOverlayLoader").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    data class OverlaySample(
        val tsSec: Long,
        val value: Double,
    )

    data class OverlayData(
        val metric: ColmiChartPrefs.OverlayMetric,
        val label: String,
        val unit: String,
        val color: Int,
        val format: ChartValueFormat,
        val samples: List<OverlaySample>,
        val isRate: Boolean = false,
    )

    @JvmStatic
    fun detectPrimaryMetric(spec: ChartSpec): ColmiChartPrefs.OverlayMetric? {
        val keys = spec.series.map { it.key.lowercase(Locale.ROOT) }
        return when {
            keys.any { it == "hr" } -> ColmiChartPrefs.OverlayMetric.HEART_RATE
            keys.any { it == "steps" } -> ColmiChartPrefs.OverlayMetric.STEPS
            keys.any { it == "auto" || it == "manual" || it == "spo2" } -> ColmiChartPrefs.OverlayMetric.SPO2
            keys.any { it == "temperature" } -> ColmiChartPrefs.OverlayMetric.TEMPERATURE
            keys.any { it.startsWith("stress_") || it.startsWith("level_") } -> ColmiChartPrefs.OverlayMetric.STRESS
            keys.any { it == "hrv" } -> ColmiChartPrefs.OverlayMetric.HRV
            else -> null
        }
    }

    @JvmStatic
    fun buildOverlaySpec(baseSpec: ChartSpec, overlay: OverlayData): ChartSpec {
        return buildMultiOverlaySpec(baseSpec, listOf(overlay), emptyMap())
    }

    @JvmStatic
    @JvmOverloads
    fun buildMultiOverlaySpec(
        baseSpec: ChartSpec,
        overlays: List<OverlayData>,
        lineStyles: Map<ColmiChartPrefs.OverlayMetric, ColmiChartPrefs.LineStyle> = emptyMap(),
        primaryIsRate: Boolean = false,
    ): ChartSpec {
        if (overlays.isEmpty() ||
            baseSpec.isEmpty ||
            baseSpec.endYAxis != null ||
            baseSpec.xAxis.format != ChartValueFormat.TIME_OF_DAY
        ) {
            return baseSpec
        }
        val primary = detectPrimaryMetric(baseSpec)
        val minX = baseSpec.xAxis.minimum ?: Double.NEGATIVE_INFINITY
        val maxX = baseSpec.xAxis.maximum ?: Double.POSITIVE_INFINITY

        // Allow overlaying the same metric when comparing actual values vs rate (or rate vs actual values)
        val valid = overlays.filter { ov ->
            ov.metric != ColmiChartPrefs.OverlayMetric.NONE &&
                (ov.metric != primary || ov.isRate != primaryIsRate) &&
                ov.samples.any { it.tsSec.toDouble() in minX..maxX }
        }.take(ColmiChartPrefs.MAX_ACTIVE_OVERLAYS)
        if (valid.isEmpty()) return baseSpec

        val normalizeToPercent = valid.size > 1
        val addedSeries = mutableListOf<ChartSeries>()
        var singleRange: Pair<Double, Double>? = null

        for (ov in valid) {
            val clipped = ov.samples
                .filter { it.tsSec.toDouble() in minX..maxX }
                .sortedBy { it.tsSec }
                .distinctBy { it.tsSec }
            val rawMin = clipped.minOf { it.value }
            val rawMax = clipped.maxOf { it.value }
            val span = (rawMax - rawMin).coerceAtLeast(1e-6)

            val points = clipped.map { sample ->
                val y = if (normalizeToPercent) {
                    if (rawMax == rawMin) 50.0 else ((sample.value - rawMin) * 100.0 / span)
                } else {
                    sample.value
                }
                ChartPoint(sample.tsSec.toDouble(), y)
            }

            if (!normalizeToPercent) {
                singleRange = computeRightAxisBounds(ov.metric, ov.format, rawMin, rawMax, ov.isRate)
            }

            val ovStylePref = lineStyles[ov.metric] ?: ColmiChartPrefs.LineStyle.DEFAULT
            // Linear and Polynomial explicitly request connected samples; Auto widens ring intervals so 30-60m logs connect cleanly.
            val maxGap = when (ovStylePref) {
                ColmiChartPrefs.LineStyle.LINEAR,
                ColmiChartPrefs.LineStyle.POLYNOMIAL,
                ColmiChartPrefs.LineStyle.DOTS_ONLY -> null
                ColmiChartPrefs.LineStyle.DEFAULT -> when (ov.metric) {
                    ColmiChartPrefs.OverlayMetric.STEPS -> 3600.0
                    ColmiChartPrefs.OverlayMetric.HEART_RATE -> 3900.0
                    ColmiChartPrefs.OverlayMetric.SPO2 -> 5400.0
                    ColmiChartPrefs.OverlayMetric.STRESS -> 7200.0
                    ColmiChartPrefs.OverlayMetric.TEMPERATURE -> 5400.0
                    ColmiChartPrefs.OverlayMetric.HRV -> 14400.0
                    ColmiChartPrefs.OverlayMetric.NONE -> null
                }
            }
            val fillAllowed = ov.metric == ColmiChartPrefs.OverlayMetric.STEPS && !normalizeToPercent && !ov.isRate
            val seriesStyle = when (ovStylePref) {
                ColmiChartPrefs.LineStyle.DOTS_ONLY -> SeriesStyle.Line(
                    color = ov.color,
                    curve = LineCurve.STRAIGHT,
                    filled = false,
                    showPoints = true,
                    showLine = false,
                    maxGap = maxGap,
                )
                ColmiChartPrefs.LineStyle.POLYNOMIAL -> SeriesStyle.Line(
                    color = ov.color,
                    curve = LineCurve.SMOOTH,
                    filled = fillAllowed,
                    fillBase = if (fillAllowed) 0.0 else null,
                    showPoints = true,
                    showLine = true,
                    maxGap = maxGap,
                )
                ColmiChartPrefs.LineStyle.LINEAR, ColmiChartPrefs.LineStyle.DEFAULT -> SeriesStyle.Line(
                    color = ov.color,
                    curve = LineCurve.STRAIGHT,
                    filled = fillAllowed,
                    fillBase = if (fillAllowed) 0.0 else null,
                    showPoints = true,
                    showLine = true,
                    maxGap = maxGap,
                )
            }

            val keySuffix = if (ov.isRate) "${ov.metric.prefValue}_rate" else ov.metric.prefValue
            addedSeries.add(
                ChartSeries(
                    key = "$OVERLAY_KEY_PREFIX$keySuffix",
                    label = ov.label,
                    points = points,
                    style = seriesStyle,
                    axis = AxisSide.END,
                )
            )
        }

        val endAxis = if (normalizeToPercent) {
            AxisSpec(
                format = ChartValueFormat.INTEGER,
                minimum = 0.0,
                maximum = 100.0,
                unit = "%",
                showLabels = true,
                showGrid = false,
            )
        } else {
            val ov = valid.first()
            val (axisMin, axisMax) = singleRange!!
            AxisSpec(
                format = ov.format,
                minimum = axisMin,
                maximum = axisMax,
                unit = ov.unit.takeIf { it.isNotBlank() },
                showLabels = true,
                showGrid = false,
            )
        }

        val extraLimits = if (!normalizeToPercent && valid.first().isRate) {
            listOf(
                nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.LimitLineSpec(
                    value = 0.0,
                    color = 0x889CA3AF.toInt(),
                    dashed = true,
                    axis = AxisSide.END,
                )
            )
        } else {
            emptyList()
        }

        return baseSpec.copy(
            series = baseSpec.series + addedSeries,
            endYAxis = endAxis,
            limitLines = baseSpec.limitLines + extraLimits,
        )
    }

    private fun computeRightAxisBounds(
        metric: ColmiChartPrefs.OverlayMetric,
        format: ChartValueFormat,
        dataMin: Double,
        dataMax: Double,
        isRate: Boolean = false,
    ): Pair<Double, Double> {
        if (isRate) {
            val loData = minOf(0.0, dataMin)
            val hiData = maxOf(0.0, dataMax)
            val span = (hiData - loData).coerceAtLeast(1.0)
            val pad = span * 0.15
            return (loData - pad) to (hiData + pad)
        }
        if (metric == ColmiChartPrefs.OverlayMetric.STEPS) {
            val hi = ceil(maxOf(20.0, dataMax * 1.15))
            return 0.0 to hi
        }
        val span = (dataMax - dataMin).coerceAtLeast(0.0)
        val isDec = format == ChartValueFormat.DECIMAL || format == ChartValueFormat.ONE_DECIMAL
        val pad = if (span > 0.0) maxOf(if (isDec) 0.4 else 2.0, span * 0.15) else if (isDec) 0.8 else 4.0
        var lo = dataMin - pad
        var hi = dataMax + pad
        if (dataMin >= 0.0 && lo < 0.0) lo = 0.0
        if (metric == ColmiChartPrefs.OverlayMetric.SPO2 && hi > 100.5) hi = 100.5
        if (format == ChartValueFormat.INTEGER) {
            lo = floor(lo)
            hi = ceil(hi)
            if (hi <= lo) hi = lo + 1.0
        }
        return lo to hi
    }

    @JvmStatic
    fun findNearestSample(
        samples: List<OverlaySample>,
        targetTsSec: Long,
        maxDeltaSec: Long = MAX_MATCH_DELTA_SEC,
    ): OverlaySample? {
        var best: OverlaySample? = null
        var bestDist = Long.MAX_VALUE
        for (sample in samples) {
            val d = abs(sample.tsSec - targetTsSec)
            if (d <= maxDeltaSec && d < bestDist) {
                bestDist = d
                best = sample
                if (d == 0L) break
            }
        }
        return best
    }

    @JvmStatic
    @JvmOverloads
    fun formatValue(
        metric: ColmiChartPrefs.OverlayMetric,
        value: Double,
        unit: String,
        isRate: Boolean = false,
    ): String {
        if (isRate) {
            return ColmiRateTransform.formatSignedRate(value, unit)
        }
        val num = if (metric == ColmiChartPrefs.OverlayMetric.TEMPERATURE) {
            String.format(Locale.US, "%.1f", value)
        } else {
            value.roundToInt().toString()
        }
        return if (unit.isNotBlank()) "$num $unit" else num
    }

    @JvmStatic
    fun wrapSelection(
        baseSelector: ((Double) -> ChartSelection)?,
        overlay: OverlayData,
    ): (Double) -> ChartSelection {
        return wrapMultiSelection(baseSelector, listOf(overlay))
    }

    @JvmStatic
    fun wrapMultiSelection(
        baseSelector: ((Double) -> ChartSelection)?,
        overlays: List<OverlayData>,
    ): (Double) -> ChartSelection {
        return { x ->
            val base = baseSelector?.invoke(x)
            val tsSec = Math.round(x)
            val extraRows = mutableListOf<ChartSelection.Row>()
            val extraDesc = mutableListOf<String>()
            for (ov in overlays) {
                val match = findNearestSample(ov.samples, tsSec) ?: continue
                val shortTag = if (ov.isRate) "${ov.metric.shortLabel} Δ/hr" else ov.metric.shortLabel
                val formatted = "$shortTag: ${formatValue(ov.metric, match.value, ov.unit, ov.isRate)}"
                extraRows.add(ChartSelection.Row(ov.color, formatted))
                extraDesc.add(formatted)
            }
            if (extraRows.isEmpty()) {
                base ?: ChartSelection("", emptyList(), "")
            } else if (base == null) {
                ChartSelection("", extraRows, extraDesc.joinToString("; "))
            } else {
                val combinedDesc = (listOfNotNull(base.description.takeIf { it.isNotBlank() }) + extraDesc).joinToString(" ")
                ChartSelection(base.title, base.rows + extraRows, combinedDesc)
            }
        }
    }

    @JvmStatic
    fun computeOverlayCorrelationSummary(
        baseSpec: ChartSpec,
        overlays: List<OverlayData>,
    ): String? {
        return computeOverlayCorrelationReport(baseSpec, overlays)?.summary
    }

    @JvmStatic
    fun computeOverlayCorrelationReport(
        baseSpec: ChartSpec,
        overlays: List<OverlayData>,
    ): OverlayCorrelationReport? {
        if (baseSpec.isEmpty || overlays.isEmpty()) return null
        val primarySeries = baseSpec.series
            .filter { it.axis == AxisSide.START && !it.key.startsWith(OVERLAY_KEY_PREFIX) }
            .firstOrNull { it.points.isNotEmpty() } ?: return null
        val primaryLabel = primarySeries.label.ifBlank { detectPrimaryMetric(baseSpec)?.shortLabel ?: "Primary" }
        val primaryPairs = primarySeries.points
            .filter { !(primarySeries.key == "hr" && it.y <= 0.0) }
            .map { Math.round(it.x) to it.y }

        val simpleSnippets = mutableListOf<String>()
        val detailLines = mutableListOf<String>()
        for (ov in overlays) {
            val ovShort = if (ov.isRate) "${ov.metric.shortLabel} Δ/hr" else ov.metric.shortLabel
            val ovPairs = ov.samples.map { it.tsSec to it.value }
            val (xs, ys) = ColmiHealthAnalyzer.pairTimeSeries(primaryPairs, ovPairs, MAX_MATCH_DELTA_SEC)
            val stats = ColmiHealthAnalyzer.pearsonCorrelation(xs, ys)
            if (stats != null) {
                val strengthText = stats.strength.replaceFirstChar { it.uppercase() }
                simpleSnippets.add("$primaryLabel vs $ovShort: $strengthText")
                val directionNote = when {
                    kotlin.math.abs(stats.r) < 0.20 -> "No clear trend together in this window"
                    stats.r > 0.0 -> "Both series tended to rise together"
                    else -> "As one rose, the other tended to drop"
                }
                val rateExtra = if (!ov.isRate && !primaryLabel.contains("Δ/")) {
                    val pRates = ColmiRateTransform.computeHourlyRates(primaryPairs)
                    val oRates = ColmiRateTransform.computeHourlyRates(ovPairs)
                    val (rx, ry) = ColmiHealthAnalyzer.pairTimeSeries(pRates, oRates, MAX_MATCH_DELTA_SEC)
                    val rStats = ColmiHealthAnalyzer.pearsonCorrelation(rx, ry)
                    if (rStats != null) {
                        String.format(Locale.US, "\nRate-vs-Rate (Δ/hr): %s (r = %+.2f, n=%d)", rStats.strength, rStats.r, rStats.n)
                    } else ""
                } else ""
                detailLines.add(
                    String.format(
                        Locale.US,
                        "%s vs %s\n%s (r = %+.2f, %d paired samples)\n%s%s",
                        primaryLabel,
                        ov.label,
                        strengthText,
                        stats.r,
                        stats.n,
                        directionNote,
                        rateExtra,
                    )
                )
            } else {
                simpleSnippets.add("$primaryLabel vs $ovShort: Not enough overlap")
                detailLines.add("$primaryLabel vs ${ov.label}\n${xs.size} overlapping samples (need at least 4 paired timestamps to compute correlation).")
            }
        }
        if (simpleSnippets.isEmpty()) return null
        detailLines.add("Scale: High >= 0.70, Moderate 0.40-0.69, Low 0.20-0.39, Minimal < 0.20. Same-day pairing is observational only.")
        return OverlayCorrelationReport(
            summary = simpleSnippets.joinToString("  |  "),
            details = detailLines.joinToString("\n\n"),
        )
    }

    @JvmStatic
    fun loadMultipleAsync(
        context: Context,
        device: GBDevice,
        metrics: List<ColmiChartPrefs.OverlayMetric>,
        startSec: Long,
        endSec: Long,
        callback: (List<OverlayData>) -> Unit,
    ) {
        val requested = metrics.filter { it != ColmiChartPrefs.OverlayMetric.NONE }
            .distinct()
            .take(ColmiChartPrefs.MAX_ACTIVE_OVERLAYS)
        if (requested.isEmpty()) {
            callback(emptyList())
            return
        }
        val appContext = context.applicationContext
        loaderExecutor.execute {
            val loaded = requested.mapNotNull { m -> loadSync(appContext, device, m, startSec, endSec) }
                .filter { it.samples.isNotEmpty() }
            mainHandler.post { callback(loaded) }
        }
    }

    @JvmStatic
    fun loadAsync(
        context: Context,
        device: GBDevice,
        metric: ColmiChartPrefs.OverlayMetric,
        startSec: Long,
        endSec: Long,
        callback: (OverlayData?) -> Unit,
    ) {
        if (metric == ColmiChartPrefs.OverlayMetric.NONE) {
            callback(null)
            return
        }
        val appContext = context.applicationContext
        loaderExecutor.execute {
            val loaded = loadSync(appContext, device, metric, startSec, endSec)
            mainHandler.post { callback(loaded) }
        }
    }

    private fun loadSync(
        context: Context,
        device: GBDevice,
        metric: ColmiChartPrefs.OverlayMetric,
        startSec: Long,
        endSec: Long,
    ): OverlayData? {
        return try {
            GBApplication.acquireDbReadOnly().use { db ->
                val session = db.daoSession
                val coordinator = device.deviceCoordinator
                val startMs = startSec * 1000L
                val endMs = endSec * 1000L

                when (metric) {
                    ColmiChartPrefs.OverlayMetric.NONE -> null

                    ColmiChartPrefs.OverlayMetric.STEPS -> {
                        val samples = coordinator.getSampleProvider(device, session)
                            ?.getAllActivitySamples(startSec.toInt(), endSec.toInt())
                            .orEmpty()
                            .filter { it.steps > 0 }
                            .map { OverlaySample(it.timestamp.toLong(), it.steps.toDouble()) }
                        OverlayData(metric, "Steps (interval)", "steps", COLOR_STEPS, ChartValueFormat.INTEGER, samples)
                    }

                    ColmiChartPrefs.OverlayMetric.HEART_RATE -> {
                        val activityHr = coordinator.getSampleProvider(device, session)
                            ?.getAllActivitySamples(startSec.toInt(), endSec.toInt())
                            .orEmpty()
                            .filter { ColmiHealthAlertEvaluator.isValidHeartRate(it.heartRate) }
                            .map { OverlaySample(it.timestamp.toLong(), it.heartRate.toDouble()) }
                        val samples = activityHr.ifEmpty {
                            ColmiHeartRateSampleProvider(device, session)
                                .getAllSamples(startMs, endMs)
                                .filter { ColmiHealthAlertEvaluator.isValidHeartRate(it.heartRate) }
                                .map { OverlaySample(it.timestamp / 1000L, it.heartRate.toDouble()) }
                        }
                        OverlayData(metric, "Heart Rate", "bpm", COLOR_HR, ChartValueFormat.INTEGER, samples)
                    }

                    ColmiChartPrefs.OverlayMetric.SPO2 -> {
                        val provider = coordinator.getSpo2SampleProvider(device, session)
                            ?: ColmiSpo2SampleProvider(device, session)
                        val samples = provider.getAllSamples(startMs, endMs)
                            .filter { ColmiHealthAlertEvaluator.isValidSpo2(it.spo2) }
                            .map { OverlaySample(it.timestamp / 1000L, it.spo2.toDouble()) }
                        OverlayData(metric, "SpO2", "%", COLOR_SPO2, ChartValueFormat.INTEGER, samples)
                    }

                    ColmiChartPrefs.OverlayMetric.TEMPERATURE -> {
                        val isF = GBApplication.getPrefs().getTemperatureUnit() == TemperatureUnit.FAHRENHEIT
                        val provider = coordinator.getTemperatureSampleProvider(device, session)
                            ?: ColmiTemperatureSampleProvider(device, session)
                        val samples = provider.getAllSamples(startMs, endMs)
                            .filter { ColmiHealthAlertEvaluator.isValidTemperatureC(it.temperature) }
                            .map {
                                val c = it.temperature.toDouble()
                                val disp = if (isF) c * 9.0 / 5.0 + 32.0 else c
                                OverlaySample(it.timestamp / 1000L, disp)
                            }
                        OverlayData(
                            metric,
                            "Skin Temp",
                            if (isF) "°F" else "°C",
                            COLOR_TEMP,
                            ChartValueFormat.ONE_DECIMAL,
                            samples,
                        )
                    }

                    ColmiChartPrefs.OverlayMetric.STRESS -> {
                        val provider = coordinator.getStressSampleProvider(device, session)
                            ?: ColmiStressSampleProvider(device, session)
                        val samples = provider.getAllSamples(startMs, endMs)
                            .filter { it.stress in 1..99 }
                            .map { OverlaySample(it.timestamp / 1000L, it.stress.toDouble()) }
                        OverlayData(metric, "Stress", "", COLOR_STRESS, ChartValueFormat.INTEGER, samples)
                    }

                    ColmiChartPrefs.OverlayMetric.HRV -> {
                        val provider = coordinator.getHrvValueSampleProvider(device, session)
                            ?: ColmiHrvValueSampleProvider(device, session)
                        val samples = provider.getAllSamples(startMs, endMs)
                            .filter { it.value > 0 }
                            .map { OverlaySample(it.timestamp / 1000L, it.value.toDouble()) }
                        OverlayData(metric, "HRV", "ms", COLOR_HRV, ChartValueFormat.INTEGER, samples)
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}
