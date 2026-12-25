package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHeartRateSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHrvValueSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiSpo2SampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiStressSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiTemperatureSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiHealthAlertEvaluator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureUnit
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Computes statistical Pearson correlations (time-paired and day-paired) and summarizes
 * Day / Week / Month / All-Data wellness metrics, anomalies, trends, and suggestions from real DB rows.
 */
object ColmiHealthAnalyzer {

    enum class PeriodWindow(val label: String, val days: Int) {
        DAY("Day", 1),
        WEEK("7 Days", 7),
        MONTH("30 Days", 30),
        ALL("All Data", 3650),
    }

    data class CorrelationStats(
        val r: Double,
        val n: Int,
        val strength: String,
    )

    data class MetricPairCorrelation(
        val title: String,
        val stats: CorrelationStats,
        val interpretation: String,
        val technicalDetails: String = "",
    )

    data class DailyAggregate(
        val date: LocalDate,
        val steps: Int,
        val sleepHours: Double?,
        val hrAvg: Double?,
        val restingHr: Double?,
        val spo2Avg: Double?,
        val spo2Min: Int?,
        val tempAvgC: Double?,
        val stressAvg: Double?,
        val hrvAvg: Double?,
    )

    data class StatRow(
        val label: String,
        val value: String,
        val context: String,
        val tone: ColmiHealthRanges.StatusTone,
    )

    data class HealthReport(
        val period: PeriodWindow,
        val headline: String,
        val summaryParagraph: String,
        val statsAtGlance: List<StatRow>,
        val anomalies: List<String>,
        val correlations: List<MetricPairCorrelation>,
        val suggestions: List<String>,
        val daysWithData: Int,
    )

