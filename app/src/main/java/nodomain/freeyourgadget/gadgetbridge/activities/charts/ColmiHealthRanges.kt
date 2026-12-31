package nodomain.freeyourgadget.gadgetbridge.activities.charts

import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureUnit
import java.time.LocalDate
import java.time.Period
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Informational human reference ranges personalized from [ActivityUser] age, gender, height, and weight.
 * Clearly labeled non-medical guidance so users can contextualize their ring metrics.
 */
object ColmiHealthRanges {

    enum class MetricTopic {
        ALL,
        HEART_RATE,
        SPO2,
        TEMPERATURE,
        HRV,
        STRESS,
        SLEEP,
        STEPS,
    }

    enum class StatusTone {
        IN_RANGE,
        ATTENTION,
        NEUTRAL,
    }

    data class RangeCard(
        val topic: MetricTopic,
        val title: String,
        val healthyRange: String,
        val guidance: String,
        val refMin: Double,
        val refMax: Double,
        val scaleMin: Double,
        val scaleMax: Double,
        val unit: String,
    )

    data class ProfileContext(
        val ageYears: Int,
        val gender: Int,
        val heightCm: Int,
        val weightKg: Int,
        val temperatureUnit: TemperatureUnit,
    )

    @JvmStatic
    fun topicFromChartName(chartName: String?): MetricTopic {
        return when (chartName?.lowercase(Locale.ROOT)) {
            "heartrate", "activity", "livestats", "heartrate_daily", "heartrate_week" -> MetricTopic.HEART_RATE
            "spo2" -> MetricTopic.SPO2
            "temperature" -> MetricTopic.TEMPERATURE
            "hrvstatus" -> MetricTopic.HRV
            "stress" -> MetricTopic.STRESS
            "sleep" -> MetricTopic.SLEEP
            "stepsweek", "calories", "activitylist" -> MetricTopic.STEPS
            else -> MetricTopic.ALL
        }
    }

    @JvmStatic
    fun topicFromWidgetId(widgetId: String?): MetricTopic {
        return when (widgetId?.lowercase(Locale.ROOT)) {
            "heartrate" -> MetricTopic.HEART_RATE
            "spo2" -> MetricTopic.SPO2
            "temperature" -> MetricTopic.TEMPERATURE
            "hrv" -> MetricTopic.HRV
            "stress" -> MetricTopic.STRESS
            "sleep" -> MetricTopic.SLEEP
            "steps", "today", "goals", "calories", "distance" -> MetricTopic.STEPS
            else -> MetricTopic.ALL
        }
    }

    @JvmStatic
    fun profileFromUser(
        user: ActivityUser,
        temperatureUnit: TemperatureUnit,
        today: LocalDate = LocalDate.now(),
    ): ProfileContext {
        val rawAge = user.age
        val age = if (rawAge in 5..110) {
            rawAge
        } else {
            val years = try {
                Period.between(user.dateOfBirth, today).years
            } catch (_: Exception) {
                26
            }
            years.coerceIn(5, 110)
        }
        return ProfileContext(
            ageYears = age,
            gender = user.gender,
            heightCm = user.heightCm.coerceIn(90, 240),
            weightKg = user.weightKg.coerceIn(20, 300),
            temperatureUnit = temperatureUnit,
        )
    }

    @JvmStatic
    fun estimatedMaxHeartRate(ageYears: Int): Int {
        // Tanaka et al. regression: 208 - 0.7 * age
        return (208.0 - 0.7 * ageYears.coerceIn(10, 100)).roundToInt()
    }

    @JvmStatic
    fun hrvTypicalRmssdRange(ageYears: Int): IntRange {
        return when {
            ageYears < 25 -> 40..105
            ageYears < 35 -> 30..90
            ageYears < 45 -> 25..75
            ageYears < 55 -> 20..65
            ageYears < 65 -> 16..55
            else -> 12..48
        }
    }

    @JvmStatic
    fun sleepHoursNumericRange(ageYears: Int): Pair<Double, Double> {
        return when {
            ageYears < 13 -> 9.0 to 11.0
            ageYears < 18 -> 8.0 to 10.0
            ageYears < 65 -> 7.0 to 9.0
            else -> 7.0 to 8.0
        }
    }

    @JvmStatic
    fun sleepHoursRange(ageYears: Int): String {
        val (lo, hi) = sleepHoursNumericRange(ageYears)
        return when {
            ageYears < 13 -> "${lo.toInt()}-${hi.toInt()} hrs / night (school-age)"
            ageYears < 18 -> "${lo.toInt()}-${hi.toInt()} hrs / night (teens)"
            ageYears < 65 -> "${lo.toInt()}-${hi.toInt()} hrs / night (adults 18-64)"
            else -> "${lo.toInt()}-${hi.toInt()} hrs / night (adults 65+)"
        }
    }

