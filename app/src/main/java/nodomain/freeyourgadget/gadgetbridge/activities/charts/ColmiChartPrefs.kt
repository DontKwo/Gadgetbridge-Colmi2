package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.AxisSide
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartSeries
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartSpec
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartValueFormat
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.LineCurve
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.SeriesStyle
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Global chart display helpers for line/dot interpolation modes and tight Y-axis auto-zoom.
 */
object ColmiChartPrefs {
    const val PREF_CHART_LINE_STYLE = "colmi_chart_line_style"
    const val PREF_CHART_AUTO_ZOOM_Y = "colmi_chart_auto_zoom_y"
    const val PREF_CHART_OVERLAY_METRIC = "colmi_chart_overlay_metric"
    const val PREF_OVERLAY_REMEMBER = "colmi_chart_overlay_remember"
    const val PREF_OVERLAY_DEFAULT = "colmi_chart_overlay_default"
    private const val PREF_CHART_OVERLAYS_PREFIX = "colmi_chart_overlays_"
    private const val PREF_OVERLAY_STYLE_PREFIX = "colmi_overlay_style_"
    private const val PREF_OVERLAY_RATE_PREFIX = "colmi_overlay_rate_"
    private const val PREF_PRIMARY_RATE_PREFIX = "colmi_primary_rate_"
    const val MAX_ACTIVE_OVERLAYS = 2

    enum class OverlayMetric(
        val prefValue: String,
        val label: String,
        val shortLabel: String,
    ) {
        NONE("none", "None (off)", "Off"),
        STEPS("steps", "Steps (per interval)", "Steps"),
        HEART_RATE("heart_rate", "Heart Rate (bpm)", "HR"),
        SPO2("spo2", "Blood Oxygen (%)", "SpO2"),
        TEMPERATURE("temperature", "Skin Temperature", "Temp"),
        STRESS("stress", "Stress Index", "Stress"),
        HRV("hrv", "HRV (ms)", "HRV");

        companion object {
            @JvmStatic
            fun fromPref(raw: String?): OverlayMetric {
                return entries.firstOrNull { it.prefValue == raw } ?: NONE
            }
        }
    }

    @JvmStatic
    fun isRememberOverlaysPerChart(context: Context? = null): Boolean {
        val prefs = try {
            GBApplication.getPrefs()
        } catch (_: Exception) {
            return true
        }
        return prefs.getBoolean(PREF_OVERLAY_REMEMBER, true)
    }

    @JvmStatic
    fun getDefaultOverlayMetric(context: Context? = null): OverlayMetric {
        val prefs = try {
            GBApplication.getPrefs()
        } catch (_: Exception) {
            null
        }
        return OverlayMetric.fromPref(prefs?.getString(PREF_OVERLAY_DEFAULT, OverlayMetric.NONE.prefValue))
    }

    @JvmStatic
    fun normalizeChartKey(rawKey: String?): String {
        val cleaned = rawKey?.lowercase(java.util.Locale.ROOT)?.trim().orEmpty()
        return when {
            cleaned.isEmpty() -> "default"
            cleaned.contains("heart") || cleaned == "hr" || cleaned == "activity" || cleaned == "livestats" -> "heart_rate"
            cleaned.contains("step") || cleaned == "calories" || cleaned == "activitylist" -> "steps"
            cleaned.contains("spo2") -> "spo2"
            cleaned.contains("temp") -> "temperature"
            cleaned.contains("stress") -> "stress"
            cleaned.contains("hrv") -> "hrv"
            cleaned.contains("sleep") -> "sleep"
            else -> cleaned.replace(Regex("[^a-z0-9_]"), "_")
        }
    }

    @JvmStatic
    fun getOverlaysForChart(context: Context?, chartKey: String?): List<OverlayMetric> {
        val prefs = try {
            GBApplication.getPrefs()
        } catch (_: Exception) {
            return emptyList()
        }
        val key = PREF_CHART_OVERLAYS_PREFIX + normalizeChartKey(chartKey)
        val raw = prefs.getString(key, null)
        if (raw != null) {
            if (raw.isBlank()) return emptyList()
            return raw.split(',')
                .mapNotNull { token -> OverlayMetric.fromPref(token.trim()).takeIf { it != OverlayMetric.NONE } }
                .distinct()
                .take(MAX_ACTIVE_OVERLAYS)
        }
        val fallbackDefault = getDefaultOverlayMetric(context)
        return if (fallbackDefault != OverlayMetric.NONE) listOf(fallbackDefault) else emptyList()
    }

    @JvmStatic
    fun setOverlaysForChart(chartKey: String?, metrics: List<OverlayMetric>) {
        val prefs = try {
            GBApplication.getPrefs().getPreferences()
        } catch (_: Exception) {
            return
        }
        val key = PREF_CHART_OVERLAYS_PREFIX + normalizeChartKey(chartKey)
        val serialized = metrics.filter { it != OverlayMetric.NONE }
            .distinct()
            .take(MAX_ACTIVE_OVERLAYS)
            .joinToString(",") { it.prefValue }
        prefs.edit().putString(key, serialized).apply()
    }

