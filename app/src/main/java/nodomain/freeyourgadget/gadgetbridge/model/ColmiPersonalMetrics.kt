package nodomain.freeyourgadget.gadgetbridge.model

import kotlin.math.roundToInt

/**
 * Unit conversion and biometric default helpers for user profile ("About You") metrics.
 * Canonical preferences remain metric (cm, kg, m) so wearable packets and DB formulas stay consistent.
 */
object ColmiPersonalMetrics {
    const val PREF_ABOUT_USE_IMPERIAL = "about_you_use_imperial"
    const val CM_PER_INCH = 2.54
    const val LBS_PER_KG = 2.20462262185
    const val METERS_PER_MILE = 1609.344

    data class FeetInches(val feet: Int, val inches: Int)

    @JvmStatic
    fun cmToFeetInches(cm: Int): FeetInches {
        val totalInches = (cm.coerceIn(60, 260) / CM_PER_INCH).roundToInt()
        return FeetInches(feet = totalInches / 12, inches = totalInches % 12)
    }

    @JvmStatic
    fun feetInchesToCm(feet: Int, inches: Int): Int {
        val totalInches = (feet.coerceIn(2, 8) * 12) + inches.coerceIn(0, 11)
        return (totalInches * CM_PER_INCH).roundToInt().coerceIn(60, 260)
    }

    @JvmStatic
    fun kgToLbs(kg: Int): Int = (kg.coerceIn(15, 350) * LBS_PER_KG).roundToInt()

    @JvmStatic
    fun lbsToKg(lbs: Int): Int = (lbs.coerceIn(30, 800) / LBS_PER_KG).roundToInt().coerceIn(15, 350)

    @JvmStatic
    fun cmToInches(cm: Int): Double = cm / CM_PER_INCH

    @JvmStatic
    fun inchesToCm(inches: Double): Int = (inches.coerceIn(10.0, 60.0) * CM_PER_INCH).roundToInt()

    @JvmStatic
    fun metersToMiles(meters: Int): Double = meters / METERS_PER_MILE

    @JvmStatic
    fun milesToMeters(miles: Double): Int = (miles.coerceIn(0.1, 100.0) * METERS_PER_MILE).roundToInt()

    /**
     * Estimates default step length (cm) from height, gender, weight, and age.
     * Uses classic stride-to-height ratio (male 0.415, female 0.413, other 0.414) with a mild
     * age taper above 60 and gentle stature scaling below 16.
     */
    @JvmStatic
    fun estimateDefaultStepLengthCm(
        heightCm: Int,
        weightKg: Int,
        gender: Int,
        ageYears: Int,
    ): Int {
        val safeHeight = heightCm.coerceIn(90, 240)
        val baseRatio = when (gender) {
            ActivityUser.GENDER_MALE -> 0.415
            ActivityUser.GENDER_FEMALE -> 0.413
            else -> 0.414
        }
        val ageFactor = when {
            ageYears in 5..15 -> 0.96
            ageYears > 60 -> (1.0 - ((ageYears - 60).coerceAtMost(25) * 0.003))
            else -> 1.0
        }
        // Very high BMI slightly shortens natural walking stride; keep subtle (+/- 2%)
        val heightM = safeHeight / 100.0
        val bmi = weightKg.coerceIn(25, 280) / (heightM * heightM)
        val bmiFactor = if (bmi > 32.0) 0.97 else 1.0
        return (safeHeight * baseRatio * ageFactor * bmiFactor).roundToInt().coerceIn(35, 120)
    }
}
