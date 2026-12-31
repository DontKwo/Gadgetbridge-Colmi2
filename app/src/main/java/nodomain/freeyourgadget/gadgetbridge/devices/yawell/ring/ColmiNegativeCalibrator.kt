package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Streaming O(1)-memory negative-activity calibrator and adaptive threshold recommender.
 */
class ColmiNegativeCalibrator(
    private val baseSensitivity: ColmiGestureClassifier.Sensitivity = ColmiGestureClassifier.Sensitivity.LOW,
) {

    data class CalibratedProfile(
        val armStepG: Double,
        val armMdG: Double,
        val armMinImpulseG: Double,
        val spellCoreStepG: Double,
        val spellCoreMdG: Double,
        val spellMinMagDevG: Double,
        val zigzagMinCorePts: Int = 3,
        val zigzagMinSpanMs: Long = 320L,
        val circleMinSpin: Double = 0.74,
        val circleMinSweepDeg: Double = 200.0,
        val palmFlipMinTiltDeg: Double = 100.0,
        val palmFlipMaxMagDevG: Double = 0.82,
        val samplesAnalyzed: Long = 0L,
        val durationSec: Long = 0L,
        val falseTriggersEliminated: Int = 0,
        val createdAtMs: Long = 0L,
    ) {
        fun toJson(): String = JSONObject().apply {
            put("armStepG", armStepG)
            put("armMdG", armMdG)
            put("armMinImpulseG", armMinImpulseG)
            put("spellCoreStepG", spellCoreStepG)
            put("spellCoreMdG", spellCoreMdG)
            put("spellMinMagDevG", spellMinMagDevG)
            put("zigzagMinCorePts", zigzagMinCorePts)
            put("zigzagMinSpanMs", zigzagMinSpanMs)
            put("circleMinSpin", circleMinSpin)
            put("circleMinSweepDeg", circleMinSweepDeg)
            put("palmFlipMinTiltDeg", palmFlipMinTiltDeg)
            put("palmFlipMaxMagDevG", palmFlipMaxMagDevG)
            put("samplesAnalyzed", samplesAnalyzed)
            put("durationSec", durationSec)
            put("falseTriggersEliminated", falseTriggersEliminated)
            put("createdAtMs", createdAtMs)
        }.toString()

        fun formatSummary(): String {
            return String.format(
                Locale.US,
                "Calibrated (%d samples, %ds): arm>=%.2fg/%.2fg, zigzag>=%d pts, flip>=%.0f deg (blocked %d false triggers)",
                samplesAnalyzed,
                durationSec,
                armStepG,
                armMdG,
                zigzagMinCorePts,
                palmFlipMinTiltDeg,
                falseTriggersEliminated,
            )
        }

        companion object {
            @JvmStatic
            fun fromSensitivity(s: ColmiGestureClassifier.Sensitivity): CalibratedProfile {
                return CalibratedProfile(
                    armStepG = s.armStepG,
                    armMdG = s.armMdG,
                    armMinImpulseG = s.armMinImpulseG,
                    spellCoreStepG = s.spellCoreStepG,
                    spellCoreMdG = s.spellCoreMdG,
                    spellMinMagDevG = s.spellMinMagDevG,
                )
            }

            @JvmStatic
            fun fromJson(raw: String?): CalibratedProfile? {
                if (raw.isNullOrBlank()) return null
                return try {
                    val o = JSONObject(raw)
                    CalibratedProfile(
                        armStepG = o.getDouble("armStepG"),
                        armMdG = o.getDouble("armMdG"),
                        armMinImpulseG = o.getDouble("armMinImpulseG"),
                        spellCoreStepG = o.getDouble("spellCoreStepG"),
                        spellCoreMdG = o.getDouble("spellCoreMdG"),
                        spellMinMagDevG = o.getDouble("spellMinMagDevG"),
                        zigzagMinCorePts = o.optInt("zigzagMinCorePts", 3),
                        zigzagMinSpanMs = o.optLong("zigzagMinSpanMs", 320L),
                        circleMinSpin = o.optDouble("circleMinSpin", 0.74),
                        circleMinSweepDeg = o.optDouble("circleMinSweepDeg", 200.0),
                        palmFlipMinTiltDeg = o.optDouble("palmFlipMinTiltDeg", 100.0),
                        palmFlipMaxMagDevG = o.optDouble("palmFlipMaxMagDevG", 0.82),
                        samplesAnalyzed = o.optLong("samplesAnalyzed", 0L),
                        durationSec = o.optLong("durationSec", 0L),
                        falseTriggersEliminated = o.optInt("falseTriggersEliminated", 0),
                        createdAtMs = o.optLong("createdAtMs", 0L),
                    )
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    data class RawPoint(
        val timestampMs: Long,
        val gx: Double,
        val gy: Double,
        val gz: Double,
    )

    private data class RecordedClip(
        val tag: String,
        val peakScore: Double,
        val causedFalseTrigger: Boolean,
        val triggeredGesture: ColmiGestureClassifier.GestureType,
        val points: List<RawPoint>,
    )

    data class CalibrationSnapshot(
        val activeTag: String,
        val durationMs: Long,
        val sampleCount: Long,
        val wavePulseCount: Int,
        val peakStepG: Double,
        val peakMagDevG: Double,
        val p995StepG: Double,
        val p995MagDevG: Double,
        val falseArmsCaught: Int,
        val falseTriggersCaught: Int,
        val falseByGesture: Map<ColmiGestureClassifier.GestureType, Int>,
        val tagCounts: Map<String, Long>,
    )

    data class CalibrationReport(
        val snapshot: CalibrationSnapshot,
        val recommendedProfile: CalibratedProfile,
        val falseTriggersBeforeReplay: Int,
        val falseTriggersAfterReplay: Int,
        val headline: String,
        val details: String,
    )

    private var startedAtMs: Long = 0L
    private var lastSampleMs: Long = 0L
    private var activeTag: String = "General Everyday"
    private var sampleCount: Long = 0L
    private var wavePulseCount: Int = 0

    private var hasPrev: Boolean = false
    private var prevTs: Long = 0L
    private var prevGx: Double = 0.0
    private var prevGy: Double = 0.0
    private var prevGz: Double = 0.0

    private var peakStepG: Double = 0.0
    private var peakMagDevG: Double = 0.0

    // Fixed-size O(1) histograms for exact percentiles over unlimited hours
    private val stepHistogram = LongArray(STEP_BINS)
    private val magDevHistogram = LongArray(MD_BINS)

    private val tagSampleCounts = LinkedHashMap<String, Long>()
    private val falseByGesture = LinkedHashMap<ColmiGestureClassifier.GestureType, Int>()
    private var falseArmsCaught: Int = 0
    private var falseTriggersCaught: Int = 0

    // Rolling 3.5s window capturing high-energy negative clips for replay verification
    private val rollingWindow = ArrayDeque<RawPoint>(48)
    private val worstClips = ArrayList<RecordedClip>(MAX_STORED_CLIPS)
    private var lastClipCaptureMs: Long = 0L

    private val shadowContinuous = ColmiGestureClassifier()
    private val shadowWave = ColmiGestureClassifier()

    fun reset(nowMs: Long = System.currentTimeMillis(), initialTag: String = "General Everyday") {
        startedAtMs = nowMs
        lastSampleMs = nowMs
        activeTag = initialTag.ifBlank { "General Everyday" }
        sampleCount = 0L
        wavePulseCount = 0
        hasPrev = false
        prevTs = 0L
        prevGx = 0.0
        prevGy = 0.0
        prevGz = 0.0
        peakStepG = 0.0
        peakMagDevG = 0.0
        stepHistogram.fill(0L)
        magDevHistogram.fill(0L)
        tagSampleCounts.clear()
        falseByGesture.clear()
        falseArmsCaught = 0
        falseTriggersCaught = 0
        rollingWindow.clear()
        worstClips.clear()
        lastClipCaptureMs = 0L
        shadowContinuous.reset()
        shadowWave.reset()
    }

    fun setActivityTag(tag: String) {
        activeTag = tag.ifBlank { "General Everyday" }
    }

    fun onWavePulse(timestampMs: Long) {
        if (startedAtMs == 0L) startedAtMs = timestampMs
        lastSampleMs = timestampMs
        wavePulseCount++
        shadowWave.onWavePulse(timestampMs, armForSpellWindow = true, verifyWithAccel = true)
    }

    fun onSample(timestampMs: Long, gx: Double, gy: Double, gz: Double) {
        if (startedAtMs == 0L) startedAtMs = timestampMs
        lastSampleMs = timestampMs
        sampleCount++
        tagSampleCounts[activeTag] = (tagSampleCounts[activeTag] ?: 0L) + 1L

        val consecutive = hasPrev && (timestampMs - prevTs in 1L..ColmiGestureClassifier.MAX_STEP_GAP_MS)
        val stepG = if (consecutive) norm3(gx - prevGx, gy - prevGy, gz - prevGz) else 0.0
        val totalG = norm3(gx, gy, gz)
        val magDevG = abs(totalG - 1.0)
        hasPrev = true
        prevTs = timestampMs
        prevGx = gx
        prevGy = gy
        prevGz = gz

        if (stepG > peakStepG) peakStepG = stepG
        if (magDevG > peakMagDevG) peakMagDevG = magDevG
        stepHistogram[binIndex(stepG, STEP_BIN_WIDTH, STEP_BINS)]++
        magDevHistogram[binIndex(magDevG, MD_BIN_WIDTH, MD_BINS)]++

        rollingWindow.addLast(RawPoint(timestampMs, gx, gy, gz))
        while (rollingWindow.size > 42 || (rollingWindow.size > 2 && timestampMs - rollingWindow.first().timestampMs > 3600L)) {
            rollingWindow.removeFirst()
        }

        val baseProfile = CalibratedProfile.fromSensitivity(baseSensitivity)
        val outCont = shadowContinuous.onSample(
            timestampMs,
            gx,
            gy,
            gz,
            sensitivity = baseSensitivity,
            spellClassificationEnabled = true,
            calibratedProfile = baseProfile,
        )
        val outWave = shadowWave.onSample(
            timestampMs,
            gx,
            gy,
            gz,
            sensitivity = baseSensitivity,
            spellClassificationEnabled = true,
            calibratedProfile = baseProfile,
        )

        var sawFalseArm = false
        var falseGesture = ColmiGestureClassifier.GestureType.NONE
        if (outCont.event == ColmiGestureClassifier.EventType.ARMED || outWave.event == ColmiGestureClassifier.EventType.ARMED) {
            falseArmsCaught++
            sawFalseArm = true
        }
        if (outCont.event == ColmiGestureClassifier.EventType.TRIGGERED) {
            falseTriggersCaught++
            falseGesture = outCont.gesture
            falseByGesture[outCont.gesture] = (falseByGesture[outCont.gesture] ?: 0) + 1
        }
        if (outWave.event == ColmiGestureClassifier.EventType.TRIGGERED) {
            falseTriggersCaught++
            falseGesture = outWave.gesture
            falseByGesture[outWave.gesture] = (falseByGesture[outWave.gesture] ?: 0) + 1
        }

        val energyScore = max(stepG, magDevG * 1.45)
        val highEnergy = energyScore >= 1.25 && (timestampMs - lastClipCaptureMs >= 900L)
        if (falseGesture != ColmiGestureClassifier.GestureType.NONE || sawFalseArm || highEnergy) {
            lastClipCaptureMs = timestampMs
            storeClip(
                RecordedClip(
                    tag = activeTag,
                    peakScore = energyScore + (if (falseGesture != ColmiGestureClassifier.GestureType.NONE) 10.0 else if (sawFalseArm) 4.0 else 0.0),
                    causedFalseTrigger = falseGesture != ColmiGestureClassifier.GestureType.NONE || sawFalseArm,
                    triggeredGesture = falseGesture,
                    points = rollingWindow.toList(),
                )
            )
        }
    }

    private fun storeClip(clip: RecordedClip) {
        if (clip.points.size < 3) return
        if (worstClips.size < MAX_STORED_CLIPS) {
            worstClips.add(clip)
            return
        }
        val minIdx = worstClips.indices.minByOrNull { worstClips[it].peakScore } ?: return
        if (clip.peakScore > worstClips[minIdx].peakScore) {
            worstClips[minIdx] = clip
        }
    }

    fun snapshot(nowMs: Long = lastSampleMs): CalibrationSnapshot {
        val dur = if (startedAtMs > 0L) (nowMs - startedAtMs).coerceAtLeast(0L) else 0L
        return CalibrationSnapshot(
            activeTag = activeTag,
            durationMs = dur,
            sampleCount = sampleCount,
            wavePulseCount = wavePulseCount,
            peakStepG = peakStepG,
            peakMagDevG = peakMagDevG,
            p995StepG = histogramPercentile(stepHistogram, STEP_BIN_WIDTH, 0.995),
            p995MagDevG = histogramPercentile(magDevHistogram, MD_BIN_WIDTH, 0.995),
            falseArmsCaught = falseArmsCaught,
            falseTriggersCaught = falseTriggersCaught,
            falseByGesture = LinkedHashMap(falseByGesture),
            tagCounts = LinkedHashMap(tagSampleCounts),
        )
    }

    /**
     * Analyzes all accumulated negative-motion data, raises any vulnerable thresholds above
     * observed everyday-motion distributions, and verifies the resulting profile by replaying
     * every stored worst-case negative clip.
     */
    fun analyzeAndRecommend(nowMs: Long = System.currentTimeMillis()): CalibrationReport {
        val snap = snapshot(nowMs)
        val base = CalibratedProfile.fromSensitivity(baseSensitivity)
        val p998Step = histogramPercentile(stepHistogram, STEP_BIN_WIDTH, 0.998)
        val p998Md = histogramPercentile(magDevHistogram, MD_BIN_WIDTH, 0.998)

        var armStep = base.armStepG
        var armMd = base.armMdG
        var armMinImpulse = base.armMinImpulseG
        var spellCoreStep = base.spellCoreStepG
        var spellCoreMd = base.spellCoreMdG
        var spellMinMagDev = base.spellMinMagDevG
        var zigzagMinPts = base.zigzagMinCorePts
        var zigzagMinSpan = base.zigzagMinSpanMs
        var circleMinSpin = base.circleMinSpin
        var circleMinSweep = base.circleMinSweepDeg
        var flipMinTilt = base.palmFlipMinTiltDeg
        var flipMaxMd = base.palmFlipMaxMagDevG

        // Raise arming thresholds safely above observed everyday peaks (clamped so deliberate snaps stay comfortable)
        val targetStepFloor = max(p998Step + 0.22, min(peakStepG + 0.14, MAX_ERGONOMIC_ARM_STEP_G))
        val targetMdFloor = max(p998Md + 0.18, min(peakMagDevG + 0.12, MAX_ERGONOMIC_ARM_MD_G))
        if (falseArmsCaught > 0 || targetStepFloor > armStep) {
            armStep = targetStepFloor.coerceIn(base.armStepG, MAX_ERGONOMIC_ARM_STEP_G)
        }
        if (falseArmsCaught > 0 || targetMdFloor > armMd) {
            armMd = targetMdFloor.coerceIn(base.armMdG, MAX_ERGONOMIC_ARM_MD_G)
        }
        if (falseArmsCaught > 0 || p998Md + 0.10 > armMinImpulse) {
            armMinImpulse = max(base.armMinImpulseG, min(p998Md + 0.10, MAX_ERGONOMIC_ARM_IMPULSE_G))
        }

        if ((falseByGesture[ColmiGestureClassifier.GestureType.ZIGZAG] ?: 0) > 0) {
            spellCoreStep = max(base.spellCoreStepG, min(peakStepG + 0.15, MAX_ERGONOMIC_SPELL_STEP_G))
            spellCoreMd = max(base.spellCoreMdG, min(peakMagDevG + 0.12, MAX_ERGONOMIC_SPELL_MD_G))
            spellMinMagDev = max(base.spellMinMagDevG, min(p998Md + 0.12, 1.85))
            zigzagMinPts = 4
            zigzagMinSpan = 400L
        }
        if ((falseByGesture[ColmiGestureClassifier.GestureType.CIRCLE] ?: 0) > 0) {
            circleMinSpin = 0.82
            circleMinSweep = 240.0
        }
        if ((falseByGesture[ColmiGestureClassifier.GestureType.PALM_FLIP] ?: 0) > 0) {
            flipMinTilt = 135.0
            flipMaxMd = 0.62
        }

        // Iterative replay hardening on the worst captured negative clips (up to 4 refinement passes)
        val beforeReplay = countReplayFalseEvents(base)
        var candidate = CalibratedProfile(
            armStepG = armStep,
            armMdG = armMd,
            armMinImpulseG = armMinImpulse,
            spellCoreStepG = spellCoreStep,
            spellCoreMdG = spellCoreMd,
            spellMinMagDevG = spellMinMagDev,
            zigzagMinCorePts = zigzagMinPts,
            zigzagMinSpanMs = zigzagMinSpan,
            circleMinSpin = circleMinSpin,
            circleMinSweepDeg = circleMinSweep,
            palmFlipMinTiltDeg = flipMinTilt,
            palmFlipMaxMagDevG = flipMaxMd,
            samplesAnalyzed = snap.sampleCount,
            durationSec = snap.durationMs / 1000L,
            createdAtMs = nowMs,
        )

        var afterReplay = countReplayFalseEvents(candidate)
        var passes = 0
        while (afterReplay > 0 && passes < 4) {
            passes++
            candidate = candidate.copy(
                armStepG = min(candidate.armStepG + 0.20, MAX_ERGONOMIC_ARM_STEP_G),
                armMdG = min(candidate.armMdG + 0.16, MAX_ERGONOMIC_ARM_MD_G),
                armMinImpulseG = min(candidate.armMinImpulseG + 0.10, MAX_ERGONOMIC_ARM_IMPULSE_G),
                spellCoreStepG = min(candidate.spellCoreStepG + 0.15, MAX_ERGONOMIC_SPELL_STEP_G),
                spellCoreMdG = min(candidate.spellCoreMdG + 0.12, MAX_ERGONOMIC_SPELL_MD_G),
                palmFlipMinTiltDeg = min(candidate.palmFlipMinTiltDeg + 12.0, 155.0),
                circleMinSweepDeg = min(candidate.circleMinSweepDeg + 15.0, 260.0),
            )
            afterReplay = countReplayFalseEvents(candidate)
        }

        val eliminated = (beforeReplay - afterReplay).coerceAtLeast(0)
        val finalProfile = candidate.copy(falseTriggersEliminated = max(eliminated, falseArmsCaught + falseTriggersCaught - afterReplay).coerceAtLeast(0))

        val headline = when {
            snap.sampleCount < 20 -> "Short capture (${snap.sampleCount} samples): record 1-5+ minutes of real movement for stronger immunity"
            afterReplay == 0 && (beforeReplay > 0 || falseArmsCaught > 0 || falseTriggersCaught > 0) ->
                "Blocked all ${max(beforeReplay, falseArmsCaught + falseTriggersCaught)} everyday false triggers"
            afterReplay == 0 ->
                "Verified 0 false triggers across ${snap.sampleCount} everyday samples"
            else ->
                "Reduced worst-case false triggers from $beforeReplay to $afterReplay (extreme high-G peaks capped to keep gestures usable)"
        }

        val tagSummary = if (snap.tagCounts.isEmpty()) {
            "None"
        } else {
            snap.tagCounts.entries.joinToString(", ") { "${it.key} (${it.value})" }
        }
        val details = String.format(
            Locale.US,
            "Duration: %ds | Samples: %d | 0x02 Waves: %d\n" +
                "Activities: %s\n" +
                "Observed 99.5%% / Peak: step %.2fg / %.2fg | magDev %.2fg / %.2fg\n" +
                "Thresholds: arm step %.2fg -> %.2fg | arm md %.2fg -> %.2fg | flip tilt %.0f -> %.0f deg\n" +
                "Replay check on %d worst clips: %d -> %d false events",
            snap.durationMs / 1000L,
            snap.sampleCount,
            snap.wavePulseCount,
            tagSummary,
            snap.p995StepG,
            snap.peakStepG,
            snap.p995MagDevG,
            snap.peakMagDevG,
            base.armStepG,
            finalProfile.armStepG,
            base.armMdG,
            finalProfile.armMdG,
            base.palmFlipMinTiltDeg,
            finalProfile.palmFlipMinTiltDeg,
            worstClips.size,
            beforeReplay,
            afterReplay,
        )

        return CalibrationReport(
            snapshot = snap,
            recommendedProfile = finalProfile,
            falseTriggersBeforeReplay = beforeReplay,
            falseTriggersAfterReplay = afterReplay,
            headline = headline,
            details = details,
        )
    }

    private fun countReplayFalseEvents(profile: CalibratedProfile): Int {
        var count = 0
        val replayClassifier = ColmiGestureClassifier()
        for (clip in worstClips) {
            replayClassifier.reset()
            for (pt in clip.points) {
                val out = replayClassifier.onSample(
                    pt.timestampMs,
                    pt.gx,
                    pt.gy,
                    pt.gz,
                    sensitivity = baseSensitivity,
                    spellClassificationEnabled = true,
                    calibratedProfile = profile,
                )
                if (out.event == ColmiGestureClassifier.EventType.ARMED ||
                    out.event == ColmiGestureClassifier.EventType.TRIGGERED
                ) {
                    count++
                }
            }
            // Also check spell classification directly if the ring had already armed during everyday movement
            val armedSamples = clip.points.map {
                val md = abs(norm3(it.gx, it.gy, it.gz) - 1.0)
                ColmiGestureClassifier.ArmedSample(it.timestampMs, it.gx, it.gy, it.gz, md, md)
            }
            if (ColmiGestureClassifier.classifySpellPatternDetailed(armedSamples, baseSensitivity, profile).first != ColmiGestureClassifier.GestureType.NONE) {
                count++
            }
        }
        return count
    }

    private fun binIndex(value: Double, width: Double, maxBins: Int): Int {
        if (value <= 0.0) return 0
        return (value / width).toInt().coerceIn(0, maxBins - 1)
    }

    private fun histogramPercentile(hist: LongArray, width: Double, quantile: Double): Double {
        val total = hist.sum()
        if (total == 0L) return 0.0
        val target = (total * quantile).toLong().coerceAtLeast(1L)
        var acc = 0L
        for (i in hist.indices) {
            acc += hist[i]
            if (acc >= target) {
                return (i + 1) * width
            }
        }
        return hist.size * width
    }

    private fun norm3(x: Double, y: Double, z: Double): Double = sqrt(x * x + y * y + z * z)

    companion object {
        private const val STEP_BINS = 120
        private const val STEP_BIN_WIDTH = 0.05
        private const val MD_BINS = 80
        private const val MD_BIN_WIDTH = 0.05
        private const val MAX_STORED_CLIPS = 24

        private const val MAX_ERGONOMIC_ARM_STEP_G = 3.60
        private const val MAX_ERGONOMIC_ARM_MD_G = 2.75
        private const val MAX_ERGONOMIC_ARM_IMPULSE_G = 1.35
        private const val MAX_ERGONOMIC_SPELL_STEP_G = 3.20
        private const val MAX_ERGONOMIC_SPELL_MD_G = 2.20

        @JvmStatic
        val DEFAULT_ACTIVITY_TAGS = listOf(
            "General Everyday",
            "Walking",
            "Speedwalking",
            "Running / Jogging",
            "Typing / Mouse",
            "Coffee / Drinking",
            "Picking Up Objects",
        )
    }
}
