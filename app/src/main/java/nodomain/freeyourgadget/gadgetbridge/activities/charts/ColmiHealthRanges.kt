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

    data class RangeCard(
        val topic: MetricTopic,
        val title: String,
        val healthyRange: String,
        val guidance: String,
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
            "heartrate", "activity", "livestats" -> MetricTopic.HEART_RATE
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
    fun sleepHoursRange(ageYears: Int): String {
        return when {
            ageYears < 13 -> "9–11 hours / night (school-age)"
            ageYears < 18 -> "8–10 hours / night (teens)"
            ageYears < 65 -> "7–9 hours / night (adults 18–64)"
            else -> "7–8 hours / night (adults 65+)"
        }
    }

    @JvmStatic
    fun buildCards(profile: ProfileContext, focus: MetricTopic = MetricTopic.ALL): List<RangeCard> {
        val maxHr = estimatedMaxHeartRate(profile.ageYears)
        val modLow = (maxHr * 0.50).roundToInt()
        val modHigh = (maxHr * 0.70).roundToInt()
        val vigHigh = (maxHr * 0.85).roundToInt()

        val hrvRange = hrvTypicalRmssdRange(profile.ageYears)
        val sleepRange = sleepHoursRange(profile.ageYears)

        val tempRange = if (profile.temperatureUnit == TemperatureUnit.FAHRENHEIT) {
            "Peripheral finger skin: ~87.8–97.7 °F (oral core: ~97.0–99.0 °F)"
        } else {
            "Peripheral finger skin: ~31.0–36.5 °C (oral core: ~36.1–37.2 °C)"
        }

        val heightM = profile.heightCm / 100.0
        val bmi = if (heightM > 0.0) profile.weightKg / (heightM * heightM) else 0.0
        val bmiNote = String.format(
            Locale.ROOT,
            "Profile %d yr, %d cm, %d kg (ref BMI %.1f).",
            profile.ageYears,
            profile.heightCm,
            profile.weightKg,
            bmi,
        )

        val all = listOf(
            RangeCard(
                MetricTopic.HEART_RATE,
                "Heart Rate (Age ${profile.ageYears})",
                "Resting: 60–100 bpm (fit athletes: 40–60 bpm) | Est. Max: ~$maxHr bpm",
                "Moderate zone (~50–70%): $modLow–$modHigh bpm. Vigorous (~70–85%): $modHigh–$vigHigh bpm. " +
                    "Sleeping HR normally drops 10–20% below daytime resting values.",
            ),
            RangeCard(
                MetricTopic.SPO2,
                "Blood Oxygen (SpO2)",
                "Typical healthy range: 95%–100%",
                "Readings of 90%–94% warrant re-measuring warm and still; persistent <90% can indicate hypoxemia or " +
                    "loose fit/cold fingers on optical finger sensors. High altitude lowers baseline slightly.",
            ),
            RangeCard(
                MetricTopic.TEMPERATURE,
                "Skin Temperature",
                tempRange,
                "Ring sensors measure peripheral finger skin temperature, not internal core fever. Skin temp naturally " +
                    "fluctuates +/- 1–2 °C across room temperature, blankets, sleep, and activity—watch your personal overnight trend.",
            ),
            RangeCard(
                MetricTopic.HRV,
                "Heart Rate Variability (HRV / RMSSD, Age ${profile.ageYears})",
                "Typical peer range: ${hrvRange.first}–${hrvRange.last} ms",
                "HRV declines naturally with age and varies widely between individuals. Sustained drops below your " +
                    "7–14 day average often reflect heavy exercise, poor sleep, alcohol, or illness stress.",
            ),
            RangeCard(
                MetricTopic.STRESS,
                "Stress Index (Ring Scale 1–99)",
                "Relaxed: 1–29 | Normal: 30–59 | Elevated: 60–79 | High: 80–99",
                "Derived from autonomic HR/HRV balance while at rest. Brief spikes after exertion or caffeine are normal; " +
                    "look at resting recovery periods.",
            ),
            RangeCard(
                MetricTopic.SLEEP,
                "Sleep Duration (Age ${profile.ageYears})",
                sleepRange,
                "Typical adult sleep architecture: ~13–23% Deep, ~45–55% Light, ~20–25% REM. Consumer ring staging is " +
                    "an estimate based on movement and heart rate.",
            ),
            RangeCard(
                MetricTopic.STEPS,
                "Daily Activity & Steps",
                "General adult target: 7,000–10,000+ steps/day",
                "$bmiNote Large cohort studies link 7,000–9,000 daily steps with strong cardiovascular benefit; " +
                    "30+ minutes of moderate intensity adds vigorous-zone heart benefit.",
            ),
        )

        return if (focus == MetricTopic.ALL) {
            all
        } else {
            val prioritized = all.filter { it.topic == focus } + all.filter { it.topic != focus }
            prioritized
        }
    }
}