    /** Computes Pearson correlation r across paired (x, y) observations; returns null if n < 4 or zero variance. */
    @JvmStatic
    fun pearsonCorrelation(xs: List<Double>, ys: List<Double>): CorrelationStats? {
        val n = minOf(xs.size, ys.size)
        if (n < 4) return null
        val meanX = xs.take(n).average()
        val meanY = ys.take(n).average()
        var num = 0.0
        var sumSqX = 0.0
        var sumSqY = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - meanX
            val dy = ys[i] - meanY
            num += dx * dy
            sumSqX += dx * dx
            sumSqY += dy * dy
        }
        val denom = sqrt(sumSqX * sumSqY)
        if (denom <= 1e-9) return null
        val r = (num / denom).coerceIn(-1.0, 1.0)
        return CorrelationStats(r = r, n = n, strength = describeStrength(r))
    }

    @JvmStatic
    fun describeStrength(r: Double): String {
        val absR = abs(r)
        val dir = if (r >= 0.0) "positive" else "negative"
        return when {
            absR >= 0.70 -> "high $dir correlation"
            absR >= 0.40 -> "moderate $dir correlation"
            absR >= 0.20 -> "low $dir correlation"
            else -> "minimal correlation"
        }
    }

    @JvmStatic
    fun pairTimeSeries(
        seriesA: List<Pair<Long, Double>>,
        seriesB: List<Pair<Long, Double>>,
        maxDeltaSec: Long = 900L,
    ): Pair<List<Double>, List<Double>> {
        if (seriesA.isEmpty() || seriesB.isEmpty()) return emptyList<Double>() to emptyList()
        val xs = mutableListOf<Double>()
        val ys = mutableListOf<Double>()
        val sortedB = seriesB.sortedBy { it.first }
        for ((tsA, valA) in seriesA) {
            var bestVal: Double? = null
            var bestDist = Long.MAX_VALUE
            for ((tsB, valB) in sortedB) {
                val dist = abs(tsB - tsA)
                if (dist <= maxDeltaSec && dist < bestDist) {
                    bestDist = dist
                    bestVal = valB
                } else if (tsB - tsA > maxDeltaSec) {
                    break
                }
            }
            if (bestVal != null) {
                xs.add(valA)
                ys.add(bestVal)
            }
        }
        return xs to ys
    }

    @JvmStatic
    fun analyzePeriod(
        days: List<DailyAggregate>,
        longTermDays: List<DailyAggregate>,
        period: PeriodWindow,
        user: ActivityUser,
        temperatureUnit: TemperatureUnit,
    ): HealthReport {
        val profile = ColmiHealthRanges.profileFromUser(user, temperatureUnit)
        val stepsGoal = user.stepsGoal.coerceAtLeast(1000)
        val sleepGoalHours = user.sleepDurationGoal / 60.0
        val sleepRec = ColmiHealthRanges.sleepHoursNumericRange(profile.ageYears)
        val hrvRec = ColmiHealthRanges.hrvTypicalRmssdRange(profile.ageYears)

        val activeDays = days.filter {
            it.steps > 0 || it.sleepHours != null || it.hrAvg != null ||
                it.spo2Avg != null || it.tempAvgC != null || it.stressAvg != null || it.hrvAvg != null
        }

        if (activeDays.isEmpty()) {
            return HealthReport(
                period = period,
                headline = "No readings logged for this ${period.label.lowercase(Locale.US)} window",
                summaryParagraph = "Sync your COLMI Ring 2 or run a measurement in Measure Now to generate personalized analysis.",
                statsAtGlance = emptyList(),
                anomalies = emptyList(),
                correlations = emptyList(),
                suggestions = listOf("Connect and sync your ring after wearing it overnight and during the day."),
                daysWithData = 0,
            )
        }

        val stepsDays = activeDays.filter { it.steps > 0 }
        val avgSteps = stepsDays.map { it.steps }.takeIf { it.isNotEmpty() }?.average()
        val longAvgSteps = longTermDays.filter { it.steps > 0 }.map { it.steps }.takeIf { it.isNotEmpty() }?.average()

        val sleepDays = activeDays.mapNotNull { it.sleepHours }.filter { it > 0.25 }
        val avgSleep = sleepDays.takeIf { it.isNotEmpty() }?.average()
        val longAvgSleep = longTermDays.mapNotNull { it.sleepHours }.filter { it > 0.25 }.takeIf { it.isNotEmpty() }?.average()

        val hrDays = activeDays.mapNotNull { it.hrAvg }
        val restingDays = activeDays.mapNotNull { it.restingHr }
        val avgHr = hrDays.takeIf { it.isNotEmpty() }?.average()
        val avgResting = restingDays.takeIf { it.isNotEmpty() }?.average()
        val longAvgResting = longTermDays.mapNotNull { it.restingHr }.takeIf { it.isNotEmpty() }?.average()

        val spo2Days = activeDays.mapNotNull { it.spo2Avg }
        val avgSpo2 = spo2Days.takeIf { it.isNotEmpty() }?.average()
        val minSpo2 = activeDays.mapNotNull { it.spo2Min }.minOrNull()

        val tempDays = activeDays.mapNotNull { it.tempAvgC }
        val avgTempC = tempDays.takeIf { it.isNotEmpty() }?.average()
        val longTempC = longTermDays.mapNotNull { it.tempAvgC }.takeIf { it.isNotEmpty() }?.average()

        val stressDays = activeDays.mapNotNull { it.stressAvg }
        val avgStress = stressDays.takeIf { it.isNotEmpty() }?.average()

        val hrvDays = activeDays.mapNotNull { it.hrvAvg }
        val avgHrv = hrvDays.takeIf { it.isNotEmpty() }?.average()
        val longAvgHrv = longTermDays.mapNotNull { it.hrvAvg }.takeIf { it.isNotEmpty() }?.average()

        val stats = mutableListOf<StatRow>()
        val anomalies = mutableListOf<String>()
        val suggestions = mutableListOf<String>()

        if (avgSteps != null) {
            val pctGoal = (avgSteps * 100.0 / stepsGoal).roundToInt()
            val deltaStr = if (period != PeriodWindow.ALL && longAvgSteps != null && longAvgSteps > 0) {
                val pctDiff = ((avgSteps - longAvgSteps) * 100.0 / longAvgSteps).roundToInt()
                " (${if (pctDiff >= 0) "+" else ""}$pctDiff% vs long-term)"
            } else ""
            val tone = if (avgSteps >= stepsGoal * 0.75) ColmiHealthRanges.StatusTone.IN_RANGE else ColmiHealthRanges.StatusTone.ATTENTION
            stats.add(StatRow("Steps", "${avgSteps.roundToInt()} / day", "$pctGoal% of $stepsGoal goal$deltaStr", tone))
            if (avgSteps < stepsGoal * 0.75) {
                suggestions.add("Daily step average (${avgSteps.roundToInt()}, $pctGoal% of your $stepsGoal target); adding 10-15 min walks can bridge the gap.")
            }
        }

        if (avgSleep != null) {
            val tone = if (avgSleep in (sleepRec.first - 0.5)..(sleepRec.second + 0.5)) {
                ColmiHealthRanges.StatusTone.IN_RANGE
            } else {
                ColmiHealthRanges.StatusTone.ATTENTION
            }
            val trend = if (period != PeriodWindow.ALL && longAvgSleep != null) {
                val diffMin = ((avgSleep - longAvgSleep) * 60.0).roundToInt()
                " (${if (diffMin >= 0) "+" else ""}${diffMin}m vs baseline)"
            } else ""
            stats.add(StatRow("Sleep", formatHours(avgSleep), "Target ${String.format(Locale.US, "%.1f", sleepGoalHours)}h$trend", tone))
            val shortNights = activeDays.count { (it.sleepHours ?: 99.0) < 6.0 && (it.sleepHours ?: 0.0) > 0.25 }
            if (shortNights > 0) {
                anomalies.add("Short sleep (<6h) detected on $shortNights night${if (shortNights == 1) "" else "s"}.")
                suggestions.add("Prioritize consistent bedtime to keep sleep in your ${sleepRec.first.toInt()}-${sleepRec.second.toInt()}h age range.")
            }
        }

        if (avgHr != null) {
            val rhr = avgResting ?: avgHr
            val tone = if (rhr in 50.0..100.0) ColmiHealthRanges.StatusTone.IN_RANGE else ColmiHealthRanges.StatusTone.ATTENTION
            val rhrDelta = if (period != PeriodWindow.ALL && longAvgResting != null) {
                val d = (rhr - longAvgResting).roundToInt()
                " (resting ~${rhr.roundToInt()} bpm, ${if (d >= 0) "+" else ""}$d vs baseline)"
            } else {
                " (resting ~${rhr.roundToInt()} bpm)"
            }
            stats.add(StatRow("Heart Rate", "${avgHr.roundToInt()} bpm avg", "Healthy rest 60-100 bpm$rhrDelta", tone))
            if (longAvgResting != null && rhr - longAvgResting >= 7.0) {
                anomalies.add("Resting HR averaged ${rhr.roundToInt()} bpm, which is +${(rhr - longAvgResting).roundToInt()} bpm above your long-term baseline.")
                suggestions.add("Resting HR is +${(rhr - longAvgResting).roundToInt()} bpm above your baseline; prioritize sleep, hydration, and lighter exertion until it settles.")
            }
        }

        if (avgSpo2 != null) {
            val tone = if ((minSpo2 ?: 98) >= 92 && avgSpo2 >= 95.0) ColmiHealthRanges.StatusTone.IN_RANGE else ColmiHealthRanges.StatusTone.ATTENTION
            stats.add(StatRow("Blood Oxygen", "${avgSpo2.roundToInt()}% avg", "Min ${minSpo2 ?: avgSpo2.roundToInt()}% (typical 95-100%)", tone))
            if (minSpo2 != null && minSpo2 < 90) {
                anomalies.add("SpO2 dipped to $minSpo2% (verify snug ring fit if this was a single noisy sample).")
                suggestions.add("Check ring snugness and warm cold fingers before sleep if SpO2 dipped below 90%.")
            }
        }

        if (avgTempC != null) {
            val isF = temperatureUnit == TemperatureUnit.FAHRENHEIT
            val disp = if (isF) avgTempC * 9.0 / 5.0 + 32.0 else avgTempC
            val unit = if (isF) "°F" else "°C"
            val deltaC = longTempC?.let { avgTempC - it }
            val deltaStr = if (period != PeriodWindow.ALL && deltaC != null) {
                val dDisp = if (isF) deltaC * 9.0 / 5.0 else deltaC
                String.format(Locale.US, " (%+.1f%s vs baseline)", dDisp, unit)
            } else ""
            val tone = if (deltaC == null || abs(deltaC) < 1.0) ColmiHealthRanges.StatusTone.IN_RANGE else ColmiHealthRanges.StatusTone.ATTENTION
            stats.add(StatRow("Skin Temp", String.format(Locale.US, "%.1f%s", disp, unit), "Peripheral ring skin temp$deltaStr", tone))
            if (deltaC != null && abs(deltaC) >= 0.8) {
                val dDisp = if (isF) deltaC * 9.0 / 5.0 else deltaC
                anomalies.add(String.format(Locale.US, "Skin temperature shifted %+.1f%s relative to your long-term baseline.", dDisp, unit))
                suggestions.add("Note ambient room temperature or early signs of illness/recovery when skin temperature shifts persistently.")
            }
        }

        if (avgHrv != null) {
            val tone = if (avgHrv >= hrvRec.first * 0.8) ColmiHealthRanges.StatusTone.IN_RANGE else ColmiHealthRanges.StatusTone.ATTENTION
            val deltaHrv = if (period != PeriodWindow.ALL && longAvgHrv != null) {
                val d = (avgHrv - longAvgHrv).roundToInt()
                " (${if (d >= 0) "+" else ""}$d ms vs baseline)"
            } else ""
            stats.add(StatRow("HRV", "${avgHrv.roundToInt()} ms avg", "Age ${profile.ageYears} typical ${hrvRec.first}-${hrvRec.last} ms$deltaHrv", tone))
            if (longAvgHrv != null && avgHrv - longAvgHrv <= -10.0) {
                anomalies.add("HRV dropped ${abs((avgHrv - longAvgHrv).roundToInt())} ms below your personal baseline (possible fatigue or poor recovery).")
            }
        }

        if (avgStress != null) {
            val tone = if (avgStress < 60.0) ColmiHealthRanges.StatusTone.IN_RANGE else ColmiHealthRanges.StatusTone.ATTENTION
            stats.add(StatRow("Stress", "${avgStress.roundToInt()} / 99", if (avgStress < 30) "Relaxed" else if (avgStress < 60) "Normal" else "Elevated", tone))
            if (avgStress >= 65.0) {
                anomalies.add("Average stress score was elevated (${avgStress.roundToInt()}/99).")
                suggestions.add("Schedule deliberate recovery breaks or lighter training after high-stress windows.")
            }
        }

        val correlations = findCrossMetricCorrelations(activeDays)

        val attentionCount = stats.count { it.tone == ColmiHealthRanges.StatusTone.ATTENTION }
        val headline = when {
            anomalies.isEmpty() && attentionCount == 0 -> "${period.label} looks balanced across ${stats.size} tracked metrics"
            anomalies.isNotEmpty() -> "${anomalies.size} notable pattern${if (anomalies.size == 1) "" else "s"} flagged in ${period.label}"
            else -> "$attentionCount metric${if (attentionCount == 1) "" else "s"} outside your target zone in ${period.label}"
        }

        val summaryParts = mutableListOf<String>()
        summaryParts.add("Analyzed ${activeDays.size} day${if (activeDays.size == 1) "" else "s"} with logged ring data (short-term vs ${longTermDays.size}-day history).")
        if (avgSteps != null) summaryParts.add("Steps averaged ${avgSteps.roundToInt()}/day.")
        if (avgSleep != null) summaryParts.add("Sleep averaged ${formatHours(avgSleep)}.")
        if (avgHr != null) summaryParts.add("Heart rate averaged ${avgHr.roundToInt()} bpm.")
        if (suggestions.isEmpty()) {
            if (anomalies.isEmpty() && attentionCount == 0) {
                suggestions.add("Metrics are within expected ranges; keep consistent sleep and movement timing (not medical advice).")
            } else {
                suggestions.add("Monitor flagged metrics over the next few syncs while maintaining steady sleep and hydration (not medical advice).")
            }
        }

        return HealthReport(
            period = period,
            headline = headline,
            summaryParagraph = summaryParts.joinToString(" "),
            statsAtGlance = stats,
            anomalies = anomalies,
            correlations = correlations,
            suggestions = suggestions,
            daysWithData = activeDays.size,
        )
    }

    @JvmStatic
    fun findCrossMetricCorrelations(days: List<DailyAggregate>): List<MetricPairCorrelation> {
        if (days.size < 4) return emptyList()
        val sorted = days.sortedBy { it.date }
        val candidates = mutableListOf<MetricPairCorrelation>()

        fun evaluatePair(
            title: String,
            positiveMeaning: String,
            negativeMeaning: String,
            pairs: List<Pair<Double?, Double?>>,
        ) {
            val valid = pairs.mapNotNull { (a, b) -> if (a != null && b != null) a to b else null }
            val res = pearsonCorrelation(valid.map { it.first }, valid.map { it.second }) ?: return
            if (abs(res.r) >= 0.25) {
                val meaning = if (res.r >= 0) positiveMeaning else negativeMeaning
                candidates.add(
                    MetricPairCorrelation(
                        title = title,
                        stats = res,
                        interpretation = String.format(
                            Locale.US,
                            "%s: %s",
                            res.strength.replaceFirstChar { it.uppercase() },
                            meaning,
                        ),
                        technicalDetails = String.format(
                            Locale.US,
                            "Pearson r = %+.2f across %d synced days (%s).",
                            res.r,
                            res.n,
                            res.strength,
                        ),
                    )
                )
            }
        }

        evaluatePair(
            "Steps vs Avg Heart Rate",
            "more active days tended to have higher average heart rate.",
            "higher step days tended to show lower average heart rate.",
            sorted.map { (it.steps.takeIf { s -> s > 0 }?.toDouble()) to it.hrAvg },
        )
        evaluatePair(
            "Sleep Duration vs Same-Day Stress",
            "longer sleep aligned with higher stress readings.",
            "shorter sleep aligned with higher daytime stress.",
            sorted.map { it.sleepHours to it.stressAvg },
        )
        evaluatePair(
            "Sleep Duration vs Resting HR",
            "longer sleep aligned with slightly higher resting HR.",
            "better sleep aligned with lower resting heart rate.",
            sorted.map { it.sleepHours to it.restingHr },
        )
        evaluatePair(
            "Stress vs HRV",
            "higher stress aligned with higher HRV.",
            "higher stress days aligned with lower HRV recovery.",
            sorted.map { it.stressAvg to it.hrvAvg },
        )
        evaluatePair(
            "Skin Temp vs Resting HR",
            "warmer skin temperature days aligned with higher resting HR.",
            "warmer skin temperature days aligned with lower resting HR.",
            sorted.map { it.tempAvgC to it.restingHr },
        )
        return candidates.sortedByDescending { abs(it.stats.r) }
    }

    @JvmStatic
    fun loadReport(
        context: Context,
        device: GBDevice,
        period: PeriodWindow,
        anchorDate: LocalDate = LocalDate.now(),
    ): HealthReport {
        val user = ActivityUser()
        val tempUnit = GBApplication.getPrefs().getTemperatureUnit()
        return GBApplication.acquireDbReadOnly().use { db ->
            val session = db.daoSession
            val zone = ZoneId.systemDefault()
            val allDays = queryDailyAggregates(device, session, anchorDate, 365, zone)
            val windowStart = anchorDate.minusDays((period.days - 1).toLong())
            val periodDays = if (period == PeriodWindow.ALL) {
                allDays
            } else {
                allDays.filter { !it.date.isBefore(windowStart) && !it.date.isAfter(anchorDate) }
            }
            analyzePeriod(periodDays, allDays, period, user, tempUnit)
        }
    }

    private fun queryDailyAggregates(
        device: GBDevice,
        session: nodomain.freeyourgadget.gadgetbridge.entities.DaoSession,
        endDate: LocalDate,
        lookbackDays: Int,
        zone: ZoneId,
    ): List<DailyAggregate> {
        val coordinator = device.deviceCoordinator
        val startDate = endDate.minusDays((lookbackDays - 1).toLong())
        val startMs = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val startSec = (startMs / 1000L).toInt()
        val endSec = (endMs / 1000L).toInt()

        val stepsByDay = mutableMapOf<LocalDate, Int>()
        val hrByDay = mutableMapOf<LocalDate, MutableList<Int>>()
        val activitySamples = coordinator.getSampleProvider(device, session)
            ?.getAllActivitySamples(startSec, endSec)
            .orEmpty()
        for (s in activitySamples) {
            val d = Instant.ofEpochSecond(s.timestamp.toLong()).atZone(zone).toLocalDate()
            if (s.steps > 0) {
                stepsByDay[d] = (stepsByDay[d] ?: 0) + s.steps
            }
            if (ColmiHealthAlertEvaluator.isValidHeartRate(s.heartRate)) {
                hrByDay.getOrPut(d) { mutableListOf() }.add(s.heartRate)
            }
        }
        val extraHr = ColmiHeartRateSampleProvider(device, session).getAllSamples(startMs, endMs)
        for (h in extraHr) {
            if (ColmiHealthAlertEvaluator.isValidHeartRate(h.heartRate)) {
                val d = Instant.ofEpochMilli(h.timestamp).atZone(zone).toLocalDate()
                hrByDay.getOrPut(d) { mutableListOf() }.add(h.heartRate)
            }
        }

        val sleepByDay = mutableMapOf<LocalDate, Double>()
        val sleepSessions = coordinator.getSleepSessionProvider(device, session)
            ?.getSleepSessions(startSec, endSec)
            .orEmpty()
        for (sess in sleepSessions) {
            val d = Instant.ofEpochMilli(sess.endTime).atZone(zone).toLocalDate()
            val sleepSec = sess.lightSleepDuration + sess.deepSleepDuration + sess.remSleepDuration
            val hrs = sleepSec / 3600.0
            if (hrs > 0.1) {
                sleepByDay[d] = (sleepByDay[d] ?: 0.0) + hrs
            }
        }

        val spo2ByDay = mutableMapOf<LocalDate, MutableList<Int>>()
        val spo2Provider = coordinator.getSpo2SampleProvider(device, session) ?: ColmiSpo2SampleProvider(device, session)
        for (sp in spo2Provider.getAllSamples(startMs, endMs)) {
            if (ColmiHealthAlertEvaluator.isValidSpo2(sp.spo2)) {
                val d = Instant.ofEpochMilli(sp.timestamp).atZone(zone).toLocalDate()
                spo2ByDay.getOrPut(d) { mutableListOf() }.add(sp.spo2)
            }
        }

        val tempByDay = mutableMapOf<LocalDate, MutableList<Double>>()
        val tempProvider = coordinator.getTemperatureSampleProvider(device, session) ?: ColmiTemperatureSampleProvider(device, session)
        for (tp in tempProvider.getAllSamples(startMs, endMs)) {
            if (ColmiHealthAlertEvaluator.isValidTemperatureC(tp.temperature)) {
                val d = Instant.ofEpochMilli(tp.timestamp).atZone(zone).toLocalDate()
                tempByDay.getOrPut(d) { mutableListOf() }.add(tp.temperature.toDouble())
            }
        }

        val stressByDay = mutableMapOf<LocalDate, MutableList<Int>>()
        val stressProvider = coordinator.getStressSampleProvider(device, session) ?: ColmiStressSampleProvider(device, session)
        for (st in stressProvider.getAllSamples(startMs, endMs)) {
            if (st.stress in 1..99) {
                val d = Instant.ofEpochMilli(st.timestamp).atZone(zone).toLocalDate()
                stressByDay.getOrPut(d) { mutableListOf() }.add(st.stress)
            }
        }

        val hrvByDay = mutableMapOf<LocalDate, MutableList<Int>>()
        val hrvProvider = coordinator.getHrvValueSampleProvider(device, session) ?: ColmiHrvValueSampleProvider(device, session)
        for (hv in hrvProvider.getAllSamples(startMs, endMs)) {
            if (hv.value > 0) {
                val d = Instant.ofEpochMilli(hv.timestamp).atZone(zone).toLocalDate()
                hrvByDay.getOrPut(d) { mutableListOf() }.add(hv.value)
            }
        }

        val allDates = (stepsByDay.keys + sleepByDay.keys + hrByDay.keys + spo2ByDay.keys +
            tempByDay.keys + stressByDay.keys + hrvByDay.keys).toSortedSet()

        return allDates.map { d ->
            val hrs = hrByDay[d]?.sorted()
            val resting = if (!hrs.isNullOrEmpty()) {
                val p10Idx = (hrs.size * 0.1).toInt().coerceIn(0, hrs.lastIndex)
                hrs.subList(0, p10Idx + 1).average()
            } else null
            val spo2List = spo2ByDay[d]
            DailyAggregate(
                date = d,
                steps = stepsByDay[d] ?: 0,
                sleepHours = sleepByDay[d],
                hrAvg = hrs?.average(),
                restingHr = resting,
                spo2Avg = spo2List?.average(),
                spo2Min = spo2List?.minOrNull(),
                tempAvgC = tempByDay[d]?.average(),
                stressAvg = stressByDay[d]?.average(),
                hrvAvg = hrvByDay[d]?.average(),
            )
        }
    }

    private fun formatHours(hours: Double): String {
        val totalMin = (hours * 60.0).roundToInt().coerceAtLeast(0)
        val h = totalMin / 60
        val m = totalMin % 60
        return "${h}h ${m}m"
    }
}
