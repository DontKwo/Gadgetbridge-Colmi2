package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Walking-immune gesture and 3D rotation-invariant spell classifier for COLMI Ring 2.
 */
class ColmiGestureClassifier {

    enum class Sensitivity(
        val prefValue: String,
        val dynamicGThreshold: Double,
        val armStepG: Double,
        val armMdG: Double,
        val spellCoreStepG: Double,
        val spellCoreMdG: Double,
        val spellMinMagDevG: Double,
        val armMinImpulseG: Double,
    ) {
        LOW("low", 1.32, 2.25, 1.65, 2.00, 1.15, 1.05, 0.70),
        MEDIUM("medium", 1.15, 2.00, 1.45, 1.80, 1.00, 0.90, 0.60),
        HIGH("high", 0.85, 1.80, 1.25, 1.55, 0.85, 0.75, 0.50);

        companion object {
            @JvmStatic
            fun fromPref(raw: String?): Sensitivity {
                return entries.firstOrNull { it.prefValue == raw } ?: LOW
            }
        }
    }

    enum class GestureType(val label: String) {
        NONE("None"),
        WAVE_OR_FLICK("Quick Wave / Flick"),
        CIRCLE("Circle (Orbit Spell)"),
        ZIGZAG("Lightning Shake (Zig-Zag)"),
        PALM_FLIP("Palm Flip (Twist)"),
    }

    data class SignalSample(
        val totalG: Double,
        val magDeviationG: Double,
        val dynamicG: Double,
    )

    data class ArmedSample(
        val timestampMs: Long,
        val gx: Double,
        val gy: Double,
        val gz: Double,
        val dynamicG: Double,
        val magDevG: Double = abs(sqrt(gx * gx + gy * gy + gz * gz) - 1.0),
    )

    enum class State {
        IDLE,
        VERIFYING,
        ARMED,
        COOLDOWN,
    }

    enum class EventType {
        NONE,
        VERIFY_STARTED,
        ARMED,
        TRIGGERED,
        DISARMED_TIMEOUT,
    }

    data class Output(
        val event: EventType,
        val state: State,
        val dynamicG: Double,
        val totalG: Double,
        val gesture: GestureType = GestureType.NONE,
        val debugSummary: String = "",
    )

    var state: State = State.IDLE
        private set

    private var verifyStartedMs: Long = 0L
    private var verifyArmForSpells: Boolean = false
    private var firstArmPeakMs: Long = 0L
    private var lastPeakMs: Long = 0L
    private var armedAtMs: Long = 0L
    private var armedReadyForBaseline: Boolean = false
    private var armedCalmCount: Int = 0
    private var cooldownUntilMs: Long = 0L
    private var hasPrevSample: Boolean = false
    private var prevTimestampMs: Long = 0L
    private var prevGx: Double = 0.0
    private var prevGy: Double = 0.0
    private var prevGz: Double = 0.0

    private val armedCapture = ArrayList<ArmedSample>(48)
    private var armedMotionStartedMs: Long = 0L
    private var armedLastActiveMs: Long = 0L
    private var armedStartGx: Double = 0.0
    private var armedStartGy: Double = 0.0
    private var armedStartGz: Double = 0.0
    private var hasArmedStartPosture: Boolean = false

    fun reset() {
        state = State.IDLE
        verifyStartedMs = 0L
        verifyArmForSpells = false
        firstArmPeakMs = 0L
        lastPeakMs = 0L
        armedAtMs = 0L
        armedReadyForBaseline = false
        armedCalmCount = 0
        cooldownUntilMs = 0L
        hasPrevSample = false
        prevTimestampMs = 0L
        prevGx = 0.0
        prevGy = 0.0
        prevGz = 0.0
        clearArmedCapture()
    }

    private fun clearArmedCapture() {
        armedCapture.clear()
        armedMotionStartedMs = 0L
        armedLastActiveMs = 0L
        armedStartGx = 0.0
        armedStartGy = 0.0
        armedStartGz = 0.0
        hasArmedStartPosture = false
    }