    @JvmStatic
    fun clearTransientOverlays() {
        val prefs = try {
            GBApplication.getPrefs().getPreferences()
        } catch (_: Exception) {
            return
        }
        val editor = prefs.edit()
        for (k in prefs.all.keys) {
            if (k.startsWith(PREF_CHART_OVERLAYS_PREFIX)) {
                editor.remove(k)
            }
        }
        editor.remove(PREF_CHART_OVERLAY_METRIC)
        editor.apply()
    }

    @JvmStatic
    fun getOverlayLineStyle(context: Context?, metric: OverlayMetric): LineStyle {
        val prefs = try {
            GBApplication.getPrefs()
        } catch (_: Exception) {
            return LineStyle.DEFAULT
        }
        val raw = prefs.getString(PREF_OVERLAY_STYLE_PREFIX + metric.prefValue, LineStyle.DEFAULT.prefValue)
        return LineStyle.fromPref(raw)
    }

    @JvmStatic
    fun setOverlayLineStyle(metric: OverlayMetric, style: LineStyle) {
        val prefs = try {
            GBApplication.getPrefs().getPreferences()
        } catch (_: Exception) {
            return
        }
        prefs.edit().putString(PREF_OVERLAY_STYLE_PREFIX + metric.prefValue, style.prefValue).apply()
    }

    @JvmStatic
    fun isPrimaryRateMode(context: Context?, chartKey: String?): Boolean {
        val prefs = try {
            GBApplication.getPrefs()
        } catch (_: Exception) {
            return false
        }
        return prefs.getBoolean(PREF_PRIMARY_RATE_PREFIX + normalizeChartKey(chartKey), false)
    }

    @JvmStatic
    fun setPrimaryRateMode(chartKey: String?, enabled: Boolean) {
        val prefs = try {
            GBApplication.getPrefs().getPreferences()
        } catch (_: Exception) {
            return
        }
        prefs.edit().putBoolean(PREF_PRIMARY_RATE_PREFIX + normalizeChartKey(chartKey), enabled).apply()
    }

    @JvmStatic
    fun isOverlayRateMode(context: Context?, metric: OverlayMetric): Boolean {
        val prefs = try {
            GBApplication.getPrefs()
        } catch (_: Exception) {
            return false
        }
        return prefs.getBoolean(PREF_OVERLAY_RATE_PREFIX + metric.prefValue, false)
    }

    @JvmStatic
    fun setOverlayRateMode(metric: OverlayMetric, enabled: Boolean) {
        val prefs = try {
            GBApplication.getPrefs().getPreferences()
        } catch (_: Exception) {
            return
        }
        prefs.edit().putBoolean(PREF_OVERLAY_RATE_PREFIX + metric.prefValue, enabled).apply()
    }

    @JvmStatic
    fun getOverlayMetric(context: Context): OverlayMetric {
        return getOverlaysForChart(context, "default").firstOrNull() ?: OverlayMetric.NONE
    }

    @JvmStatic
    fun setOverlayMetric(metric: OverlayMetric) {
        setOverlaysForChart("default", if (metric == OverlayMetric.NONE) emptyList() else listOf(metric))
    }

    enum class LineStyle(val prefValue: String) {
        DEFAULT("default"),
        DOTS_ONLY("dots"),
        LINEAR("linear"),
        POLYNOMIAL("polynomial");

        companion object {
            @JvmStatic
            fun fromPref(raw: String?): LineStyle {
                return entries.firstOrNull { it.prefValue == raw } ?: DEFAULT
            }
        }
    }

    @JvmStatic
    fun getLineStyle(context: Context): LineStyle {
        val prefs = try {
            GBApplication.getPrefs()
        } catch (_: Exception) {
            null
        }
        return LineStyle.fromPref(prefs?.getString(PREF_CHART_LINE_STYLE, LineStyle.DEFAULT.prefValue))
    }

    @JvmStatic
    fun setLineStyle(style: LineStyle) {
        GBApplication.getPrefs().getPreferences()
            .edit()
            .putString(PREF_CHART_LINE_STYLE, style.prefValue)
            .apply()
    }

    @JvmStatic
    fun isAutoZoomY(context: Context): Boolean {
        val prefs = try {
            GBApplication.getPrefs()
        } catch (_: Exception) {
            return true
        }
        return prefs.getBoolean(PREF_CHART_AUTO_ZOOM_Y, true)
    }

    @JvmStatic
    fun setAutoZoomY(enabled: Boolean) {
        GBApplication.getPrefs().getPreferences()
            .edit()
            .putBoolean(PREF_CHART_AUTO_ZOOM_Y, enabled)
            .apply()
    }

