package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.graphics.Color
import nodomain.freeyourgadget.gadgetbridge.activities.charts.mpchart.ChartSelection
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.AxisSide
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartPoint
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartSeries
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartSpec
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartValueFormat
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.LimitLineSpec
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.LineCurve
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.SeriesStyle
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/**
 * Time-normalized rate-of-change transforms (Delta/hr for intraday series and Delta/day for
 * multi-day series) plus [ChartSpec] rate-mode conversion with signed zero-baseline rendering.
 */
object ColmiRateTransform {

    const val DEFAULT_MAX_INTRADAY_GAP_SEC = 21_600L // 6 hours
    const val MIN_INTRADAY_DT_SEC = 30L
    const val DEFAULT_MAX_DAILY_GAP_DAYS = 3L
    private const val ZERO_LINE_COLOR = 0x889CA3AF.toInt()

    /**
     * Computes smoothed, time-normalized rate of change (units per hour) over unevenly spaced
     * `(timestampSec, value)` observations. Uses centered 3-point slope where both neighbors are
     * within [maxGapSec], and backward/forward slope at boundaries or gap edges.
     */
    @JvmStatic
    @JvmOverloads
    fun computeHourlyRates(
        samples: List<Pair<Long, Double>>,
        maxGapSec: Long = DEFAULT_MAX_INTRADAY_GAP_SEC,
    ): List<Pair<Long, Double>> {
        val sorted = samples.sortedBy { it.first }.distinctBy { it.first }
        val n = sorted.size
        if (n < 2) return emptyList()
        val out = ArrayList<Pair<Long, Double>>(n)
        for (i in 0 until n) {
            val (tCur, vCur) = sorted[i]
            val hasPrev = i > 0 && (tCur - sorted[i - 1].first) in MIN_INTRADAY_DT_SEC..maxGapSec
            val hasNext = i + 1 < n && (sorted[i + 1].first - tCur) in MIN_INTRADAY_DT_SEC..maxGapSec

            val ratePerHour: Double? = when {
                hasPrev && hasNext -> {
                    val dtHours = (sorted[i + 1].first - sorted[i - 1].first) / 3600.0
                    (sorted[i + 1].second - sorted[i - 1].second) / dtHours
                }
                hasPrev -> {
                    val dtHours = (tCur - sorted[i - 1].first) / 3600.0
                    (vCur - sorted[i - 1].second) / dtHours
                }
                hasNext -> {
                    val dtHours = (sorted[i + 1].first - tCur) / 3600.0
                    (sorted[i + 1].second - vCur) / dtHours
                }
                else -> null
            }
            if (ratePerHour != null && ratePerHour.isFinite()) {
                out.add(tCur to ratePerHour)
            }
        }
        return out
    }