    @JvmOverloads
    fun pollTimeout(
        timestampMs: Long,
        armWindowMs: Long = DEFAULT_ARM_WINDOW_MS,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        sensitivity: Sensitivity = Sensitivity.LOW,
        allowSpellCompletionOnTimeout: Boolean = false,
        calibratedProfile: ColmiNegativeCalibrator.CalibratedProfile? = null,
    ): Output {
        if (state == State.COOLDOWN && timestampMs >= cooldownUntilMs) {
            state = State.IDLE
            firstArmPeakMs = 0L
            return Output(EventType.NONE, state, 0.0, 1.0, GestureType.NONE)
        }
        if (state == State.VERIFYING && timestampMs - verifyStartedMs > VERIFY_WINDOW_MS) {
            state = State.IDLE
            verifyArmForSpells = false
            firstArmPeakMs = 0L
            clearArmedCapture()
            return Output(EventType.DISARMED_TIMEOUT, state, 0.0, 1.0, GestureType.NONE, "verify_timeout")
        }
        if (state == State.ARMED && timestampMs - armedAtMs > armWindowMs) {
            if (allowSpellCompletionOnTimeout && armedMotionStartedMs > 0L && armedCapture.size >= 3) {
                val (detected, dbg) = classifySpellPatternDetailed(armedCapture, sensitivity, calibratedProfile)
                if (detected != GestureType.NONE) {
                    return finishTrigger(
                        timestampMs,
                        cooldownMs,
                        detected,
                        armedCapture.maxOfOrNull { it.dynamicG } ?: 1.0,
                        1.0,
                        dbg,
                    )
                }
            }
            state = State.IDLE
            firstArmPeakMs = 0L
            clearArmedCapture()
            return Output(EventType.DISARMED_TIMEOUT, state, 0.0, 1.0, GestureType.NONE, "arm_timeout")
        }
        return Output(EventType.NONE, state, 0.0, 1.0, GestureType.NONE)
    }