    @JvmStatic
    fun evaluateStatus(card: RangeCard, reading: Double?): Pair<String, StatusTone> {
        if (reading == null) {
            return "No recent data" to StatusTone.NEUTRAL
        }
        return when {
            reading < card.refMin -> "Below reference" to StatusTone.ATTENTION
            reading > card.refMax -> "Above reference" to StatusTone.ATTENTION
            else -> "In healthy range" to StatusTone.IN_RANGE
        }
    }

    @JvmStatic
    fun buildCards(profile: ProfileContext, focus: MetricTopic = MetricTopic.ALL): List<RangeCard> {
        val maxHr = estimatedMaxHeartRate(profile.ageYears)
        val modLow = (maxHr * 0.50).roundToInt()
        val modHigh = (maxHr * 0.70).roundToInt()

        val hrvRange = hrvTypicalRmssdRange(profile.ageYears)
        val (sleepLo, sleepHi) = sleepHoursNumericRange(profile.ageYears)
        val sleepRange = sleepHoursRange(profile.ageYears)

        val isF = profile.temperatureUnit == TemperatureUnit.FAHRENHEIT
        val tempRange = if (isF) {
            "87.8-97.7 °F (finger skin)"
        } else {
            "31.0-36.5 °C (finger skin)"
        }

        val all = listOf(
            RangeCard(
                topic = MetricTopic.HEART_RATE,
                title = "Heart Rate",
                healthyRange = "60-100 bpm resting · Est. max ~$maxHr bpm (age ${profile.ageYears})",
                guidance = "Moderate exercise zone ~$modLow-$modHigh bpm; well-trained athletes can rest at 40-60 bpm.",
                refMin = 60.0,
                refMax = 100.0,
                scaleMin = 35.0,
                scaleMax = 150.0,
                unit = "bpm",
            ),
            RangeCard(
                topic = MetricTopic.SPO2,
                title = "Blood Oxygen (SpO2)",
                healthyRange = "95%-100%",
                guidance = "90-94% may reflect cold fingers or loose fit; persistent <90% warrants attention.",
                refMin = 95.0,
                refMax = 100.0,
                scaleMin = 84.0,
                scaleMax = 100.0,
                unit = "%",
            ),
            RangeCard(
                topic = MetricTopic.TEMPERATURE,
                title = "Skin Temperature",
                healthyRange = tempRange,
                guidance = "Finger skin temp naturally runs 1-3 °C below oral core temp and shifts with room warmth.",
                refMin = if (isF) 87.8 else 31.0,
                refMax = if (isF) 97.7 else 36.5,
                scaleMin = if (isF) 82.0 else 28.0,
                scaleMax = if (isF) 102.0 else 39.0,
                unit = if (isF) "°F" else "°C",
            ),
            RangeCard(
                topic = MetricTopic.HRV,
                title = "HRV (RMSSD)",
                healthyRange = "${hrvRange.first}-${hrvRange.last} ms (age ${profile.ageYears})",
                guidance = "Higher overnight HRV generally tracks better recovery; compare against your own 7-day trend.",
                refMin = hrvRange.first.toDouble(),
                refMax = hrvRange.last.toDouble(),
                scaleMin = 10.0,
                scaleMax = 120.0,
                unit = "ms",
            ),
            RangeCard(
                topic = MetricTopic.STRESS,
                title = "Stress Index",
                healthyRange = "1-59 relaxed / normal (60+ elevated)",
                guidance = "Short spikes after movement or caffeine are normal; aim for low baseline during rest.",
                refMin = 1.0,
                refMax = 59.0,
                scaleMin = 0.0,
                scaleMax = 99.0,
                unit = "",
            ),
            RangeCard(
                topic = MetricTopic.SLEEP,
                title = "Sleep Duration",
                healthyRange = sleepRange,
                guidance = "Adults typically benefit from ~13-23% deep sleep and ~20-25% REM sleep.",
                refMin = sleepLo,
                refMax = sleepHi,
                scaleMin = 4.0,
                scaleMax = 12.0,
                unit = "h",
            ),
            RangeCard(
                topic = MetricTopic.STEPS,
                title = "Daily Steps",
                healthyRange = "7,000-10,000+ steps / day",
                guidance = "Sustained 7,000-9,000+ daily steps strongly supports cardiovascular health.",
                refMin = 7000.0,
                refMax = 12000.0,
                scaleMin = 0.0,
                scaleMax = 15000.0,
                unit = "steps",
            ),
        )

        return if (focus == MetricTopic.ALL) {
            all
        } else {
            all.filter { it.topic == focus }.ifEmpty { listOf(all.first()) }
        }
    }
}