    /**
     * Computes day-over-day rate of change (units per day) across dated observations.
     */
    @JvmStatic
    @JvmOverloads
    fun computeDailyRates(
        samples: List<Pair<LocalDate, Double>>,
        maxGapDays: Long = DEFAULT_MAX_DAILY_GAP_DAYS,
    ): List<Pair<LocalDate, Double>> {
        val sorted = samples.sortedBy { it.first }.distinctBy { it.first }
        if (sorted.size < 2) return emptyList()
        val out = ArrayList<Pair<LocalDate, Double>>(sorted.size - 1)
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            val dtDays = ChronoUnit.DAYS.between(prev.first, cur.first)
            if (dtDays in 1L..maxGapDays) {
                val slope = (cur.second - prev.second) / dtDays.toDouble()
                if (slope.isFinite()) {
                    out.add(cur.first to slope)
                }
            }
        }
        return out
    }

    @JvmStatic
    fun formatRateUnit(baseUnit: String?, perDay: Boolean): String {
        val suffix = if (perDay) "/day" else "/hr"
        val clean = baseUnit?.trim().orEmpty()
        return if (clean.isEmpty()) "Δ$suffix" else "$clean$suffix"
    }

    @JvmStatic
    fun formatSignedRate(value: Double, rateUnit: String): String {
        val pattern = if (abs(value) >= 100.0) "%+.0f" else "%+.1f"
        val num = String.format(Locale.US, pattern, value)
        return if (rateUnit.isNotBlank()) "$num $rateUnit" else num
    }

    @JvmStatic
    fun canTransformToRate(spec: ChartSpec): Boolean {
        if (spec.isEmpty) return false
        val primary = spec.series.filter { it.axis == AxisSide.START && !it.key.startsWith("overlay_") }
        if (primary.isEmpty()) return false
        if (primary.any { it.style is SeriesStyle.Stages }) return false
        return primary.any { it.points.size >= 2 }
    }

    /**
     * Converts the primary numeric series on [AxisSide.START] into signed rate-of-change curves
     * with a dashed zero baseline. Preserves categorical stage charts untouched.
     */
    @JvmStatic
    fun transformSpecToRate(spec: ChartSpec): ChartSpec {
        if (!canTransformToRate(spec)) return spec
        val isEpochDay = spec.xAxis.format == ChartValueFormat.EPOCH_DAY
        val rateUnit = formatRateUnit(spec.yAxis.unit, perDay = isEpochDay)
        val rateSuffix = if (isEpochDay) " (Δ/day)" else " (Δ/hr)"

        val transformedSeries = spec.series.map { series ->
            if (series.axis != AxisSide.START || series.key.startsWith("overlay_") || series.style is SeriesStyle.Stages) {
                series
            } else {
                val filteredPts = series.points.filter { !(series.key == "hr" && it.y <= 0.0) }
                val ratePoints = if (isEpochDay) {
                    computeEpochDayRates(filteredPts)
                } else {
                    val pairs = filteredPts.map { Math.round(it.x) to it.y }
                    computeHourlyRates(pairs).map { (ts, r) -> ChartPoint(ts.toDouble(), r) }
                }
                val color = when (val st = series.style) {
                    is SeriesStyle.Line -> st.color
                    is SeriesStyle.Column -> st.color
                    is SeriesStyle.Range -> st.color
                    is SeriesStyle.Span -> st.color
                    is SeriesStyle.Stages -> Color.GRAY
                }
                val newStyle = SeriesStyle.Line(
                    color = color,
                    curve = LineCurve.STRAIGHT,
                    filled = false,
                    showPoints = true,
                    showLine = true,
                    maxGap = null,
                )
                val baseLabel = series.label.ifBlank { series.key.uppercase(Locale.US) }
                series.copy(
                    label = if (baseLabel.contains("Δ/")) baseLabel else "$baseLabel$rateSuffix",
                    points = ratePoints,
                    style = newStyle,
                )
            }
        }

        val allRates = transformedSeries
            .filter { it.axis == AxisSide.START && !it.key.startsWith("overlay_") }
            .flatMap { s -> s.points.map { it.y } }
        if (allRates.isEmpty()) return spec

        val minR = minOf(0.0, allRates.min())
        val maxR = maxOf(0.0, allRates.max())
        val span = (maxR - minR).coerceAtLeast(1.0)
        val pad = span * 0.14

        val newYAxis = spec.yAxis.copy(
            format = ChartValueFormat.ONE_DECIMAL,
            minimum = minR - pad,
            maximum = maxR + pad,
            unit = rateUnit,
            labeler = null,
        )
        val newLimits = spec.limitLines.filter { it.axis != AxisSide.START } +
            LimitLineSpec(value = 0.0, color = ZERO_LINE_COLOR, dashed = true, axis = AxisSide.START)

        return spec.copy(
            series = transformedSeries,
            yAxis = newYAxis,
            limitLines = newLimits,
        )
    }

    @JvmStatic
    fun transformOverlayToRate(overlay: ColmiChartOverlay.OverlayData): ColmiChartOverlay.OverlayData {
        val rates = computeHourlyRates(overlay.samples.map { it.tsSec to it.value })
            .map { (ts, r) -> ColmiChartOverlay.OverlaySample(ts, r) }
        val rateUnit = formatRateUnit(overlay.unit, perDay = false)
        val rateLabel = if (overlay.label.contains("Δ/")) overlay.label else "${overlay.label} (Δ/hr)"
        return overlay.copy(
            label = rateLabel,
            unit = rateUnit,
            format = ChartValueFormat.ONE_DECIMAL,
            samples = rates,
            isRate = true,
        )
    }

    @JvmStatic
    fun wrapPrimaryRateSelection(
        baseSelector: ((Double) -> ChartSelection)?,
        rateSpec: ChartSpec,
    ): (Double) -> ChartSelection {
        val rateUnit = rateSpec.yAxis.unit.orEmpty()
        val rateSeries = rateSpec.series.filter { it.axis == AxisSide.START && !it.key.startsWith("overlay_") }
        return { x ->
            val base = baseSelector?.invoke(x)
            val rows = mutableListOf<ChartSelection.Row>()
            val descParts = mutableListOf<String>()
            for (s in rateSeries) {
                val nearest = s.points.minByOrNull { abs(it.x - x) }
                if (nearest != null && abs(nearest.x - x) <= 1800.0) {
                    val color = (s.style as? SeriesStyle.Line)?.color ?: Color.WHITE
                    val text = "${s.label}: ${formatSignedRate(nearest.y, rateUnit)}"
                    rows.add(ChartSelection.Row(color, text))
                    descParts.add(text)
                }
            }
            val title = base?.title.orEmpty()
            if (rows.isEmpty()) {
                base ?: ChartSelection(title, emptyList(), "")
            } else {
                ChartSelection(title, rows, descParts.joinToString("; "))
            }
        }
    }

    private fun computeEpochDayRates(points: List<ChartPoint>): List<ChartPoint> {
        val sorted = points.sortedBy { it.x }.distinctBy { it.x }
        if (sorted.size < 2) return emptyList()
        val out = ArrayList<ChartPoint>(sorted.size - 1)
        for (i in 1 until sorted.size) {
            val dx = sorted[i].x - sorted[i - 1].x
            if (dx in 0.5..3.5) {
                val slope = (sorted[i].y - sorted[i - 1].y) / dx
                if (slope.isFinite()) {
                    out.add(ChartPoint(sorted[i].x, slope))
                }
            }
        }
        return out
    }
}