    @JvmOverloads
    fun onSample(
        timestampMs: Long,
        gx: Double,
        gy: Double,
        gz: Double,
        sensitivity: Sensitivity = Sensitivity.LOW,
        armWindowMs: Long = DEFAULT_ARM_WINDOW_MS,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        spellClassificationEnabled: Boolean = false,
        calibratedProfile: ColmiNegativeCalibrator.CalibratedProfile? = null,
    ): Output {
        val profile = calibratedProfile ?: ColmiNegativeCalibrator.CalibratedProfile.fromSensitivity(sensitivity)
        val consecutive = hasPrevSample && (timestampMs - prevTimestampMs in 1L..MAX_STEP_GAP_MS)
        val signal = computeSignal(gx, gy, gz, prevGx, prevGy, prevGz, consecutive)
        val stepG = if (consecutive) norm3(gx - prevGx, gy - prevGy, gz - prevGz) else 0.0
        hasPrevSample = true
        prevTimestampMs = timestampMs
        prevGx = gx
        prevGy = gy
        prevGz = gz

        val totalG = signal.totalG
        val dynamicG = signal.dynamicG
        val isArmSnap = (stepG >= profile.armStepG && signal.magDeviationG >= profile.armMinImpulseG) ||
            signal.magDeviationG >= profile.armMdG
        val isPeak = isArmSnap && (lastPeakMs == 0L || timestampMs - lastPeakMs >= PEAK_DEBOUNCE_MS)

        if (state == State.COOLDOWN) {
            if (timestampMs >= cooldownUntilMs) {
                state = State.IDLE
                firstArmPeakMs = 0L
            } else {
                if (isPeak) {
                    lastPeakMs = timestampMs
                }
                return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
            }
        }

        if (state == State.VERIFYING) {
            if (timestampMs - verifyStartedMs > VERIFY_WINDOW_MS) {
                state = State.IDLE
                verifyArmForSpells = false
                clearArmedCapture()
                return Output(EventType.DISARMED_TIMEOUT, state, dynamicG, totalG, GestureType.NONE, "verify_timeout")
            }
            if (!isArmSnap) {
                return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
            }
            lastPeakMs = timestampMs
            return if (verifyArmForSpells) {
                clearArmedCapture()
                armedAtMs = timestampMs
                armedReadyForBaseline = false
                armedCalmCount = 0
                state = State.ARMED
                val dbg = String.format(Locale.US, "arm step=%.2fg md=%.2fg", stepG, signal.magDeviationG)
                Output(EventType.ARMED, state, maxOf(dynamicG, stepG), totalG, GestureType.NONE, dbg)
            } else {
                val dbg = String.format(Locale.US, "wave_verify step=%.2fg md=%.2fg", stepG, signal.magDeviationG)
                finishTrigger(timestampMs, cooldownMs, GestureType.WAVE_OR_FLICK, maxOf(dynamicG, stepG), totalG, dbg)
            }
        }

        if (state == State.ARMED) {
            if (timestampMs - armedAtMs > armWindowMs) {
                state = State.IDLE
                firstArmPeakMs = 0L
                clearArmedCapture()
                return Output(EventType.DISARMED_TIMEOUT, state, dynamicG, totalG, GestureType.NONE, "arm_timeout")
            }

            if (spellClassificationEnabled) {
                return handleArmedSpellSample(
                    timestampMs,
                    gx,
                    gy,
                    gz,
                    signal.magDeviationG,
                    stepG,
                    dynamicG,
                    totalG,
                    sensitivity,
                    cooldownMs,
                    profile,
                )
            }

            if (!isPeak || timestampMs - armedAtMs < ARM_SETTLE_MS) {
                return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
            }
            lastPeakMs = timestampMs
            val dbg = String.format(Locale.US, "flick step=%.2fg md=%.2fg", stepG, signal.magDeviationG)
            return finishTrigger(timestampMs, cooldownMs, GestureType.WAVE_OR_FLICK, maxOf(dynamicG, stepG), totalG, dbg)
        }

        if (!isPeak) {
            return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
        }

        lastPeakMs = timestampMs
        val event = processIdlePeak(timestampMs, requirePairToArm = true)
        val dbg = if (event == EventType.ARMED) {
            String.format(Locale.US, "accel_arm step=%.2fg md=%.2fg", stepG, signal.magDeviationG)
        } else {
            ""
        }
        return Output(event, state, maxOf(dynamicG, stepG), totalG, GestureType.NONE, dbg)
    }