    /**
     * Rewrites all [SeriesStyle.Line] series according to the selected [lineStyle].
     * Categorical stage, range, column, and span series are preserved as-is.
     */
    @JvmStatic
    fun applyLineStyle(spec: ChartSpec, lineStyle: LineStyle): ChartSpec {
        if (lineStyle == LineStyle.DEFAULT || spec.isEmpty) {
            return spec
        }
        val updatedSeries = spec.series.map { series ->
            val style = series.style
            if (style !is SeriesStyle.Line || series.key.startsWith("overlay_")) {
                series
            } else {
                val nextStyle = when (lineStyle) {
                    LineStyle.DEFAULT -> style
                    LineStyle.DOTS_ONLY -> style.copy(showLine = false, showPoints = true, filled = false)
                    LineStyle.LINEAR -> style.copy(showLine = true, showPoints = true, curve = LineCurve.STRAIGHT, maxGap = null)
                    LineStyle.POLYNOMIAL -> style.copy(showLine = true, showPoints = true, curve = LineCurve.SMOOTH, maxGap = null)
                }
                series.copy(style = nextStyle)
            }
        }
        return spec.copy(series = updatedSeries)
    }

    /**
     * Computes tight Y-axis bounds around the data visible inside `[visibleMinX, visibleMaxX]`
     * on [axisSide], adding a small visual margin so top/bottom dots and curves are never clipped.
     * Returns `null` when that axis carries categorical stage rows or has no numeric points.
     */
    @JvmStatic
    fun computeVisibleYBounds(
        spec: ChartSpec,
        axisSide: AxisSide,
        visibleMinX: Double?,
        visibleMaxX: Double?,
    ): Pair<Double, Double>? {
        val axisSpec = if (axisSide == AxisSide.END) spec.endYAxis else spec.yAxis
        axisSpec ?: return null

        val axisSeries = spec.series.filter { it.axis == axisSide && it.points.isNotEmpty() }
        if (axisSeries.isEmpty()) {
            return null
        }
        // Categorical sleep/activity stage rows use fixed discrete row indices (-0.5..N)
        if (axisSeries.any { it.style is SeriesStyle.Stages }) {
            return null
        }

        val allValues = mutableListOf<Double>()
        val visibleValues = mutableListOf<Double>()
        for (series in axisSeries) {
            collectYValues(series, null, null, allValues)
            collectYValues(series, visibleMinX, visibleMaxX, visibleValues)
        }
        val targetValues = if (visibleValues.isNotEmpty()) visibleValues else allValues
        if (targetValues.isEmpty()) {
            return null
        }

        val hasZeroBaseline = spec.limitLines.any { it.axis == axisSide && abs(it.value) < 1e-6 }
        val dataMin = if (hasZeroBaseline) minOf(0.0, targetValues.min()) else targetValues.min()
        val dataMax = if (hasZeroBaseline) maxOf(0.0, targetValues.max()) else targetValues.max()
        val span = dataMax - dataMin
        val isDecimal = axisSpec.format == ChartValueFormat.DECIMAL ||
            axisSpec.format == ChartValueFormat.ONE_DECIMAL

        val minPad = if (isDecimal) 0.4 else 2.0
        val pad = if (span > 0.0) {
            maxOf(minPad, span * 0.12)
        } else {
            maxOf(if (isDecimal) 0.8 else 3.0, abs(dataMin) * 0.05)
        }

        var lo = dataMin - pad
        var hi = dataMax + pad

        // Keep counts/HR/percentages non-negative when data itself is non-negative and not a signed rate axis
        if (!hasZeroBaseline && dataMin >= 0.0 && lo < 0.0) {
            lo = 0.0
        }
        // Respect tight natural ceilings such as 100% SpO2 / stress when original axis was capped near 100
        val origMax = axisSpec.maximum
        if (origMax != null && origMax <= 101.0 && dataMax <= 100.0 && hi > 100.5) {
            hi = 100.5
        }
        if (axisSpec.format == ChartValueFormat.INTEGER) {
            lo = floor(lo)
            hi = ceil(hi)
            if (hi <= lo) {
                hi = lo + 1.0
            }
        }
        return Pair(lo, hi)
    }

    private fun collectYValues(
        series: ChartSeries,
        minX: Double?,
        maxX: Double?,
        out: MutableList<Double>,
    ) {
        val style = series.style
        val hasColumns = style is SeriesStyle.Column
        for (p in series.points) {
            val endX = p.xEnd ?: p.x
            if (minX != null && endX < minX) continue
            if (maxX != null && p.x > maxX) continue
            if (style is SeriesStyle.Line && p.y <= 0.0 && series.key == "hr") continue
            out.add(p.y)
            p.low?.let { out.add(it) }
            if (style is SeriesStyle.Line && style.filled && style.fillBase != null) {
                out.add(style.fillBase)
            }
            if (hasColumns) {
                out.add(0.0)
            }
        }
    }
}
