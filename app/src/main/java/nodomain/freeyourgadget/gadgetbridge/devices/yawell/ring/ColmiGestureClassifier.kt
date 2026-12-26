package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Two-stage gesture and 3D spell state machine driven by 0x02 wave interrupts
 * and/or 0xA1 0x03 3-axis accelerometer samples (in g).
 */
class ColmiGestureClassifier {

    enum class Sensitivity(val prefValue: String, val dynamicGThreshold: Double) {
        LOW("low", 1.05),
        MEDIUM("medium", 0.75),
        HIGH("high", 0.50);

        companion object {
            @JvmStatic
            fun fromPref(raw: String?): Sensitivity {
                return entries.firstOrNull { it.prefValue == raw } ?: MEDIUM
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
        ARMED,
        COOLDOWN,
    }

    enum class EventType {
        NONE,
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
    )

    var state: State = State.IDLE
        private set

    private var firstArmPeakMs: Long = 0L
    private var lastPeakMs: Long = 0L
    private var armedAtMs: Long = 0L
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
        firstArmPeakMs = 0L
        lastPeakMs = 0L
        armedAtMs = 0L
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
     * Checks whether an expired ARMED window timed out (used by Hybrid timer cleanup even
     * when no new accelerometer packet arrived).
     */
    fun pollTimeout(
        timestampMs: Long,
        armWindowMs: Long = DEFAULT_ARM_WINDOW_MS,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        sensitivity: Sensitivity = Sensitivity.MEDIUM,
        allowSpellCompletionOnTimeout: Boolean = false,
    ): Output {
        if (state == State.COOLDOWN && timestampMs >= cooldownUntilMs) {
            state = State.IDLE
            firstArmPeakMs = 0L
            return Output(EventType.NONE, state, 0.0, 1.0, GestureType.NONE)
        }
        if (state == State.ARMED && timestampMs - armedAtMs > armWindowMs) {
            if (allowSpellCompletionOnTimeout && armedMotionStartedMs > 0L && armedCapture.size >= 3) {
                val detected = classifySpellPattern(armedCapture, sensitivity)
                if (detected != GestureType.NONE) {
                    return finishTrigger(timestampMs, cooldownMs, detected, armedCapture.maxOfOrNull { it.dynamicG } ?: 1.0, 1.0)
                }
            }
            state = State.IDLE
            firstArmPeakMs = 0L
            clearArmedCapture()
            return Output(EventType.DISARMED_TIMEOUT, state, 0.0, 1.0, GestureType.NONE)
        }
        return Output(EventType.NONE, state, 0.0, 1.0, GestureType.NONE)
    }

    @JvmOverloads
    fun onSample(
        timestampMs: Long,
        gx: Double,
        gy: Double,
        gz: Double,
        sensitivity: Sensitivity = Sensitivity.MEDIUM,
        armWindowMs: Long = DEFAULT_ARM_WINDOW_MS,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        spellClassificationEnabled: Boolean = false,
    ): Output {
        val signal = computeSignal(gx, gy, gz, prevGx, prevGy, prevGz, hasPrevSample)
        hasPrevSample = true
        prevGx = gx
        prevGy = gy
        prevGz = gz

        val totalG = signal.totalG
        val dynamicG = signal.dynamicG
        val isPeak = dynamicG >= sensitivity.dynamicGThreshold &&
            (lastPeakMs == 0L || timestampMs - lastPeakMs >= PEAK_DEBOUNCE_MS)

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

        if (state == State.ARMED) {
            if (timestampMs - armedAtMs > armWindowMs) {
                state = State.IDLE
                firstArmPeakMs = 0L
                clearArmedCapture()
                if (isPeak) {
                    lastPeakMs = timestampMs
                    firstArmPeakMs = timestampMs
                }
                return Output(EventType.DISARMED_TIMEOUT, state, dynamicG, totalG, GestureType.NONE)
            }

            if (spellClassificationEnabled) {
                return handleArmedSpellSample(timestampMs, gx, gy, gz, signal.magDeviationG, dynamicG, totalG, sensitivity, cooldownMs)
            }

            if (!isPeak || timestampMs - armedAtMs < ARM_SETTLE_MS) {
                return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
            }
            lastPeakMs = timestampMs
            return finishTrigger(timestampMs, cooldownMs, GestureType.WAVE_OR_FLICK, dynamicG, totalG)
        }

        if (!isPeak) {
            return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
        }

        lastPeakMs = timestampMs
        val event = processIdlePeak(timestampMs, requirePairToArm = true)
        return Output(event, state, dynamicG, totalG, GestureType.NONE)
    }

    private fun handleArmedSpellSample(
        timestampMs: Long,
        gx: Double,
        gy: Double,
        gz: Double,
        magDevG: Double,
        dynamicG: Double,
        totalG: Double,
        sensitivity: Sensitivity,
        cooldownMs: Long,
    ): Output {
        if (timestampMs - armedAtMs < ARM_SETTLE_MS) {
            return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
        }

        if (!hasArmedStartPosture) {
            armedStartGx = gx
            armedStartGy = gy
            armedStartGz = gz
            hasArmedStartPosture = true
        }
        armedCapture.add(ArmedSample(timestampMs, gx, gy, gz, dynamicG, magDevG))

        val tiltFromStartDeg = angleDegrees(armedStartGx, armedStartGy, armedStartGz, gx, gy, gz)
        val activeStepG = if (armedCapture.size >= 2) {
            val prev = armedCapture[armedCapture.size - 2]
            norm3(gx - prev.gx, gy - prev.gy, gz - prev.gz)
        } else {
            0.0
        }

        val activeThreshold = minSpellActiveDynamicG(sensitivity)
        val isMovingNow = dynamicG >= activeThreshold || magDevG >= minSpellMagDevG(sensitivity) * 0.65 || activeStepG >= SPELL_ACTIVE_STEP_G

        if (isMovingNow || tiltFromStartDeg >= SPELL_ACTIVE_TILT_DEG) {
            if (armedMotionStartedMs == 0L) {
                armedMotionStartedMs = timestampMs
            }
            if (isMovingNow) {
                armedLastActiveMs = timestampMs
                return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
            }
            if (armedLastActiveMs == 0L) {
                armedLastActiveMs = timestampMs
            }
        }

        val settledForMs = timestampMs - armedLastActiveMs
        val activeDurationMs = armedLastActiveMs - armedMotionStartedMs
        if (armedMotionStartedMs > 0L &&
            activeDurationMs >= SPELL_MIN_ACTIVE_DURATION_MS &&
            settledForMs >= SPELL_SETTLE_COMPLETE_MS &&
            armedCapture.size >= 3
        ) {
            val detected = classifySpellPattern(armedCapture, sensitivity)
            if (detected != GestureType.NONE) {
                val peakDyn = armedCapture.maxOfOrNull { it.dynamicG } ?: dynamicG
                return finishTrigger(timestampMs, cooldownMs, detected, peakDyn, totalG)
            }
            // Too weak to qualify as an intentional gesture: reset capture baseline and wait.
            armedMotionStartedMs = 0L
            armedCapture.clear()
            armedStartGx = gx
            armedStartGy = gy
            armedStartGz = gz
        }

        return Output(EventType.NONE, state, dynamicG, totalG, GestureType.NONE)
    }

    /**
     * Handles a hardware-detected wave notification (0x02 0x02).
     * When [armForSpellWindow] is true (Hybrid mode), the first wave opens the ARMED window
     * while subsequent wave bounces during ARMED are ignored so 0xA1:03 can classify 3D spells.
     */
    @JvmOverloads
    fun onWavePulse(
        timestampMs: Long,
        armWindowMs: Long = DEFAULT_ARM_WINDOW_MS,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        armForSpellWindow: Boolean = false,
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

        if (state == State.ARMED && timestampMs - armedAtMs > armWindowMs) {
            state = State.IDLE
            firstArmPeakMs = 0L
            clearArmedCapture()
            armedAtMs = timestampMs
            state = State.ARMED
            lastPeakMs = timestampMs
            return Output(EventType.ARMED, state, 1.0, 1.0, GestureType.NONE)
        }

        if (lastPeakMs != 0L && timestampMs - lastPeakMs < ARM_SETTLE_MS) {
            return Output(EventType.NONE, state, 1.0, 1.0, GestureType.NONE)
        }

        if (state == State.ARMED && armForSpellWindow) {
            // Hybrid mode uses 0xA1:03 samples inside the ARMED window rather than double-wave triggers.
            return Output(EventType.NONE, state, 1.0, 1.0, GestureType.NONE)
        }

        lastPeakMs = timestampMs
        if (state == State.IDLE) {
            clearArmedCapture()
            armedAtMs = timestampMs
            state = State.ARMED
            return Output(EventType.ARMED, state, 1.0, 1.0, GestureType.NONE)
        }

        return finishTrigger(timestampMs, cooldownMs, GestureType.WAVE_OR_FLICK, 1.0, 1.0)
    }

    private fun processIdlePeak(timestampMs: Long, requirePairToArm: Boolean): EventType {
        if (!requirePairToArm) {
            firstArmPeakMs = 0L
            clearArmedCapture()
            armedAtMs = timestampMs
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
    ): Output {
        state = State.COOLDOWN
        cooldownUntilMs = timestampMs + cooldownMs.coerceAtLeast(500L)
        firstArmPeakMs = 0L
        clearArmedCapture()
        return Output(EventType.TRIGGERED, state, dynamicG, totalG, gesture)
    }

    companion object {
        const val PEAK_DEBOUNCE_MS = 140L
        const val ARM_PAIR_MIN_GAP_MS = 150L
        const val ARM_PAIR_MAX_GAP_MS = 1300L
        const val ARM_SETTLE_MS = 250L
        const val DEFAULT_ARM_WINDOW_MS = 4000L
        const val DEFAULT_COOLDOWN_MS = 3000L
        const val MIN_IMPULSE_FOR_JERK_G = 0.38

        const val SPELL_ACTIVE_STEP_G = 0.30
        const val SPELL_ACTIVE_TILT_DEG = 35.0
        const val SPELL_MIN_ACTIVE_DURATION_MS = 280L
        const val SPELL_SETTLE_COMPLETE_MS = 360L

        /**
         * Computes dynamic flick strength from 3-axis acceleration (in g).
         * Pure wrist rotations or gentle arm swings near 1.0g (< [MIN_IMPULSE_FOR_JERK_G] deviation)
         * do not receive the orientation-delta boost, preventing walking/swinging false triggers.
         */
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

        /**
         * Classifies a captured 3D acceleration trace into [GestureType] using 3D rotation-invariant
         * loop curl (Circle), principal-axis oscillation reversals (Zig-Zag), net gravity tilt
         * (Palm Flip), or single flick impulse (Quick Flick).
         */
        @JvmStatic
        fun classifySpellPattern(
            samples: List<ArmedSample>,
            sensitivity: Sensitivity = Sensitivity.MEDIUM,
        ): GestureType {
            if (samples.size < 2) return GestureType.NONE

            val n = samples.size
            var meanX = 0.0
            var meanY = 0.0
            var meanZ = 0.0
            var maxDyn = 0.0
            var maxMagDev = 0.0
            var peakCount = 0
            var lastLocalPeakMs = 0L
            val activeFloor = minSpellActiveDynamicG(sensitivity)
            val magDevFloor = minSpellMagDevG(sensitivity)

            for (s in samples) {
                meanX += s.gx
                meanY += s.gy
                meanZ += s.gz
                if (s.dynamicG > maxDyn) {
                    maxDyn = s.dynamicG
                }
                if (s.magDevG > maxMagDev) {
                    maxMagDev = s.magDevG
                }
                if (s.magDevG >= magDevFloor * 0.75 &&
                    (lastLocalPeakMs == 0L || s.timestampMs - lastLocalPeakMs >= PEAK_DEBOUNCE_MS)
                ) {
                    peakCount++
                    lastLocalPeakMs = s.timestampMs
                }
            }
            meanX /= n
            meanY /= n
            meanZ /= n

            var totalPathG = 0.0
            var netCrossX = 0.0
            var netCrossY = 0.0
            var netCrossZ = 0.0
            var sumCrossMag = 0.0
            var centroidSweepDeg = 0.0
            var covXX = 0.0
            var covXY = 0.0
            var covXZ = 0.0
            var covYY = 0.0
            var covYZ = 0.0
            var covZZ = 0.0

            var maxRadiusFromMean = 0.0
            for (i in 0 until n) {
                val cx = samples[i].gx - meanX
                val cy = samples[i].gy - meanY
                val cz = samples[i].gz - meanZ
                val radius = norm3(cx, cy, cz)
                if (radius > maxRadiusFromMean) {
                    maxRadiusFromMean = radius
                }
                covXX += cx * cx
                covXY += cx * cy
                covXZ += cx * cz
                covYY += cy * cy
                covYZ += cy * cz
                covZZ += cz * cz

                if (i + 1 < n) {
                    val nx = samples[i + 1].gx - meanX
                    val ny = samples[i + 1].gy - meanY
                    val nz = samples[i + 1].gz - meanZ
                    totalPathG += norm3(samples[i + 1].gx - samples[i].gx, samples[i + 1].gy - samples[i].gy, samples[i + 1].gz - samples[i].gz)

                    val crossX = cy * nz - cz * ny
                    val crossY = cz * nx - cx * nz
                    val crossZ = cx * ny - cy * nx
                    netCrossX += crossX
                    netCrossY += crossY
                    netCrossZ += crossZ
                    sumCrossMag += norm3(crossX, crossY, crossZ)
                    if (norm3(cx, cy, cz) >= 0.15 && norm3(nx, ny, nz) >= 0.15) {
                        centroidSweepDeg += angleDegrees(cx, cy, cz, nx, ny, nz)
                    }
                }
            }

            val eigen = jacobiEigen3x3(covXX / n, covXY / n, covXZ / n, covYY / n, covYZ / n, covZZ / n)
            val lambda1 = eigen.lambda1.coerceAtLeast(1e-9)
            val lambda2 = eigen.lambda2.coerceAtLeast(0.0)
            val planarity = sqrt(lambda2 / lambda1)
            val spinConsistency = if (sumCrossMag > 1e-6) {
                norm3(netCrossX, netCrossY, netCrossZ) / sumCrossMag
            } else {
                0.0
            }

            var reversals = 0
            var prevProjDir = 0
            for (i in 0 until n - 1) {
                val dx = samples[i + 1].gx - samples[i].gx
                val dy = samples[i + 1].gy - samples[i].gy
                val dz = samples[i + 1].gz - samples[i].gz
                val proj = dx * eigen.ux + dy * eigen.uy + dz * eigen.uz
                if (abs(proj) >= 0.14) {
                    val dir = if (proj > 0.0) 1 else -1
                    if (prevProjDir != 0 && dir != prevProjDir) {
                        reversals++
                    }
                    prevProjDir = dir
                }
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

            val firstActive = samples.firstOrNull {
                it.dynamicG >= activeFloor * 0.7 ||
                    angleDegrees(sGx, sGy, sGz, it.gx, it.gy, it.gz) >= SPELL_ACTIVE_TILT_DEG
            } ?: samples.first()
            val lastActive = samples.lastOrNull {
                it.dynamicG >= activeFloor * 0.7 ||
                    angleDegrees(eGx, eGy, eGz, it.gx, it.gy, it.gz) >= SPELL_ACTIVE_TILT_DEG
            } ?: samples.last()
            val activeSpanMs = (lastActive.timestampMs - firstActive.timestampMs).coerceAtLeast(0L)

            var endCalmCount = 0
            for (i in maxOf(1, n - 2) until n) {
                val step = norm3(samples[i].gx - samples[i - 1].gx, samples[i].gy - samples[i - 1].gy, samples[i].gz - samples[i - 1].gz)
                if (step <= 0.16 && samples[i].magDevG <= 0.22) {
                    endCalmCount++
                }
            }

            if (n >= 6 &&
                activeSpanMs >= 750L &&
                centroidSweepDeg >= 235.0 &&
                spinConsistency >= 0.68 &&
                planarity >= 0.44 &&
                maxRadiusFromMean >= 0.42 &&
                maxMagDev >= 0.34 &&
                netTiltDeg < 60.0 &&
                totalPathG >= 1.60
            ) {
                return GestureType.CIRCLE
            }

            if (reversals >= 3 &&
                peakCount >= 2 &&
                totalPathG >= 1.65 &&
                maxMagDev >= magDevFloor &&
                spinConsistency < 0.62
            ) {
                return GestureType.ZIGZAG
            }

            if (netTiltDeg >= 80.0 &&
                reversals <= 1 &&
                maxMagDev < 0.85 &&
                endCalmCount >= 2
            ) {
                return GestureType.PALM_FLIP
            }

            if (maxMagDev >= magDevFloor && maxDyn >= activeFloor && reversals <= 2) {
                return GestureType.WAVE_OR_FLICK
            }

            return GestureType.NONE
        }

        private fun minSpellActiveDynamicG(sensitivity: Sensitivity): Double {
            return when (sensitivity) {
                Sensitivity.LOW -> 0.72
                Sensitivity.MEDIUM -> 0.50
                Sensitivity.HIGH -> 0.35
            }
        }

        private fun minSpellMagDevG(sensitivity: Sensitivity): Double {
            return when (sensitivity) {
                Sensitivity.LOW -> 0.65
                Sensitivity.MEDIUM -> 0.48
                Sensitivity.HIGH -> 0.35
            }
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

        private data class Eigen3(
            val lambda1: Double,
            val lambda2: Double,
            val ux: Double,
            val uy: Double,
            val uz: Double,
        )

        /** Compact Jacobi diagonalization of a 3x3 symmetric covariance matrix. */
        private fun jacobiEigen3x3(
            a00: Double,
            a01: Double,
            a02: Double,
            a11: Double,
            a12: Double,
            a22: Double,
        ): Eigen3 {
            val m = arrayOf(
                doubleArrayOf(a00, a01, a02),
                doubleArrayOf(a01, a11, a12),
                doubleArrayOf(a02, a12, a22),
            )
            val v = arrayOf(
                doubleArrayOf(1.0, 0.0, 0.0),
                doubleArrayOf(0.0, 1.0, 0.0),
                doubleArrayOf(0.0, 0.0, 1.0),
            )
            repeat(12) {
                var p = 0
                var q = 1
                var maxOff = abs(m[0][1])
                if (abs(m[0][2]) > maxOff) {
                    p = 0
                    q = 2
                    maxOff = abs(m[0][2])
                }
                if (abs(m[1][2]) > maxOff) {
                    p = 1
                    q = 2
                    maxOff = abs(m[1][2])
                }
                if (maxOff < 1e-10) return@repeat
                val app = m[p][p]
                val aqq = m[q][q]
                val apq = m[p][q]
                val phi = 0.5 * kotlin.math.atan2(2.0 * apq, aqq - app)
                val c = cos(phi)
                val s = sin(phi)

                m[p][p] = c * c * app - 2.0 * s * c * apq + s * s * aqq
                m[q][q] = s * s * app + 2.0 * s * c * apq + c * c * aqq
                m[p][q] = 0.0
                m[q][p] = 0.0
                for (r in 0..2) {
                    if (r != p && r != q) {
                        val arp = m[r][p]
                        val arq = m[r][q]
                        m[r][p] = c * arp - s * arq
                        m[p][r] = m[r][p]
                        m[r][q] = s * arp + c * arq
                        m[q][r] = m[r][q]
                    }
                    val vrp = v[r][p]
                    val vrq = v[r][q]
                    v[r][p] = c * vrp - s * vrq
                    v[r][q] = s * vrp + c * vrq
                }
            }
            val order = intArrayOf(0, 1, 2).sortedByDescending { m[it][it] }
            val i1 = order[0]
            val i2 = order[1]
            return Eigen3(
                lambda1 = m[i1][i1],
                lambda2 = m[i2][i2],
                ux = v[0][i1],
                uy = v[1][i1],
                uz = v[2][i1],
            )
        }
    }
}