    private fun handleArmedSpellSample(
        timestampMs: Long,
        gx: Double,
        gy: Double,
        gz: Double,
        magDevG: Double,
        stepG: Double,
        dynamicG: Double,
        totalG: Double,
        sensitivity: Sensitivity,
        cooldownMs: Long,
        profile: ColmiNegativeCalibrator.CalibratedProfile,
    ): Output {
        val elapsedSinceArm = timestampMs - armedAtMs
        if (elapsedSinceArm < ARM_SETTLE_MS) {
            return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
        }
        if (!armedReadyForBaseline) {
            val isCalm = magDevG <= SPELL_CALM_MD_G && stepG <= SPELL_CALM_STEP_G
            if (isCalm) {
                armedCalmCount++
            } else {
                armedCalmCount = 0
            }
            if (armedCalmCount < REQUIRED_CALM_SAMPLES_TO_START && elapsedSinceArm < ARM_FORCE_READY_MS) {
                return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
            }
            armedReadyForBaseline = true
            armedStartGx = gx
            armedStartGy = gy
            armedStartGz = gz
            hasArmedStartPosture = true
            armedCapture.add(ArmedSample(timestampMs, gx, gy, gz, dynamicG, magDevG))
            return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
        }

        if (!hasArmedStartPosture) {
            armedStartGx = gx
            armedStartGy = gy
            armedStartGz = gz
            hasArmedStartPosture = true
        }
        armedCapture.add(ArmedSample(timestampMs, gx, gy, gz, dynamicG, magDevG))
        if (armedCapture.size > MAX_ARMED_BUFFER) {
            armedCapture.removeAt(0)
        }

        val tiltFromStartDeg = angleDegrees(armedStartGx, armedStartGy, armedStartGz, gx, gy, gz)
        val movingNow = magDevG >= SPELL_ACTIVE_MD_G || stepG >= SPELL_ACTIVE_STEP_G

        if (movingNow || tiltFromStartDeg >= SPELL_ACTIVE_TILT_DEG) {
            if (armedMotionStartedMs == 0L) {
                armedMotionStartedMs = timestampMs
                while (armedCapture.size > 3) {
                    armedCapture.removeAt(0)
                }
            }
            if (movingNow) {
                armedLastActiveMs = timestampMs
                return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
            }
            if (armedLastActiveMs == 0L) {
                armedLastActiveMs = timestampMs
            }
        } else if (armedMotionStartedMs == 0L) {
            while (armedCapture.size > 2) {
                armedCapture.removeAt(0)
            }
            armedStartGx = gx
            armedStartGy = gy
            armedStartGz = gz
            return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
        }

        val settledForMs = timestampMs - armedLastActiveMs
        val activeDurationMs = armedLastActiveMs - armedMotionStartedMs
        if (armedMotionStartedMs > 0L &&
            activeDurationMs >= SPELL_MIN_ACTIVE_DURATION_MS &&
            settledForMs >= SPELL_SETTLE_COMPLETE_MS &&
            armedCapture.size >= 3
        ) {
            val (detected, dbg) = classifySpellPatternDetailed(armedCapture, sensitivity, profile)
            if (detected != GestureType.NONE) {
                val peakDyn = armedCapture.maxOfOrNull { it.dynamicG } ?: dynamicG
                return finishTrigger(timestampMs, cooldownMs, detected, peakDyn, totalG, dbg)
            }
            if (settledForMs >= SPELL_ABORT_CALM_MS) {
                armedMotionStartedMs = 0L
                armedLastActiveMs = 0L
                while (armedCapture.size > 2) {
                    armedCapture.removeAt(0)
                }
                armedStartGx = gx
                armedStartGy = gy
                armedStartGz = gz
            }
        }

        return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
    }

    @JvmOverloads
    fun onWavePulse(
        timestampMs: Long,
        armWindowMs: Long = DEFAULT_ARM_WINDOW_MS,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        armForSpellWindow: Boolean = false,
        verifyWithAccel: Boolean = false,
    ): Output {
        if (state == State.COOLDOWN) {
            if (timestampMs >= cooldownUntilMs) {
                state = State.IDLE
                firstArmPeakMs = 0L
            } else {
                lastPeakMs = timestampMs
                return Output(EventType.NONE, state, 1.0, 1.0, GestureType.NONE)
            }
        }

        if (verifyWithAccel) {
            if (state == State.ARMED && timestampMs - armedAtMs > armWindowMs) {
                state = State.IDLE
                clearArmedCapture()
            }
            if (state == State.ARMED) {
                return Output(EventType.NONE, state, 1.0, 1.0, GestureType.NONE)
            }
            if (state == State.VERIFYING && timestampMs - verifyStartedMs <= VERIFY_WINDOW_MS) {
                return Output(EventType.NONE, state, 1.0, 1.0, GestureType.NONE)
            }
            clearArmedCapture()
            hasPrevSample = false
            verifyStartedMs = timestampMs
            verifyArmForSpells = armForSpellWindow
            lastPeakMs = timestampMs
            state = State.VERIFYING
            return Output(EventType.VERIFY_STARTED, state, 1.0, 1.0, GestureType.NONE, "wave_wake")
        }

        if (state == State.ARMED && timestampMs - armedAtMs > armWindowMs) {
            state = State.IDLE
            firstArmPeakMs = 0L
            clearArmedCapture()
            armedAtMs = timestampMs
            armedReadyForBaseline = false
            armedCalmCount = 0
            state = State.ARMED
            lastPeakMs = timestampMs
            return Output(EventType.ARMED, state, 1.0, 1.0, GestureType.NONE)
        }

        if (lastPeakMs != 0L && timestampMs - lastPeakMs < ARM_SETTLE_MS) {
            return Output(EventType.NONE, state, 1.0, 1.0, GestureType.NONE)
        }

        if (state == State.ARMED && armForSpellWindow) {
            return Output(EventType.NONE, state, 1.0, 1.0, GestureType.NONE)
        }

        lastPeakMs = timestampMs
        if (state == State.IDLE) {
            clearArmedCapture()
            armedAtMs = timestampMs
            armedReadyForBaseline = false
            armedCalmCount = 0
            state = State.ARMED
            return Output(EventType.ARMED, state, 1.0, 1.0, GestureType.NONE)
        }

        return finishTrigger(timestampMs, cooldownMs, GestureType.WAVE_OR_FLICK, 1.0, 1.0, "wave_pair")
    }

