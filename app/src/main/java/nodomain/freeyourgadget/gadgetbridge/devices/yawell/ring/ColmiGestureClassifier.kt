package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Walking-immune gesture and 3D rotation-invariant spell classifier driven by
 * hardware 0x02:02 wake pulses and 10 Hz 0xA1:03 accelerometer captures (in g).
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
    ) {
        LOW("low", 1.40, 2.45, 1.40, 2.45, 1.30, 1.15),
        MEDIUM("medium", 1.15, 2.05, 1.20, 2.10, 1.15, 1.00),
        HIGH("high", 0.85, 1.65, 0.95, 1.75, 0.95, 0.85);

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
    private var cooldownUntilMs: Long = 0L
    private var hasPrevSample: Boolean = false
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
        cooldownUntilMs = 0L
        hasPrevSample = false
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

    /**
     * Checks whether a silent VERIFYING wake or an ARMED spell window expired.
     */
    fun pollTimeout(
        timestampMs: Long,
        armWindowMs: Long = DEFAULT_ARM_WINDOW_MS,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        sensitivity: Sensitivity = Sensitivity.LOW,
        allowSpellCompletionOnTimeout: Boolean = false,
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
                val (detected, dbg) = classifySpellPatternDetailed(armedCapture, sensitivity)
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
    ): Output {
        val signal = computeSignal(gx, gy, gz, prevGx, prevGy, prevGz, hasPrevSample)
        val stepG = if (hasPrevSample) norm3(gx - prevGx, gy - prevGy, gz - prevGz) else 0.0
        hasPrevSample = true
        prevGx = gx
        prevGy = gy
        prevGz = gz

        val totalG = signal.totalG
        val dynamicG = signal.dynamicG
        val isArmSnap = stepG >= sensitivity.armStepG || signal.magDeviationG >= sensitivity.armMdG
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
            if (timestampMs - verifyStartedMs < VERIFY_SETTLE_MS || !isArmSnap) {
                return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
            }
            lastPeakMs = timestampMs
            return if (verifyArmForSpells) {
                clearArmedCapture()
                armedAtMs = timestampMs
                armedReadyForBaseline = false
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
    ): Output {
        val elapsedSinceArm = timestampMs - armedAtMs
        if (elapsedSinceArm < ARM_SETTLE_MS) {
            return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
        }
        if (!armedReadyForBaseline) {
            val isCalm = magDevG <= SPELL_CALM_MD_G && stepG <= SPELL_CALM_STEP_G
            if (!isCalm && elapsedSinceArm < ARM_FORCE_READY_MS) {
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
                // Keep at most 2 quiet baseline samples right before motion began so idle waits
                // before casting do not dilute centroid / spin / path calculations.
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
            // Slide fresh 2-sample baseline while resting inside ARMED window.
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
            val (detected, dbg) = classifySpellPatternDetailed(armedCapture, sensitivity)
            if (detected != GestureType.NONE) {
                val peakDyn = armedCapture.maxOfOrNull { it.dynamicG } ?: dynamicG
                return finishTrigger(timestampMs, cooldownMs, detected, peakDyn, totalG, dbg)
            }
            if (settledForMs >= SPELL_ABORT_CALM_MS) {
                // Gesture was too weak or ambiguous: reset baseline and let user try again inside window.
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

    /**
     * Handles a hardware-detected wave notification (0x02 0x02).
     * When [verifyWithAccel] is true, enters a brief silent [State.VERIFYING] check so normal
     * walking never arms/triggers, while a crisp snap/flick promotes either to [EventType.TRIGGERED]
     * (Smart Wave) or [EventType.ARMED] (Low-Power Spells).
     */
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
        const val ARM_PAIR_MIN_GAP_MS = 150L
        const val ARM_PAIR_MAX_GAP_MS = 1500L
        const val ARM_SETTLE_MS = 320L
        const val ARM_FORCE_READY_MS = 650L
        const val VERIFY_WINDOW_MS = 2200L
        const val VERIFY_SETTLE_MS = 220L
        const val DEFAULT_ARM_WINDOW_MS = 4000L
        const val DEFAULT_COOLDOWN_MS = 3000L
        const val MIN_IMPULSE_FOR_JERK_G = 0.45

        const val MAX_ARMED_BUFFER = 34
        const val SPELL_CALM_MD_G = 0.35
        const val SPELL_CALM_STEP_G = 0.55
        const val SPELL_ACTIVE_MD_G = 0.32
        const val SPELL_ACTIVE_STEP_G = 0.38
        const val SPELL_ACTIVE_TILT_DEG = 40.0
        const val SPELL_MIN_ACTIVE_DURATION_MS = 120L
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
        fun classifySpellPattern(
            samples: List<ArmedSample>,
            sensitivity: Sensitivity = Sensitivity.LOW,
        ): GestureType {
            return classifySpellPatternDetailed(samples, sensitivity).first
        }

        /**
         * Classifies a captured 3D acceleration trace into [GestureType] using SO(3) rotation-invariant
         * features calibrated on real 10 Hz COLMI Ring 2 captures:
         * - [GestureType.ZIGZAG]: prolonged multi-impulse burst (`coreSpan >= 400ms`, `corePts >= 4`)
         * - [GestureType.WAVE_OR_FLICK]: brief single-snap impulse (`coreSpan <= 360ms`, `corePts 1..4`)
         * - [GestureType.CIRCLE]: smooth closed loop (`corePts == 0`, `spinC >= 0.76`, `sweep >= 220°`, `netTilt < 65°`)
         * - [GestureType.PALM_FLIP]: calm ~180° reorientation (`corePts == 0`, `netTilt >= 105°`, `maxMD <= 0.80g`)
         */
        @JvmStatic
        fun classifySpellPatternDetailed(
            samples: List<ArmedSample>,
            sensitivity: Sensitivity = Sensitivity.LOW,
        ): Pair<GestureType, String> {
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
                if ((i > 0 && step >= sensitivity.spellCoreStepG) || s.magDevG >= sensitivity.spellCoreMdG) {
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

            // 1. Multi-stroke shake (4+ crisp strokes spanning >= 400ms)
            if (corePts >= 4 && coreSpanMs >= 400L && maxMagDev >= sensitivity.spellMinMagDevG) {
                return GestureType.ZIGZAG to dbg
            }

            // 2. Crisp single Flick / Whip (1..4 core samples, <= 360ms span, true linear acceleration >= spellMinMagDevG)
            if (corePts in 1..4 &&
                coreSpanMs <= 360L &&
                maxMagDev >= sensitivity.spellMinMagDevG &&
                maxStep >= sensitivity.spellCoreStepG * 0.85
            ) {
                return GestureType.WAVE_OR_FLICK to dbg
            }

            // 3. Smooth 3D air circle (zero harsh snaps, high curl consistency, returns near start tilt)
            if (corePts == 0 &&
                n >= 7 &&
                durationMs >= 750L &&
                spinConsistency >= 0.76 &&
                centroidSweepDeg >= 220.0 &&
                maxRadiusFromMean >= 0.42 &&
                netTiltDeg < 65.0 &&
                totalPathG >= 3.4
            ) {
                return GestureType.CIRCLE to dbg
            }

            // 4. Smooth palm flip + calm pause (high net gravity flip, low linear spike, calm end)
            if (corePts == 0 &&
                netTiltDeg >= 105.0 &&
                maxMagDev <= 0.80 &&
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
