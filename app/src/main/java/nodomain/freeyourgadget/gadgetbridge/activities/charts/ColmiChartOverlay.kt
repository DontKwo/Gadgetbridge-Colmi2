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

    private const val COLOR_STEPS = 0xFF26A69A.toInt()       // Teal
    private const val COLOR_HR = 0xFFF43F5E.toInt()          // Rose
    private const val COLOR_SPO2 = 0xFF38BDF8.toInt()        // Sky Blue
    private const val COLOR_TEMP = 0xFFF59E0B.toInt()        // Amber
    private const val COLOR_STRESS = 0xFFA855F7.toInt()      // Violet
    private const val COLOR_HRV = 0xFF10B981.toInt()         // Emerald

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
        if (overlay.metric == ColmiChartPrefs.OverlayMetric.NONE ||
            overlay.samples.isEmpty() ||
            baseSpec.isEmpty ||
            baseSpec.endYAxis != null ||
            baseSpec.xAxis.format != ChartValueFormat.TIME_OF_DAY
        ) {
            return baseSpec
        }
        if (detectPrimaryMetric(baseSpec) == overlay.metric) {
            return baseSpec
        }

        val minX = baseSpec.xAxis.minimum ?: Double.NEGATIVE_INFINITY
        val maxX = baseSpec.xAxis.maximum ?: Double.POSITIVE_INFINITY
        val clipped = overlay.samples
            .filter { it.tsSec.toDouble() in minX..maxX }
            .sortedBy { it.tsSec }
        if (clipped.isEmpty()) {
            return baseSpec
        }

        val points = clipped.map { ChartPoint(it.tsSec.toDouble(), it.value) }
        val maxGap = when (overlay.metric) {
            ColmiChartPrefs.OverlayMetric.STEPS -> 960.0
            ColmiChartPrefs.OverlayMetric.HEART_RATE -> 1200.0
            ColmiChartPrefs.OverlayMetric.SPO2 -> 1800.0
            ColmiChartPrefs.OverlayMetric.STRESS -> 3600.0
            ColmiChartPrefs.OverlayMetric.TEMPERATURE -> 3600.0
            ColmiChartPrefs.OverlayMetric.HRV -> 7200.0
            ColmiChartPrefs.OverlayMetric.NONE -> null
        }
        val style = if (overlay.metric == ColmiChartPrefs.OverlayMetric.STEPS) {
            SeriesStyle.Line(
                color = overlay.color,
                curve = LineCurve.STRAIGHT,
                filled = true,
                fillBase = 0.0,
                showPoints = true,
                showLine = true,
                maxGap = maxGap,
            )
        } else {
            SeriesStyle.Line(
                color = overlay.color,
                curve = LineCurve.STRAIGHT,
                filled = false,
                showPoints = true,
                showLine = true,
                maxGap = maxGap,
            )
        }

        val dataMin = points.minOf { it.y }
        val dataMax = points.maxOf { it.y }
        val (axisMin, axisMax) = computeRightAxisBounds(overlay.metric, overlay.format, dataMin, dataMax)

        val overlaySeries = ChartSeries(
            key = "$OVERLAY_KEY_PREFIX${overlay.metric.prefValue}",
            label = overlay.label,
            points = points,
            style = style,
            axis = AxisSide.END,
        )
        val endAxis = AxisSpec(
            format = overlay.format,
            minimum = axisMin,
            maximum = axisMax,
            unit = overlay.unit.takeIf { it.isNotBlank() },
            showLabels = true,
            showGrid = false,
        )
        return baseSpec.copy(
            series = baseSpec.series + overlaySeries,
            endYAxis = endAxis,
        )
    }

    private fun computeRightAxisBounds(
        metric: ColmiChartPrefs.OverlayMetric,
        format: ChartValueFormat,
        dataMin: Double,
        dataMax: Double,
    ): Pair<Double, Double> {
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
    fun formatValue(
        metric: ColmiChartPrefs.OverlayMetric,
        value: Double,
        unit: String,
    ): String {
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
        return { x ->
            val base = baseSelector?.invoke(x)
            val tsSec = Math.round(x)
            val match = findNearestSample(overlay.samples, tsSec)
            if (match == null) {
                base ?: ChartSelection("", emptyList(), "")
            } else {
                val formatted = "${overlay.metric.shortLabel}: ${formatValue(overlay.metric, match.value, overlay.unit)}"
                val row = ChartSelection.Row(overlay.color, formatted)
                if (base == null) {
                    ChartSelection("", listOf(row), formatted)
                } else {
                    ChartSelection(
                        title = base.title,
                        rows = base.rows + row,
                        description = if (base.description.isBlank()) formatted else "${base.description} $formatted.",
                    )
                }
            }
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