    private fun processIdlePeak(timestampMs: Long, requirePairToArm: Boolean): EventType {
        if (!requirePairToArm) {
            firstArmPeakMs = 0L
            clearArmedCapture()
            armedAtMs = timestampMs
            armedReadyForBaseline = false
            armedCalmCount = 0
            state = State.ARMED
            return EventType.ARMED
        }
        return if (firstArmPeakMs == 0L || timestampMs - firstArmPeakMs > ARM_PAIR_MAX_GAP_MS) {
            firstArmPeakMs = timestampMs
            EventType.NONE
        } else if (timestampMs - firstArmPeakMs >= ARM_PAIR_MIN_GAP_MS) {
            firstArmPeakMs = 0L
            clearArmedCapture()
            armedAtMs = timestampMs
            armedReadyForBaseline = false
            armedCalmCount = 0
            state = State.ARMED
            EventType.ARMED
        } else {
            EventType.NONE
        }
    }

    private fun finishTrigger(
        timestampMs: Long,
        cooldownMs: Long,
        gesture: GestureType,
        dynamicG: Double,
        totalG: Double,
        debugSummary: String = "",
    ): Output {
        state = State.COOLDOWN
        cooldownUntilMs = timestampMs + cooldownMs.coerceAtLeast(500L)
        firstArmPeakMs = 0L
        verifyArmForSpells = false
        clearArmedCapture()
        return Output(EventType.TRIGGERED, state, dynamicG, totalG, gesture, debugSummary)
    }

    companion object {
        const val PEAK_DEBOUNCE_MS = 140L
        const val MAX_STEP_GAP_MS = 240L
        const val ARM_PAIR_MIN_GAP_MS = 150L
        const val ARM_PAIR_MAX_GAP_MS = 1800L
        const val ARM_SETTLE_MS = 350L
        const val ARM_FORCE_READY_MS = 950L
        const val REQUIRED_CALM_SAMPLES_TO_START = 2
        const val VERIFY_WINDOW_MS = 2800L
        const val DEFAULT_ARM_WINDOW_MS = 4500L
        const val DEFAULT_COOLDOWN_MS = 3000L
        const val MIN_IMPULSE_FOR_JERK_G = 0.45
        const val MIN_IMPULSE_FOR_ARM_G = 0.70

        const val MAX_ARMED_BUFFER = 34
        const val SPELL_CALM_MD_G = 0.35
        const val SPELL_CALM_STEP_G = 0.45
        const val SPELL_ACTIVE_MD_G = 0.32
        const val SPELL_ACTIVE_STEP_G = 0.38
        const val SPELL_ACTIVE_TILT_DEG = 40.0
        const val SPELL_MIN_ACTIVE_DURATION_MS = 160L
        const val SPELL_SETTLE_COMPLETE_MS = 280L
        const val SPELL_ABORT_CALM_MS = 580L

        @JvmStatic
        fun computeSignal(
            gx: Double,
            gy: Double,
            gz: Double,
            prevGx: Double,
            prevGy: Double,
            prevGz: Double,
            hasPrev: Boolean,
        ): SignalSample {
            val totalG = sqrt(gx * gx + gy * gy + gz * gz)
            val magDeviationG = abs(totalG - 1.0)
            val deltaMagG = if (hasPrev) {
                norm3(gx - prevGx, gy - prevGy, gz - prevGz)
            } else {
                0.0
            }
            val jerkBonusG = if (magDeviationG >= MIN_IMPULSE_FOR_JERK_G) deltaMagG * 0.45 else 0.0
            val dynamicG = maxOf(magDeviationG, jerkBonusG)
            return SignalSample(totalG, magDeviationG, dynamicG)
        }

        @JvmStatic
        @JvmOverloads
        fun classifySpellPattern(
            samples: List<ArmedSample>,
            sensitivity: Sensitivity = Sensitivity.LOW,
            calibratedProfile: ColmiNegativeCalibrator.CalibratedProfile? = null,
        ): GestureType {
            return classifySpellPatternDetailed(samples, sensitivity, calibratedProfile).first
        }

        /**
         * Classifies a captured 3D acceleration trace into ZIGZAG, CIRCLE, PALM_FLIP, or NONE.
         */
        @JvmStatic
        @JvmOverloads
        fun classifySpellPatternDetailed(
            samples: List<ArmedSample>,
            sensitivity: Sensitivity = Sensitivity.LOW,
            calibratedProfile: ColmiNegativeCalibrator.CalibratedProfile? = null,
        ): Pair<GestureType, String> {
            val profile = calibratedProfile ?: ColmiNegativeCalibrator.CalibratedProfile.fromSensitivity(sensitivity)
            val n = samples.size
            if (n < 3) return GestureType.NONE to "n<3"

            var meanX = 0.0
            var meanY = 0.0
            var meanZ = 0.0
            var maxMagDev = 0.0
            var maxStep = 0.0
            var totalPathG = 0.0
            var firstCoreMs = -1L
            var lastCoreMs = -1L
            var corePts = 0

            for (i in 0 until n) {
                val s = samples[i]
                meanX += s.gx
                meanY += s.gy
                meanZ += s.gz
                if (s.magDevG > maxMagDev) maxMagDev = s.magDevG
                val step = if (i > 0) {
                    norm3(s.gx - samples[i - 1].gx, s.gy - samples[i - 1].gy, s.gz - samples[i - 1].gz)
                } else {
                    0.0
                }
                if (step > maxStep) maxStep = step
                totalPathG += step
                if ((i > 0 && step >= profile.spellCoreStepG) || s.magDevG >= profile.spellCoreMdG) {
                    corePts++
                    if (firstCoreMs < 0L) firstCoreMs = s.timestampMs
                    lastCoreMs = s.timestampMs
                }
            }
            meanX /= n
            meanY /= n
            meanZ /= n
            val coreSpanMs = if (corePts >= 2) (lastCoreMs - firstCoreMs).coerceAtLeast(0L) else 0L
            val durationMs = (samples.last().timestampMs - samples.first().timestampMs).coerceAtLeast(0L)

            var netCrossX = 0.0
            var netCrossY = 0.0
            var netCrossZ = 0.0
            var sumCrossMag = 0.0
            var centroidSweepDeg = 0.0
            var maxRadiusFromMean = 0.0

            for (i in 0 until n) {
                val cx = samples[i].gx - meanX
                val cy = samples[i].gy - meanY
                val cz = samples[i].gz - meanZ
                val radius = norm3(cx, cy, cz)
                if (radius > maxRadiusFromMean) maxRadiusFromMean = radius
                if (i + 1 < n) {
                    val nx = samples[i + 1].gx - meanX
                    val ny = samples[i + 1].gy - meanY
                    val nz = samples[i + 1].gz - meanZ
                    val crossX = cy * nz - cz * ny
                    val crossY = cz * nx - cx * nz
                    val crossZ = cx * ny - cy * nx
                    netCrossX += crossX
                    netCrossY += crossY
                    netCrossZ += crossZ
                    sumCrossMag += norm3(crossX, crossY, crossZ)
                    if (radius >= 0.15 && norm3(nx, ny, nz) >= 0.15) {
                        centroidSweepDeg += angleDegrees(cx, cy, cz, nx, ny, nz)
                    }
                }
            }

            val spinConsistency = if (sumCrossMag > 1e-6) {
                norm3(netCrossX, netCrossY, netCrossZ) / sumCrossMag
            } else {
                0.0
            }

            val startCount = minOf(2, n)
            var sGx = 0.0
            var sGy = 0.0
            var sGz = 0.0
            for (i in 0 until startCount) {
                sGx += samples[i].gx
                sGy += samples[i].gy
                sGz += samples[i].gz
            }
            var eGx = 0.0
            var eGy = 0.0
            var eGz = 0.0
            for (i in (n - startCount) until n) {
                eGx += samples[i].gx
                eGy += samples[i].gy
                eGz += samples[i].gz
            }
            val netTiltDeg = angleDegrees(sGx, sGy, sGz, eGx, eGy, eGz)

            var endCalmCount = 0
            for (i in maxOf(1, n - 2) until n) {
                val step = norm3(
                    samples[i].gx - samples[i - 1].gx,
                    samples[i].gy - samples[i - 1].gy,
                    samples[i].gz - samples[i - 1].gz,
                )
                if (step <= 0.28 && samples[i].magDevG <= 0.28) {
                    endCalmCount++
                }
            }

            val dbg = String.format(
                Locale.US,
                "n=%d dur=%d core=%d/%dms md=%.2f st=%.2f spin=%.2f sweep=%.0f tilt=%.0f path=%.1f",
                n,
                durationMs,
                corePts,
                coreSpanMs,
                maxMagDev,
                maxStep,
                spinConsistency,
                centroidSweepDeg,
                netTiltDeg,
                totalPathG,
            )

            // 1. Multi-stroke Lightning Shake (3+ core impulses; single brief flicks stay ignored)
            if (corePts >= profile.zigzagMinCorePts &&
                coreSpanMs >= profile.zigzagMinSpanMs &&
                maxMagDev >= profile.spellMinMagDevG
            ) {
                return GestureType.ZIGZAG to dbg
            }

            // 2. Smooth 3D air circle (smooth loop returning near start tilt)
            if (corePts <= 1 &&
                n >= 7 &&
                durationMs >= 750L &&
                spinConsistency >= profile.circleMinSpin &&
                centroidSweepDeg >= profile.circleMinSweepDeg &&
                maxRadiusFromMean >= 0.42 &&
                netTiltDeg < 65.0 &&
                totalPathG >= 3.4
            ) {
                return GestureType.CIRCLE to dbg
            }

            // 3. Smooth palm flip + calm pause (large smooth turn, low linear spike, calm settle)
            if (corePts == 0 &&
                netTiltDeg >= profile.palmFlipMinTiltDeg &&
                maxMagDev <= profile.palmFlipMaxMagDevG &&
                endCalmCount >= 1 &&
                totalPathG >= 1.5
            ) {
                return GestureType.PALM_FLIP to dbg
            }

            return GestureType.NONE to dbg
        }

        private fun norm3(x: Double, y: Double, z: Double): Double = sqrt(x * x + y * y + z * z)

        private fun angleDegrees(
            ax: Double,
            ay: Double,
            az: Double,
            bx: Double,
            by: Double,
            bz: Double,
        ): Double {
            val na = norm3(ax, ay, az)
            val nb = norm3(bx, by, bz)
            if (na < 1e-6 || nb < 1e-6) return 0.0
            val cosTheta = ((ax * bx + ay * by + az * bz) / (na * nb)).coerceIn(-1.0, 1.0)
            return acos(cosTheta) * 180.0 / PI
        }
    }
}
